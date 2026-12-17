package com.seguridadsocial.asistente.agente;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Herramientas que el modelo puede invocar durante el chat (tool calling de Spring AI). Permiten
 * al asistente actuar como agente: ver que leyes hay, buscar dentro de una ley concreta y leer un
 * articulo completo por su numero, en lugar de depender solo de los fragmentos del RAG.
 *
 * <p>Spring AI las ejecuta fuera del hilo de eventos (boundedElastic), por eso usan JDBC.
 */
@Component
public class NormativaHerramientas {

    private static final Logger log = LoggerFactory.getLogger(NormativaHerramientas.class);
    private static final int MAX_TEXTO = 1_500;
    private static final int MAX_ARTICULO = 6_000;

    private final JdbcTemplate jdbcTemplate;
    private final VectorStore vectorStore;

    public NormativaHerramientas(JdbcTemplate jdbcTemplate, VectorStore vectorStore) {
        this.jdbcTemplate = jdbcTemplate;
        this.vectorStore = vectorStore;
    }

    public record Normativa(String archivo, long fragmentos, Integer paginas) {
    }

    public record Resultado(String archivo, Integer pagina, String articulo, String texto) {
    }

    public record Articulo(String archivo, String articulo, Integer pagina, String texto, String aviso) {
    }

    @Tool(name = "listar_normativas",
            description = "Lista las leyes, decretos y reglamentos disponibles en el indice, con su ruta de archivo. "
                    + "Usala para saber que normativa existe o para obtener el nombre exacto de un archivo.")
    public List<Normativa> listarNormativas() {
        log.info("Herramienta listar_normativas");
        return jdbcTemplate.query("""
                        SELECT metadata->>'archivo' AS archivo,
                               COUNT(*) AS fragmentos,
                               MAX(NULLIF(metadata->>'page_number', '')::int) AS paginas
                        FROM vector_store
                        WHERE metadata->>'archivo' IS NOT NULL
                        GROUP BY metadata->>'archivo'
                        ORDER BY metadata->>'archivo'
                        """,
                (fila, numero) -> new Normativa(
                        fila.getString("archivo"),
                        fila.getLong("fragmentos"),
                        (Integer) fila.getObject("paginas")));
    }

    @Tool(name = "buscar_en_normativa",
            description = "Busqueda semantica de fragmentos de normativa. Opcionalmente restringida a un archivo. "
                    + "Usala cuando necesites mas texto del que ya tienes o cuando la pregunta trate de una ley concreta.")
    public List<Resultado> buscarEnNormativa(
            @ToolParam(description = "Que buscar, en lenguaje natural") String consulta,
            @ToolParam(description = "Ruta o parte del nombre del archivo, por ejemplo Ley_organica. Vacio para buscar en todo",
                    required = false) String archivo) {
        log.info("Herramienta buscar_en_normativa: consulta='{}' archivo='{}'", consulta, archivo);
        if (!StringUtils.hasText(consulta)) {
            return List.of();
        }
        SearchRequest.Builder peticion = SearchRequest.builder().query(consulta).topK(5).similarityThreshold(0.2);
        String resuelto = StringUtils.hasText(archivo) ? resolverArchivo(archivo) : null;
        if (resuelto != null) {
            peticion.filterExpression(new FilterExpressionBuilder().eq("archivo", resuelto).build());
        }
        List<Document> documentos = vectorStore.similaritySearch(peticion.build());
        List<Resultado> resultados = new ArrayList<>();
        for (Document documento : documentos == null ? List.<Document>of() : documentos) {
            Map<String, Object> metadata = documento.getMetadata();
            resultados.add(new Resultado(
                    String.valueOf(metadata.getOrDefault("archivo", "")),
                    entero(metadata.get("page_number")),
                    metadata.get("articulo") == null ? null : String.valueOf(metadata.get("articulo")),
                    recortar(documento.getText(), MAX_TEXTO)));
        }
        return resultados;
    }

