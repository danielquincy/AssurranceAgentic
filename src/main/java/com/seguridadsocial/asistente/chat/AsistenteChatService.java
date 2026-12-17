package com.seguridadsocial.asistente.chat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seguridadsocial.asistente.normativa.NormativaCatalogoService;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.retrieval.search.VectorStoreDocumentRetriever;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

@Service
public class AsistenteChatService {

    private static final Logger log = LoggerFactory.getLogger(AsistenteChatService.class);

    private final ChatClient chatClient;
    private final ChatMemory chatMemory;
    private final TurnoHolder turnoHolder;
    private final NormativaCatalogoService catalogoService;
    private final ObservationRegistry observationRegistry;
    private final ObjectMapper objectMapper;

    public AsistenteChatService(
            @Qualifier("asistenteChatClient") ChatClient chatClient,
            ChatMemory chatMemory,
            TurnoHolder turnoHolder,
            NormativaCatalogoService catalogoService,
            ObservationRegistry observationRegistry,
            ObjectMapper objectMapper) {
        this.chatClient = chatClient;
        this.chatMemory = chatMemory;
        this.turnoHolder = turnoHolder;
        this.catalogoService = catalogoService;
        this.observationRegistry = observationRegistry;
        this.objectMapper = objectMapper;
    }

    public Flux<ServerSentEvent<String>> responder(ChatSolicitud solicitud) {
        return Flux.defer(() -> {
                    TurnoContexto turno = new TurnoContexto();
                    turnoHolder.bind(turno);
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
                    Flux<ServerSentEvent<String>> respuesta = streamModelo(
                            solicitud, turno, citasEmitidas, acumuladoVisible, textoBloqueado);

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
                                turnoHolder.unbind();
                            });
                })
                .subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(ex -> Flux.just(evento("token", mensajeError(ex))));
    }

    Flux<ServerSentEvent<String>> componerStream(
            Flux<ChatResponse> fuente,
            TurnoContexto turno,
            AtomicBoolean citasEmitidas) {
        StringBuilder acumulado = new StringBuilder();
        AtomicBoolean bloqueado = new AtomicBoolean();
        return Flux.just(evento("estado", "Buscando en la normativa"))
                .concatWith(fuente.concatMap(respuesta -> eventosDeRespuesta(
                        respuesta, turno, citasEmitidas, acumulado, bloqueado)));
    }

    private Flux<ServerSentEvent<String>> streamModelo(
            ChatSolicitud solicitud,
            TurnoContexto turno,
            AtomicBoolean citasEmitidas,
            StringBuilder acumuladoVisible,
            AtomicBoolean textoBloqueado) {
        String archivo = normalizarArchivo(solicitud.archivo());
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
                        respuesta, turno, citasEmitidas, acumuladoVisible, textoBloqueado));
    }

    private Flux<ServerSentEvent<String>> eventosDeRespuesta(
            ChatResponse respuesta,
            TurnoContexto turno,
            AtomicBoolean citasEmitidas,
            StringBuilder acumuladoVisible,
            AtomicBoolean textoBloqueado) {
        List<ServerSentEvent<String>> eventos = new ArrayList<>();
        if (citasEmitidas.compareAndSet(false, true)) {
            for (Document documento : turno.documentos()) {
                eventos.add(evento("cita", jsonCita(documento)));
            }
        }
        String texto = texto(respuesta);
        if (!texto.isBlank()) {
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
        return Flux.fromIterable(eventos);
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

    private String normalizarArchivo(String archivo) {
        if (!StringUtils.hasText(archivo)) {
            return null;
        }
        String limpio = archivo.trim().replace('\\', '/');
        try {
            return catalogoService.existe(limpio) ? limpio : null;
        }
        catch (RuntimeException ex) {
            return null;
        }
    }

    private String jsonCita(Document documento) {
        Map<String, Object> cita = new LinkedHashMap<>();
        cita.put("archivo", documento.getMetadata().getOrDefault("archivo", "desconocida"));
        Object pagina = documento.getMetadata().get("page_number");
        if (pagina != null) {
            cita.put("pagina", pagina);
        }
        String texto = documento.getText() == null ? "" : documento.getText();
        cita.put("extracto", texto.length() > 280 ? texto.substring(0, 280) + "…" : texto);
        try {
            return objectMapper.writeValueAsString(cita);
        }
        catch (JsonProcessingException ex) {
            return "{\"archivo\":\"desconocida\",\"extracto\":\"\"}";
        }
    }

    static ServerSentEvent<String> evento(String nombre, String datos) {
        return ServerSentEvent.<String>builder().event(nombre).data(datos).build();
    }

    private String texto(ChatResponse respuesta) {
        if (respuesta.getResult() == null || respuesta.getResult().getOutput() == null) {
            return "";
        }
        String texto = respuesta.getResult().getOutput().getText();
        return texto == null ? "" : texto;
    }

    private String mensajeError(Throwable error) {
        String detalle = error.getMessage() == null ? "" : error.getMessage();
        if (detalle.contains("400") || detalle.contains("thought_signature") || detalle.contains("INVALID_ARGUMENT")) {
            return "El modelo rechazo el turno. Vuelve a formular la pregunta.";
        }
        if (error instanceof java.util.concurrent.TimeoutException || detalle.toLowerCase().contains("timeout")) {
            return "La respuesta tardo demasiado. Intentalo de nuevo.";
        }
        return "No pude completar la respuesta. Intentalo de nuevo.";
    }
}
