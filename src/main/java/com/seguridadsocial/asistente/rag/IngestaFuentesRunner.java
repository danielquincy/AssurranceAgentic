package com.seguridadsocial.asistente.rag;

import com.seguridadsocial.asistente.config.FuentesProperties;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.content.Media;
import org.springframework.ai.document.Document;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeTypeUtils;
import org.springframework.util.StringUtils;

@Component
@Profile("ingest")
public class IngestaFuentesRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(IngestaFuentesRunner.class);
    private static final int LOTE = 16;
    /** Una pagina con menos caracteres utiles que esto se considera escaneada. */
    private static final int MIN_CARACTERES_PAGINA = 80;
    private static final int DPI_TRANSCRIPCION = 150;
    /**
     * Lado mayor, en pixeles, de la imagen que se envia al modelo. Algunos escaneados declaran
     * paginas enormes y a 150 DPI generan imagenes de decenas de MB.
     */
    static final int MAX_LADO_IMAGEN = 1_800;
    /** Contexto de Ollama para transcribir: caben la imagen y el texto de una pagina completa. */
    private static final int CONTEXTO_TRANSCRIPCION = 8_192;

    private final FuentesProperties fuentesProperties;
    private final VectorStore vectorStore;
    private final JdbcTemplate jdbcTemplate;
    private final ChatClient chatClient;
    /**
     * Version del formato del indice. Si cambia la forma de trocear, se sube este numero y la
     * siguiente ingesta reindexa todos los archivos aunque no hayan cambiado.
     */
    static final String VERSION_INDICE = "v4-capitulos";

    private final TokenTextSplitter splitter = new TokenTextSplitter();
    private final ArticuloTextSplitter articuloSplitter = new ArticuloTextSplitter(splitter);
    private final String modeloVision;
    /** Va en el hash: los vectores de dos modelos no se pueden comparar, asi que cambiarlo reindexa. */
    private final String modeloEmbeddings;

    public IngestaFuentesRunner(
            FuentesProperties fuentesProperties,
            VectorStore vectorStore,
            JdbcTemplate jdbcTemplate,
            ChatClient.Builder chatClientBuilder,
            @Value("${asistente.ingesta.modelo-vision:}") String modeloVision,
            @Value("${spring.ai.ollama.embedding.model:embeddinggemma}") String modeloEmbeddings) {
        this.fuentesProperties = fuentesProperties;
        this.vectorStore = vectorStore;
        this.modeloEmbeddings = modeloEmbeddings;
        this.jdbcTemplate = jdbcTemplate;
        this.chatClient = chatClientBuilder.build();
        this.modeloVision = StringUtils.hasText(modeloVision) ? modeloVision.trim() : null;
    }

    @Override
    public void run(String... args) throws IOException {
        Path directorio = Path.of(fuentesProperties.directorio()).toAbsolutePath().normalize();
        if (!Files.isDirectory(directorio)) {
            throw new IllegalStateException("No existe el directorio de fuentes: " + directorio);
        }
        try (Stream<Path> archivos = Files.walk(directorio)) {
            List<Path> fuentes = archivos.filter(Files::isRegularFile).sorted().toList();
            log.info("Fuentes encontradas: {}", fuentes.size());
            log.info("Modelo de vision para transcripciones: {}",
                    modeloVision == null ? "(ninguno, se omiten escaneados e imagenes)" : modeloVision);
            Set<String> presentes = new HashSet<>();
            for (Path archivo : fuentes) {
                presentes.add(relativo(directorio, archivo));
                procesar(directorio, archivo);
            }
            eliminarHuerfanos(presentes);
        }
        log.info("Ingesta terminada");
    }

    private void procesar(Path directorio, Path archivo) {
        String relativo = relativo(directorio, archivo);
        String nombre = archivo.getFileName().toString().toLowerCase(Locale.ROOT);
        if (!nombre.endsWith(".pdf") && !nombre.endsWith(".jpg") && !nombre.endsWith(".jpeg")) {
            log.info("Se omite un archivo que no es PDF ni imagen: {}", relativo);
            return;
        }
        try {
            String hash = VERSION_INDICE + ":" + modeloEmbeddings + ":" + sha256(archivo);
            EstadoIndice estado = estadoIndice(relativo, hash);
            if (estado == EstadoIndice.AL_DIA) {
                log.info("Ya indexado y sin cambios: {}", relativo);
                return;
            }
            if (estado == EstadoIndice.DESACTUALIZADO) {
                int borrados = jdbcTemplate.update("DELETE FROM vector_store WHERE metadata->>'archivo' = ?", relativo);
                log.info("{} cambio (o se indexo con una version anterior): se reindexa, {} fragmentos borrados",
                        relativo, borrados);
            }
            boolean imagen = nombre.endsWith(".jpg") || nombre.endsWith(".jpeg");
            if (imagen && !visionDisponible()) {
                log.warn("Se omite {}: es una imagen y requiere modelo de vision (OLLAMA_VISION_MODEL)", relativo);
                return;
            }
            List<Document> paginas = imagen ? transcribirImagen(archivo, relativo) : leerPdf(archivo, relativo);
            List<Document> trozos = trocear(paginas, relativo);
            trozos.forEach(trozo -> trozo.getMetadata().put("hash", hash));
            if (trozos.isEmpty()) {
                log.warn("Sin texto util: {}", relativo);
                return;
            }
            agregar(trozos);
            log.info("Indexado {} en {} fragmentos", relativo, trozos.size());
        }
        catch (Exception ex) {
            log.error("No se pudo indexar {}: {}", relativo, ex.getMessage());
        }
    }

    enum EstadoIndice { NUEVO, AL_DIA, DESACTUALIZADO }

    private EstadoIndice estadoIndice(String archivo, String hash) {
        Integer total = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM vector_store WHERE metadata->>'archivo' = ?",
                Integer.class,
                archivo);
        if (total == null || total == 0) {
            return EstadoIndice.NUEVO;
        }
        Integer distintos = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM vector_store WHERE metadata->>'archivo' = ? "
                        + "AND metadata->>'hash' IS DISTINCT FROM ?",
                Integer.class,
                archivo,
                hash);
        return distintos != null && distintos == 0 ? EstadoIndice.AL_DIA : EstadoIndice.DESACTUALIZADO;
    }

    /** Borra del indice los archivos que ya no existen en el directorio de fuentes. */
    private void eliminarHuerfanos(Set<String> presentes) {
        List<String> indexados = jdbcTemplate.queryForList(
                "SELECT DISTINCT metadata->>'archivo' FROM vector_store WHERE metadata->>'archivo' IS NOT NULL",
                String.class);
        for (String archivo : indexados) {
            if (!presentes.contains(archivo)) {
                int borrados = jdbcTemplate.update("DELETE FROM vector_store WHERE metadata->>'archivo' = ?", archivo);
                log.info("{} ya no esta en las fuentes: {} fragmentos borrados del indice", archivo, borrados);
            }
        }
    }

    private static String relativo(Path directorio, Path archivo) {
        return directorio.relativize(archivo).toString().replace('\\', '/');
    }

    static String sha256(Path archivo) throws IOException {
        try (InputStream entrada = Files.newInputStream(archivo)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[64 * 1024];
            int leidos;
            while ((leidos = entrada.read(buffer)) != -1) {
                digest.update(buffer, 0, leidos);
            }
            return HexFormat.of().formatHex(digest.digest());
        }
        catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 no disponible", ex);
        }
    }

    /**
     * Lee el PDF pagina por pagina. Las paginas con texto extraible se usan tal cual; las que no
     * tienen texto (escaneadas) se renderizan y se transcriben con el modelo de vision, si hay uno.
     */
    private List<Document> leerPdf(Path archivo, String relativo) throws IOException {
        List<Document> paginas = new ArrayList<>();
        int escaneadasOmitidas = 0;
        try (PDDocument pdf = Loader.loadPDF(archivo.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper();
            PDFRenderer renderer = null;
            int total = pdf.getNumberOfPages();
            for (int indice = 0; indice < total; indice++) {
                int numero = indice + 1;
                stripper.setStartPage(numero);
                stripper.setEndPage(numero);
                String texto = stripper.getText(pdf);
                if (tieneTextoUtil(texto)) {
                    paginas.add(documentoPagina(texto, relativo, numero, false));
                    continue;
                }
                if (!visionDisponible()) {
                    escaneadasOmitidas++;
                    continue;
                }
                if (renderer == null) {
                    renderer = new PDFRenderer(pdf);
                }
                log.info("Transcribiendo {} pagina {}/{}", relativo, numero, total);
                BufferedImage imagen = renderer.renderImage(indice, escala(pdf.getPage(indice).getCropBox()));
                String transcrito = pedirTranscripcion(aMedia(imagen), relativo + " pagina " + numero);
                if (transcrito != null && !transcrito.isBlank()) {
                    paginas.add(documentoPagina(transcrito, relativo, numero, true));
                }
            }
        }
        if (escaneadasOmitidas > 0) {
            log.warn("{}: {} paginas sin texto se omitieron porque no hay modelo de vision (OLLAMA_VISION_MODEL)",
                    relativo, escaneadasOmitidas);
        }
        return paginas;
    }

    static boolean tieneTextoUtil(String texto) {
        if (texto == null) {
            return false;
        }
        long utiles = texto.chars().filter(Character::isLetterOrDigit).count();
        return utiles >= MIN_CARACTERES_PAGINA;
    }

    private List<Document> transcribirImagen(Path archivo, String relativo) throws IOException {
        log.info("Transcribiendo imagen {}", relativo);
        BufferedImage imagen = ImageIO.read(archivo.toFile());
        if (imagen == null) {
            throw new IOException("Formato de imagen no reconocido");
        }
        String texto = pedirTranscripcion(aMedia(reducir(imagen)), relativo);
        if (texto == null || texto.isBlank()) {
            return List.of();
        }
        return List.of(documentoPagina(texto, relativo, null, true));
    }

    private boolean visionDisponible() {
        return modeloVision != null;
    }

    /** Escala de PDFBox (1 = 72 DPI) que respeta el DPI deseado sin superar MAX_LADO_IMAGEN. */
    static float escala(PDRectangle pagina) {
        float lado = Math.max(pagina.getWidth(), pagina.getHeight());
        return Math.min(DPI_TRANSCRIPCION / 72f, MAX_LADO_IMAGEN / lado);
    }

    static BufferedImage reducir(BufferedImage imagen) {
        int lado = Math.max(imagen.getWidth(), imagen.getHeight());
        if (lado <= MAX_LADO_IMAGEN) {
            return imagen;
        }
        double factor = (double) MAX_LADO_IMAGEN / lado;
        int ancho = Math.max(1, (int) Math.round(imagen.getWidth() * factor));
        int alto = Math.max(1, (int) Math.round(imagen.getHeight() * factor));
        BufferedImage reducida = new BufferedImage(ancho, alto, BufferedImage.TYPE_INT_RGB);
        Graphics2D grafico = reducida.createGraphics();
        grafico.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        grafico.drawImage(imagen, 0, 0, ancho, alto, Color.WHITE, null);
        grafico.dispose();
        return reducida;
    }

    private static Media aMedia(BufferedImage imagen) throws IOException {
        ByteArrayOutputStream salida = new ByteArrayOutputStream();
        ImageIO.write(imagen, "png", salida);
        return new Media(MimeTypeUtils.IMAGE_PNG, new ByteArrayResource(salida.toByteArray()));
    }

    /**
     * Detecta que el modelo se nego a transcribir ("Lo siento, no puedo ayudarte..."). Esa frase
     * no es normativa y no debe entrar en el indice.
     */
    static boolean esNegativa(String texto) {
        String inicio = texto.strip().toLowerCase(Locale.ROOT);
        inicio = inicio.substring(0, Math.min(200, inicio.length()));
        return inicio.startsWith("lo siento") || inicio.startsWith("i'm sorry") || inicio.startsWith("i am sorry")
                || inicio.startsWith("sorry") || inicio.contains("no puedo ayudar")
                || inicio.contains("no puedo transcribir") || inicio.contains("can't assist")
                || inicio.contains("cannot assist");
    }

    /** Texto transcrito, o null si el modelo no devolvio una transcripcion. */
    private String pedirTranscripcion(Media media, String origen) {
        String texto = llamarModeloVision(media);
        if (texto == null || texto.isBlank()) {
            log.warn("{}: el modelo de vision no devolvio texto", origen);
            return null;
        }
        if (esNegativa(texto)) {
            log.warn("{}: el modelo {} se nego a transcribir; no se indexa su respuesta", origen, modeloVision);
            return null;
        }
        return texto;
    }

    private String llamarModeloVision(Media media) {
        return ejecutarConReintento(() -> chatClient.prompt()
                .messages(UserMessage.builder()
                        .text(instruccionTranscripcion(modeloVision))
                        .media(media)
                        .build())
                .options(OllamaChatOptions.builder()
                        .model(modeloVision)
                        .temperature(0.0)
                        .numCtx(CONTEXTO_TRANSCRIPCION)
                        .build())
                .call()
                .content());
    }

    /** glm-ocr es un modelo de OCR y espera la consigna corta con la que fue entrenado. */
    static String instruccionTranscripcion(String modelo) {
        if (modelo.toLowerCase(Locale.ROOT).contains("ocr")) {
            return "OCR:";
        }
        return "Transcribe fielmente el texto normativo visible, en espanol, conservando articulos y numeros. "
                + "No resumas ni agregues comentarios.";
    }

    private Document documentoPagina(String texto, String relativo, Integer pagina, boolean transcripcion) {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("archivo", relativo);
        metadata.put("transcripcion", transcripcion);
        if (pagina != null) {
            metadata.put("page_number", pagina);
        }
        return new Document(texto, metadata);
    }

    private void agregar(List<Document> trozos) {
        for (int inicio = 0; inicio < trozos.size(); inicio += LOTE) {
            List<Document> lote = trozos.subList(inicio, Math.min(inicio + LOTE, trozos.size()));
            ejecutarConReintento(() -> {
                vectorStore.add(lote);
                return null;
            });
        }
    }

    private <T> T ejecutarConReintento(java.util.function.Supplier<T> accion) {
        RuntimeException ultimo = null;
        for (int intento = 1; intento <= 4; intento++) {
            try {
                return accion.get();
            }
            catch (RuntimeException ex) {
                ultimo = ex;
                if (!esTransitorio(ex) || intento == 4) {
                    throw ex;
                }
                long espera = 5_000L * intento;
                log.warn("Ollama no respondio ({}). Reintento {} en {} s", ex.getMessage(), intento, espera / 1000);
                pausa(espera);
            }
        }
        throw ultimo;
    }

    /** Errores de red o de carga del modelo en Ollama que suelen resolverse reintentando. */
    static boolean esTransitorio(Throwable error) {
        for (Throwable actual = error; actual != null; actual = actual.getCause()) {
            if (actual instanceof java.io.IOException || actual instanceof java.util.concurrent.TimeoutException) {
                return true;
            }
            String mensaje = actual.getMessage() == null ? "" : actual.getMessage().toLowerCase(Locale.ROOT);
            if (mensaje.contains("connection refused") || mensaje.contains("timed out") || mensaje.contains("timeout")
                    || mensaje.contains("503") || mensaje.contains("502") || mensaje.contains("429")) {
                return true;
            }
        }
        return false;
    }

    private void pausa(long millis) {
        try {
            Thread.sleep(millis);
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("La ingesta fue interrumpida", ex);
        }
    }

    private List<Document> trocear(List<Document> paginas, String relativo) {
        if (paginas.isEmpty()) {
            return List.of();
        }
        List<Document> porArticulo = articuloSplitter.trocear(paginas);
        if (porArticulo != null) {
            log.info("{}: troceado por articulos", relativo);
            return porArticulo;
        }
        log.info("{}: sin articulos reconocibles, troceo por tokens", relativo);
        List<Document> trozos = new ArrayList<>();
        for (Document pagina : paginas) {
            for (Document trozo : splitter.apply(List.of(pagina))) {
                if (trozo.getText() == null || trozo.getText().isBlank()) {
                    continue;
                }
                trozos.add(new Document(trozo.getText(), new HashMap<>(pagina.getMetadata())));
            }
        }
        return trozos;
    }
}
