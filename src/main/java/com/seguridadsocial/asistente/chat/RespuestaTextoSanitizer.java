package com.seguridadsocial.asistente.chat;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Detecta cuando el modelo escribe como texto visible una llamada a herramienta en JSON o una
 * consulta SQL inventada. Los modelos pequenos de Ollama lo hacen a veces; esa salida no se
 * muestra al usuario.
 */
public final class RespuestaTextoSanitizer {

    static final String MENSAJE_BLOQUEADO =
            "No pude generar una respuesta valida. Reformula la pregunta sobre la normativa de los documentos.";

    private static final String FIN_TABLA =
            "(?=(?i)(?:where|join|limit|group|order|having|on|and|or|left|right|inner|outer|full|union|\\)|;|,|\\s|$))";

    private static final Pattern TOOL_JSON = Pattern.compile(
            "(?is)\\{\\s*\"name\"\\s*:\\s*\"[a-z_][a-z0-9_]*\"\\s*,\\s*\"(?:parameters|arguments)\"\\s*:"
                    + "|\"(?:parameters|arguments)\"\\s*:\\s*\\{\\s*\"sql\"");

    private static final Pattern SELECT_FROM_TABLA = Pattern.compile(
            "(?is)\\bSELECT\\b.+?\\bFROM\\b\\s+([a-zA-Z_][a-zA-Z0-9_]*)" + FIN_TABLA);

    private RespuestaTextoSanitizer() {
    }

    public static boolean esBasura(String texto) {
        if (texto == null || texto.isBlank()) {
            return false;
        }
        if (TOOL_JSON.matcher(texto).find()) {
            return true;
        }
        String compacto = texto.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
        if (compacto.contains("\"parameters\":{\"sql\"") || compacto.contains("\"arguments\":{\"sql\"")) {
            return true;
        }
        String normalizado = normalizarSql(texto);
        Matcher from = SELECT_FROM_TABLA.matcher(normalizado);
        return from.find();
    }

    /** Inserta espacios minimos ante palabras clave SQL pegadas por el stream. */
    static String normalizarSql(String sql) {
        String s = sql.replace("```sql", " ").replace("```", " ");
        s = s.replaceAll("(?i)(SELECT)(?=[a-z_*(\"'])", "$1 ");
        s = s.replaceAll("(?i)(FROM)(?=[a-z_])", "$1 ");
        s = s.replaceAll("(?i)(WHERE|JOIN|LIMIT|GROUP|ORDER|HAVING|AND|OR|ON|COUNT)(?=[a-z_\"'(])", "$1 ");
        s = s.replaceAll("(?i)\\bCOUNT\\s+\\(", "COUNT(");
        return s.replaceAll("\\s+", " ").trim();
    }
}
