package com.seguridadsocial.asistente.chat;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;

@RestController
public class ChatController {

    private static final int MAX_PREGUNTA = 4_000;

    private final AsistenteChatService asistenteChatService;

    public ChatController(AsistenteChatService asistenteChatService) {
        this.asistenteChatService = asistenteChatService;
    }

    @PostMapping(path = "/api/v1/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> stream(@RequestBody ChatSolicitud solicitud) {
        if (solicitud == null || !StringUtils.hasText(solicitud.pregunta())) {
            return Flux.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "La pregunta es obligatoria."));
        }
        if (solicitud.pregunta().length() > MAX_PREGUNTA) {
            return Flux.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "La pregunta es demasiado larga."));
        }
        if (!StringUtils.hasText(solicitud.conversacionId())) {
            return Flux.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "La conversacion es obligatoria."));
        }
        ChatSolicitud limpia = new ChatSolicitud(
                solicitud.pregunta().trim(),
                solicitud.conversacionId().trim(),
                StringUtils.hasText(solicitud.archivo()) ? solicitud.archivo().trim() : null,
                solicitud.historial());
        return asistenteChatService.responder(limpia);
    }
}
