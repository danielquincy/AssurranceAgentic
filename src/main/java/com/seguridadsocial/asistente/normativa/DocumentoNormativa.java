package com.seguridadsocial.asistente.normativa;

public record DocumentoNormativa(
        String archivo,
        long fragmentos,
        Integer paginaMaxima,
        boolean transcripcion) {
}
