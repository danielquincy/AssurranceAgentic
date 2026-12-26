package com.seguridadsocial.asistente.chat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seguridadsocial.asistente.normativa.NormativaCatalogoService;
import com.seguridadsocial.asistente.rag.BuscadorHibrido;
import com.seguridadsocial.asistente.rag.MetadataDocumentPostProcessor;
import com.seguridadsocial.asistente.rag.SeguimientoQueryTransformer;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;
import org.springframework.ai.rag.retrieval.search.VectorStoreDocumentRetriever;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Service
public class AsistenteChatService {

    private static final Logger log = LoggerFactory.getLogger(AsistenteChatService.class);

    static final String AVISO_RECORTADA =
            "\n\nLa respuesta se corto por su longitud. Haz una pregunta mas concreta para ver el resto.";

    static final String FUERA_DE_TEMA =
            "No encontre nada sobre eso en la normativa disponible. Preguntame por pensiones, cotizaciones, "
                    + "riesgos profesionales, beneficios de jubilados, seguros u otro tema de las leyes cargadas.";

    /** Preguntas sobre los propios documentos: no se parecen a ningun articulo y las resuelven las herramientas. */
    private static final Pattern SOBRE_DOCUMENTOS = Pattern.compile(
            "(?iu)\\b(?:ley|leyes|decretos?|reglamentos?|normas?|normativas?|documentos?|archivos?|art[ií]culos?)\\b");

    /** "¿Que leyes tienes disponibles?": la lista sale del indice, sin que el modelo la resuma o la invente. */
    private static final Pattern PIDE_CATALOGO = Pattern.compile(
            "(?iu)^.*\\b(?:leyes|decretos|reglamentos|normas|normativas?|documentos|archivos)\\b.{0,20}"
                    + "\\b(?:tienes|tiene|hay|conoces|manejas|existen|disponibles?|cargad[oa]s?|puedo consultar)"
                    + "(?:\\s+(?:disponibles?|cargad[oa]s?|indexad[oa]s?))?[\\s?.!]*$");

    private final ChatClient chatClient;
    private final ChatMemory chatMemory;
    private final NormativaCatalogoService catalogoService;
    private final BuscadorHibrido buscador;
    private final SeguimientoQueryTransformer seguimiento = new SeguimientoQueryTransformer();
    private final ObservationRegistry observationRegistry;
    private final ObjectMapper objectMapper;

    public AsistenteChatService(
            @Qualifier("asistenteChatClient") ChatClient chatClient,
            ChatMemory chatMemory,
            NormativaCatalogoService catalogoService,
            BuscadorHibrido buscador,
            ObservationRegistry observationRegistry,
            ObjectMapper objectMapper) {
        this.chatClient = chatClient;
        this.chatMemory = chatMemory;
        this.catalogoService = catalogoService;
        this.buscador = buscador;
        this.observationRegistry = observationRegistry;
        this.objectMapper = objectMapper;
    }

    public Flux<ServerSentEvent<String>> responder(ChatSolicitud solicitud) {
        return Flux.defer(() -> {
                    Observation observation = Observation.createNotStarted("asistente.respuesta", observationRegistry)
                            .start();
                    AtomicBoolean citasEmitidas = new AtomicBoolean();
                    AtomicBoolean error = new AtomicBoolean();
                    StringBuilder acumuladoVisible = new StringBuilder();
                    AtomicBoolean textoBloqueado = new AtomicBoolean();

                    try {
                        sembrarMemoria(solicitud);
                    }
                    catch (RuntimeException ex) {
                        log.warn("No se pudo sembrar la memoria de chat: {}", ex.getMessage());
                    }

                    Flux<ServerSentEvent<String>> inicio = Flux.just(evento("estado", "Buscando en la normativa"));
                    Flux<ServerSentEvent<String>> respuesta = archivoFiltro(solicitud.archivo())
                            .map(Optional::of)
                            .defaultIfEmpty(Optional.empty())
                            .publishOn(Schedulers.boundedElastic())
                            .flatMapMany(archivo -> pideCatalogo(solicitud.pregunta()) ? catalogo()
                                    : fueraDeTema(solicitud, archivo.orElse(null))
                                    ? Flux.just(evento("token", FUERA_DE_TEMA))
                                    : streamModelo(solicitud, archivo.orElse(null), citasEmitidas,
                                            acumuladoVisible, textoBloqueado));

                    return inicio.concatWith(respuesta)
                            .timeout(Duration.ofSeconds(180))
                            .doOnCancel(() -> error.set(true))
                            .onErrorResume(ex -> {
                                error.set(true);
                                return Flux.just(evento("token", mensajeError(ex)));
                            })
                            .doFinally(signal -> {
                                observation.lowCardinalityKeyValue("resultado", error.get() ? "error" : "ok");
                                observation.stop();
                            });
                })
                .subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(ex -> Flux.just(evento("token", mensajeError(ex))));
    }

    static boolean pideCatalogo(String pregunta) {
        return PIDE_CATALOGO.matcher(pregunta.replaceAll("\\s+", " ").strip()).matches();
    }

