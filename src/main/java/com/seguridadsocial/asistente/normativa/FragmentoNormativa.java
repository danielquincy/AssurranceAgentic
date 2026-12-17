package com.seguridadsocial.asistente.normativa;

public record FragmentoNormativa(
        String id,
        String archivo,
        Integer pagina,
        String texto,
        boolean transcripcion) {
}
