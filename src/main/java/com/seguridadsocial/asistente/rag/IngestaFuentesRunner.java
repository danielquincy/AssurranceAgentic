package com.seguridadsocial.asistente.rag;

import com.seguridadsocial.asistente.config.FuentesProperties;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.content.Media;
import org.springframework.ai.document.Document;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.reader.pdf.PagePdfDocumentReader;
import org.springframework.ai.reader.pdf.config.PdfDocumentReaderConfig;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeTypeUtils;
import org.springframework.util.StringUtils;

@Component
@Profile("ingest")
public class IngestaFuentesRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(IngestaFuentesRunner.class);
    private static final int LOTE = 16;
    private static final Set<String> PDF_SIN_TEXTO = Set.of(
            "decreto_pension_reducida.pdf",
            "decreto_reglamento_general_a_la_ley_de_seguridad_social.pdf");

    private final FuentesProperties fuentesProperties;
    private final VectorStore vectorStore;
    private final JdbcTemplate jdbcTemplate;
    private final ChatClient chatClient;
    private final TokenTextSplitter splitter = new TokenTextSplitter();
    private final String modeloVision;

    public IngestaFuentesRunner(
            FuentesProperties fuentesProperties,
            VectorStore vectorStore,
            JdbcTemplate jdbcTemplate,
            ChatClient.Builder chatClientBuilder,
            @Value("${asistente.ingesta.modelo-vision:}") String modeloVision) {
        this.fuentesProperties = fuentesProperties;
        this.vectorStore = vectorStore;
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
            for (Path archivo : fuentes) {
                procesar(directorio, archivo);
            }
        }
        log.info("Ingesta terminada");
    }

    private void procesar(Path directorio, Path archivo) {
        String relativo = directorio.relativize(archivo).toString().replace('\\', '/');
        String nombre = archivo.getFileName().toString().toLowerCase(Locale.ROOT);
        if (!nombre.endsWith(".pdf") && !nombre.endsWith(".jpg") && !nombre.endsWith(".jpeg")) {
            log.info("Se omite un archivo que no es PDF ni imagen: {}", relativo);
            return;
        }
        try {
            if (yaIndexado(relativo)) {
                log.info("Ya indexado: {}", relativo);
                return;
            }
            boolean transcripcion = nombre.endsWith(".jpg") || nombre.endsWith(".jpeg") || PDF_SIN_TEXTO.contains(nombre);
            if (transcripcion && !visionDisponible()) {
                log.warn("Se omite {}: requiere modelo de vision (OLLAMA_VISION_MODEL=llava)", relativo);
                return;
            }
            List<Document> paginas = transcripcion ? transcribir(archivo, relativo) : leerPdf(archivo, relativo);
            List<Document> trozos = trocear(paginas, relativo, transcripcion);
            if (trozos.isEmpty()) {
                log.warn("Sin texto util: {}", relativo);
                return;
            }
            agregar(trozos);
            log.info("Indexado {} en {} fragmentos", relativo, trozos.size());
            pausa(1_500);
        }
        catch (Exception ex) {
            log.error("No se pudo indexar {}: {}", relativo, ex.getMessage());
        }
    }

    private boolean yaIndexado(String archivo) {
        Integer total = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM vector_store WHERE metadata->>'archivo' = ?",
                Integer.class,
                archivo);
        return total != null && total > 0;
    }

    private List<Document> leerPdf(Path archivo, String relativo) {
        PagePdfDocumentReader lector = new PagePdfDocumentReader(
                new FileSystemResource(archivo),
                PdfDocumentReaderConfig.defaultConfig());
        List<Document> paginas = new ArrayList<>();
        for (Document pagina : lector.get()) {
            if (pagina.getText() == null || pagina.getText().isBlank()) {
                continue;
            }
            paginas.add(new Document(pagina.getText(), metadata(pagina, relativo, false)));
        }
        return paginas;
    }

    private List<Document> transcribir(Path archivo, String relativo) throws IOException {
        if (archivo.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            return transcribirPaginas(archivo, relativo);
        }
        String texto = pedirTranscripcion(new Media(MimeTypeUtils.IMAGE_JPEG, new FileSystemResource(archivo)));
        return List.of(documentoTranscrito(texto, relativo, null));
    }

    private List<Document> transcribirPaginas(Path archivo, String relativo) throws IOException {
        List<Document> paginas = new ArrayList<>();
        try (PDDocument pdf = Loader.loadPDF(archivo.toFile())) {
            PDFRenderer renderer = new PDFRenderer(pdf);
            int total = pdf.getNumberOfPages();
            for (int indice = 0; indice < total; indice++) {
                BufferedImage imagen = renderer.renderImageWithDPI(indice, 110);
                ByteArrayOutputStream salida = new ByteArrayOutputStream();
                ImageIO.write(imagen, "png", salida);
                log.info("Transcribiendo {} pagina {}/{}", relativo, indice + 1, total);
                String texto = pedirTranscripcion(new Media(MimeTypeUtils.IMAGE_PNG, new ByteArrayResource(salida.toByteArray())));
                if (texto != null && !texto.isBlank()) {
                    paginas.add(documentoTranscrito(texto, relativo, indice + 1));
                }
                pausa(1_200);
            }
        }
        return paginas;
    }

    private boolean visionDisponible() {
        return modeloVision != null;
    }

    private String pedirTranscripcion(Media media) {
        return ejecutarConReintento(() -> chatClient.prompt()
                .messages(UserMessage.builder()
                        .text("Transcribe fielmente el texto normativo visible, en espanol, conservando articulos y numeros. No resumas ni agregues comentarios.")
                        .media(media)
                        .build())
                .options(OllamaChatOptions.builder()
                        .model(modeloVision)
                        .temperature(0.0)
                        .build())
                .call()
                .content());
    }

    private Document documentoTranscrito(String texto, String relativo, Integer pagina) {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("archivo", relativo);
        metadata.put("transcripcion", true);
        if (pagina != null) {
            metadata.put("page_number", pagina);
        }
        return new Document(texto == null ? "" : texto, metadata);
    }

    private void agregar(List<Document> trozos) {
        for (int inicio = 0; inicio < trozos.size(); inicio += LOTE) {
            List<Document> lote = trozos.subList(inicio, Math.min(inicio + LOTE, trozos.size()));
            ejecutarConReintento(() -> {
                vectorStore.add(lote);
                return null;
            });
            pausa(800);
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
                if (!esCuota(ex) || intento == 4) {
                    throw ex;
                }
                log.warn("Cuota de Gemini alcanzada. Reintento {} tras una espera", intento);
                pausa(25_000);
            }
        }
        throw ultimo;
    }

    private boolean esCuota(Throwable error) {
        String mensaje = error.getMessage() == null ? "" : error.getMessage().toLowerCase(Locale.ROOT);
        return mensaje.contains("429") || mensaje.contains("quota") || mensaje.contains("rate");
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

    private Map<String, Object> metadata(Document documento, String relativo, boolean transcripcion) {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("archivo", relativo);
        metadata.put("transcripcion", transcripcion);
        copiarSiEsSimple(metadata, documento, "page_number");
        copiarSiEsSimple(metadata, documento, "end_page_number");
        copiarSiEsSimple(metadata, documento, "file_name");
        return metadata;
    }

    private void copiarSiEsSimple(Map<String, Object> destino, Document documento, String clave) {
        Object valor = documento.getMetadata().get(clave);
        if (valor instanceof String || valor instanceof Number) {
            destino.put(clave, valor);
        }
    }

    private List<Document> trocear(List<Document> paginas, String relativo, boolean transcripcion) {
        if (paginas.isEmpty()) {
            return List.of();
        }
        return splitter.apply(paginas).stream()
                .filter(documento -> documento.getText() != null && !documento.getText().isBlank())
                .map(documento -> new Document(documento.getText(), metadata(documento, relativo, transcripcion)))
                .toList();
    }
}