    private Flux<ServerSentEvent<String>> catalogo() {
        return catalogoService.catalogo()
                .map(documento -> "- " + nombreLegible(documento.archivo()))
                .collectList()
                .map(lineas -> lineas.isEmpty()
                        ? "Todavia no hay documentos indexados."
                        : "Puedo consultar estos " + lineas.size() + " documentos:\n\n" + String.join("\n", lineas))
                .flux()
                .map(texto -> evento("token", texto));
    }

    static String nombreLegible(String archivo) {
        return archivo.substring(archivo.lastIndexOf('/') + 1).replaceFirst("\\.[^.]+$", "").replace('_', ' ');
    }

    /**
     * Los modelos pequenos contestan con conocimientos generales aunque se les prohiba. Si ningun
     * fragmento trata la pregunta se responde aqui, sin llamar al modelo.
     */
    boolean fueraDeTema(ChatSolicitud solicitud, String archivo) {
        if (SOBRE_DOCUMENTOS.matcher(solicitud.pregunta()).find()) {
            return false;
        }
        Query consulta = Query.builder()
                .text(solicitud.pregunta())
                .history(chatMemory.get(solicitud.conversacionId()))
                .build();
        return !buscador.hayNormativaSobre(seguimiento.transform(consulta).text(), archivo);
    }

    Flux<ServerSentEvent<String>> componerStream(
            Flux<ChatResponse> fuente,
            AtomicBoolean citasEmitidas) {
        StringBuilder acumulado = new StringBuilder();
        AtomicBoolean bloqueado = new AtomicBoolean();
        return Flux.just(evento("estado", "Buscando en la normativa"))
                .concatWith(fuente.concatMap(respuesta -> eventosDeRespuesta(
                        respuesta, citasEmitidas, acumulado, bloqueado)));
    }

    private Flux<ServerSentEvent<String>> streamModelo(
            ChatSolicitud solicitud,
            String archivo,
            AtomicBoolean citasEmitidas,
            StringBuilder acumuladoVisible,
            AtomicBoolean textoBloqueado) {
        ChatClient.ChatClientRequestSpec spec = chatClient.prompt()
                .user(solicitud.pregunta())
                .advisors(advisors -> {
                    advisors.param(ChatMemory.CONVERSATION_ID, solicitud.conversacionId());
                    if (archivo != null) {
                        advisors.param(
                                VectorStoreDocumentRetriever.FILTER_EXPRESSION,
                                new FilterExpressionBuilder().eq("archivo", archivo).build());
                    }
                });
        return spec.stream()
                .chatResponse()
                .concatMap(respuesta -> eventosDeRespuesta(
                        respuesta, citasEmitidas, acumuladoVisible, textoBloqueado));
    }

    private Flux<ServerSentEvent<String>> eventosDeRespuesta(
            ChatResponse respuesta,
            AtomicBoolean citasEmitidas,
            StringBuilder acumuladoVisible,
            AtomicBoolean textoBloqueado) {
        List<ServerSentEvent<String>> eventos = new ArrayList<>();
        List<Document> documentos = documentosRecuperados(respuesta);
        if (!documentos.isEmpty() && citasEmitidas.compareAndSet(false, true)) {
            for (Document documento : documentos) {
                eventos.add(evento("cita", jsonCita(documento)));
            }
        }
        String texto = texto(respuesta);
        // Un token puede ser solo un espacio o un salto de linea: descartarlo pega las palabras.
        if (!texto.isEmpty()) {
            if (textoBloqueado.get()) {
                return Flux.fromIterable(eventos);
            }
            acumuladoVisible.append(texto);
            if (RespuestaTextoSanitizer.esBasura(acumuladoVisible.toString())
                    || RespuestaTextoSanitizer.esBasura(texto)) {
                if (textoBloqueado.compareAndSet(false, true)) {
                    log.warn("Se omitio texto con SQL o tool-call inventado por el modelo");
                    eventos.add(evento("token", RespuestaTextoSanitizer.MENSAJE_BLOQUEADO));
                }
            }
            else {
                eventos.add(evento("token", texto));
            }
        }
        if (recortada(respuesta) && !textoBloqueado.get()) {
            eventos.add(evento("token", AVISO_RECORTADA));
        }
        return Flux.fromIterable(eventos);
    }

    /**
     * El RetrievalAugmentationAdvisor deja en los metadatos de cada ChatResponse los documentos
     * recuperados para el turno. Se leen de ahi, sin depender del hilo que ejecuto la busqueda.
     */
    static List<Document> documentosRecuperados(ChatResponse respuesta) {
        if (respuesta == null || respuesta.getMetadata() == null) {
            return List.of();
        }
        Object valor = respuesta.getMetadata().get(RetrievalAugmentationAdvisor.DOCUMENT_CONTEXT);
        if (!(valor instanceof List<?> lista)) {
            return List.of();
        }
        List<Document> documentos = new ArrayList<>();
        for (Object elemento : lista) {
            if (elemento instanceof Document documento) {
                documentos.add(documento);
            }
        }
        return documentos;
    }