    @Tool(name = "obtener_articulo",
            description = "Devuelve el texto completo de un articulo por su numero dentro de una ley o reglamento. "
                    + "Usala cuando el usuario pregunte por un articulo concreto (por ejemplo 'articulo 48 de la ley organica').")
    public Articulo obtenerArticulo(
            @ToolParam(description = "Ruta o parte del nombre del archivo, por ejemplo Ley_organica o Reglamento_General")
            String archivo,
            @ToolParam(description = "Numero del articulo, solo digitos, por ejemplo 48") String numero) {
        log.info("Herramienta obtener_articulo: archivo='{}' numero='{}'", archivo, numero);
        String limpio = numero == null ? "" : numero.replaceAll("\\D", "");
        if (limpio.isEmpty()) {
            return new Articulo(archivo, numero, null, null, "Indica el numero del articulo.");
        }
        List<String> candidatos = candidatos(archivo);
        if (candidatos.isEmpty()) {
            return new Articulo(archivo, limpio, null, null,
                    "No hay ningun archivo que coincida. Usa listar_normativas para ver los nombres.");
        }
        if (candidatos.size() > 1 && candidatos.stream().noneMatch(c -> c.equalsIgnoreCase(archivo))) {
            return new Articulo(archivo, limpio, null, null,
                    "El nombre coincide con varios archivos: " + String.join(", ", candidatos) + ". Indica uno.");
        }
        String elegido = candidatos.size() == 1 ? candidatos.get(0)
                : candidatos.stream().filter(c -> c.equalsIgnoreCase(archivo)).findFirst().orElseThrow();
        List<Map<String, Object>> filas = jdbcTemplate.queryForList("""
                        SELECT content, NULLIF(metadata->>'page_number', '')::int AS pagina
                        FROM vector_store
                        WHERE metadata->>'archivo' = ? AND metadata->>'articulo' = ?
                        ORDER BY NULLIF(metadata->>'page_number', '')::int NULLS LAST, id
                        """,
                elegido,
                limpio);
        if (filas.isEmpty()) {
            return new Articulo(elegido, limpio, null, null,
                    "No se encontro el articulo " + limpio + " en " + elegido + ". Prueba con buscar_en_normativa.");
        }
        StringBuilder texto = new StringBuilder();
        for (Map<String, Object> fila : filas) {
            if (!texto.isEmpty()) {
                texto.append("\n");
            }
            texto.append(fila.get("content"));
        }
        String aviso = filas.size() > 1 && esReforma(texto) ? "Puede haber varias versiones del articulo (reformas)." : null;
        return new Articulo(elegido, limpio, entero(filas.get(0).get("pagina")), recortar(texto.toString(), MAX_ARTICULO), aviso);
    }

    private String resolverArchivo(String archivo) {
        List<String> candidatos = candidatos(archivo);
        if (candidatos.size() == 1) {
            return candidatos.get(0);
        }
        return candidatos.stream().filter(c -> c.equalsIgnoreCase(archivo)).findFirst().orElse(null);
    }

    /** Archivos indexados cuyo nombre contiene el texto dado (sin distinguir mayusculas ni extension). */
    List<String> candidatos(String archivo) {
        if (!StringUtils.hasText(archivo)) {
            return List.of();
        }
        String patron = archivo.trim().replace('\\', '/').replaceAll("(?i)\\.pdf$", "").replace(' ', '_');
        return jdbcTemplate.queryForList("""
                        SELECT DISTINCT metadata->>'archivo'
                        FROM vector_store
                        WHERE metadata->>'archivo' ILIKE '%' || ? || '%'
                        ORDER BY 1
                        """,
                String.class,
                patron);
    }

    private static boolean esReforma(CharSequence texto) {
        return texto.toString().toLowerCase().contains("se reforma");
    }

    private static Integer entero(Object valor) {
        if (valor instanceof Number numero) {
            return numero.intValue();
        }
        if (valor == null) {
            return null;
        }
        try {
            return Integer.parseInt(valor.toString());
        }
        catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String recortar(String texto, int maximo) {
        if (texto == null) {
            return "";
        }
        return texto.length() <= maximo ? texto : texto.substring(0, maximo) + "…";
    }
}
