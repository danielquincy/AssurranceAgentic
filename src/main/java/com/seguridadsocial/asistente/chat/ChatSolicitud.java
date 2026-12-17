package com.seguridadsocial.asistente.chat;

import java.util.List;

public record ChatSolicitud(
        String pregunta,
        String conversacionId,
        String archivo,
        List<MensajeHistorial> historial) {

    public record MensajeHistorial(String rol, String texto) {
    }
}