    private void sembrarMemoria(ChatSolicitud solicitud) {
        if (!StringUtils.hasText(solicitud.conversacionId())) {
            return;
        }
        List<Message> existentes = chatMemory.get(solicitud.conversacionId());
        if (existentes != null && !existentes.isEmpty()) {
            return;
        }
        if (solicitud.historial() == null || solicitud.historial().isEmpty()) {
            return;
        }
        List<Message> semilla = new ArrayList<>();
        for (ChatSolicitud.MensajeHistorial mensaje : solicitud.historial()) {
            if (mensaje == null || !StringUtils.hasText(mensaje.texto())) {
                continue;
            }
            if ("asistente".equalsIgnoreCase(mensaje.rol())) {
                semilla.add(new AssistantMessage(mensaje.texto()));
            }
            else if ("usuario".equalsIgnoreCase(mensaje.rol())) {
                semilla.add(new UserMessage(mensaje.texto()));
            }
        }
        if (!semilla.isEmpty()) {
            Message ultimo = semilla.get(semilla.size() - 1);
            if (ultimo instanceof UserMessage && ultimo.getText().equals(solicitud.pregunta())) {
                semilla.remove(semilla.size() - 1);
            }
        }
        if (!semilla.isEmpty()) {
            chatMemory.add(solicitud.conversacionId(), semilla);
        }
    }

    /**
     * Devuelve el archivo por el que filtrar solo si esta indexado; vacio si no hay filtro o si no
     * existe (en ese caso se busca en toda la normativa).
     */
    private Mono<String> archivoFiltro(String archivo) {
        if (!StringUtils.hasText(archivo)) {
            return Mono.empty();
        }
        String limpio = archivo.trim().replace('\\', '/');
        return catalogoService.existe(limpio)
                .filter(Boolean::booleanValue)
                .map(existe -> limpio)
                .onErrorResume(ex -> {
                    log.warn("No se pudo validar el filtro por ley {}: {}", limpio, ex.getMessage());
                    return Mono.empty();
                });
    }

    private String jsonCita(Document documento) {
        Map<String, Object> cita = new LinkedHashMap<>();
        cita.put("archivo", documento.getMetadata().getOrDefault("archivo", "desconocida"));
        Object pagina = documento.getMetadata().get("page_number");
        if (pagina != null) {
            cita.put("pagina", pagina);
        }
        Object articulo = documento.getMetadata().get("articulo");
        if (articulo != null) {
            cita.put("articulo", String.valueOf(articulo));
        }
        String texto = sinEncabezadoFuente(documento.getText());
        cita.put("extracto", texto.length() > 280 ? texto.substring(0, 280) + "…" : texto);
        try {
            return objectMapper.writeValueAsString(cita);
        }
        catch (JsonProcessingException ex) {
            return "{\"archivo\":\"desconocida\",\"extracto\":\"\"}";
        }
    }

    /** Quita la linea "Fuente: ..." que antepone MetadataDocumentPostProcessor para el modelo. */
    static String sinEncabezadoFuente(String texto) {
        if (texto == null) {
            return "";
        }
        if (texto.startsWith(MetadataDocumentPostProcessor.PREFIJO)) {
            int salto = texto.indexOf('\n');
            return salto < 0 ? "" : texto.substring(salto + 1);
        }
        return texto;
    }

    static ServerSentEvent<String> evento(String nombre, String datos) {
        return ServerSentEvent.<String>builder().event(nombre).data(datos).build();
    }

    /** Ollama termina con "length" cuando alcanza num-predict. */
    private static boolean recortada(ChatResponse respuesta) {
        return respuesta.getResult() != null && respuesta.getResult().getMetadata() != null
                && "length".equalsIgnoreCase(respuesta.getResult().getMetadata().getFinishReason());
    }

    private String texto(ChatResponse respuesta) {
        if (respuesta.getResult() == null || respuesta.getResult().getOutput() == null) {
            return "";
        }
        String texto = respuesta.getResult().getOutput().getText();
        return texto == null ? "" : texto;
    }

    private String mensajeError(Throwable error) {
        StringBuilder cadena = new StringBuilder();
        for (Throwable actual = error; actual != null && cadena.length() < 4_000; actual = actual.getCause()) {
            cadena.append(actual.getClass().getSimpleName()).append(": ").append(actual.getMessage()).append('\n');
        }
        String detalle = cadena.toString();
        String minusculas = detalle.toLowerCase();
        if (minusculas.contains("connection refused") || minusculas.contains("connectexception")) {
            return "No pude conectar con el modelo de lenguaje (Ollama). Revisa que este en marcha.";
        }
        if (detalle.contains("404") && minusculas.contains("model")) {
            return "El modelo configurado no esta descargado en Ollama.";
        }
        if (detalle.contains("400")) {
            return "El modelo rechazo el turno. Vuelve a formular la pregunta.";
        }
        if (error instanceof java.util.concurrent.TimeoutException || detalle.toLowerCase().contains("timeout")) {
            return "La respuesta tardo demasiado. Intentalo de nuevo.";
        }
        return "No pude completar la respuesta. Intentalo de nuevo.";
    }
}
