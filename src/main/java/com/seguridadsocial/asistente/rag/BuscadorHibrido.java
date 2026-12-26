package com.seguridadsocial.asistente.rag;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seguridadsocial.asistente.config.RagProperties;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.retrieval.search.DocumentRetriever;
import org.springframework.ai.rag.retrieval.search.VectorStoreDocumentRetriever;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Busca en la normativa por significado (embeddings) y por palabras (BM25 sobre el texto en
 * espanol de Postgres) y combina los dos resultados con Reciprocal Rank Fusion. Los embeddings
 * solos fallan con terminos legales exactos; las palabras solas fallan con sinonimos.
 *
 * <p>Los fragmentos con el mismo texto (por ejemplo una ley guardada con dos nombres) cuentan una
 * sola vez, para que no ocupen el sitio de otros articulos.
 */
@Component
public class BuscadorHibrido implements DocumentRetriever {

    private static final int CANDIDATOS = 30;
    /** Constante habitual de RRF: suaviza la ventaja de los primeros puestos. */
    private static final int K_RRF = 60;

    private static final Pattern ARTICULO =
            Pattern.compile("(?iu)\\bart(?:[ií]culo|o|\\.)?\\.?\\s*(\\d{1,4})\\b");

    private static final String BM25 = """
            WITH docs AS (
                SELECT id, content, metadata, to_tsvector('spanish', content) AS vector
                FROM vector_store
                WHERE (?::text IS NULL OR metadata->>'archivo' = ?)
            ), totales AS (
                SELECT COUNT(*) AS n, AVG(length(vector)) AS media FROM docs
            ), aciertos AS (
                SELECT d.id, length(d.vector) AS largo, t.lexeme, array_length(t.positions, 1) AS veces
                FROM docs d, unnest(d.vector) t
                WHERE t.lexeme IN (SELECT lexeme FROM unnest(to_tsvector('spanish', ?)))
            ), frecuencias AS (
                SELECT lexeme, COUNT(*) AS df FROM aciertos GROUP BY lexeme
            ), puntos AS (
                SELECT a.id,
                       SUM(ln(1 + (t.n - f.df + 0.5) / (f.df + 0.5)) * a.veces * 2.2
                           / (a.veces + 1.2 * (0.25 + 0.75 * a.largo / t.media))) AS puntos
                FROM aciertos a JOIN frecuencias f USING (lexeme) CROSS JOIN totales t
                GROUP BY a.id
            )
            SELECT d.id::text AS id, d.content, d.metadata::text AS metadata
            FROM puntos p JOIN docs d USING (id)
            ORDER BY p.puntos DESC, d.metadata->>'archivo'
            LIMIT ?
            """;

    private final VectorStore vectorStore;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final RagProperties rag;

    public BuscadorHibrido(
            VectorStore vectorStore, JdbcTemplate jdbcTemplate, ObjectMapper objectMapper, RagProperties rag) {
        this.vectorStore = vectorStore;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.rag = rag;
    }

    @Override
    public List<Document> retrieve(Query query) {
        return conOrden(buscar(query.text(), archivoDelFiltro(query), rag.topK(), rag.umbral()));
    }

    /** Indica si algun fragmento trata la pregunta. Con false, es ajena a la normativa. */
    public boolean hayNormativaSobre(String texto, String archivo) {
        return !buscar(texto, archivo, 1, rag.umbral()).isEmpty();
    }

    /**
     * Spring AI reordena los documentos por puntuacion. Se les asigna una decreciente para que
     * lleguen al modelo en el orden de la fusion.
     */
    static List<Document> conOrden(List<Document> documentos) {
        List<Document> ordenados = new ArrayList<>();
        for (Document documento : documentos) {
            ordenados.add(documento.mutate().score(1.0 - ordenados.size() / 100.0).build());
        }
        return ordenados;
    }

    /**
     * @param archivo ruta exacta del archivo, o null para buscar en toda la normativa
     * @param umbral similitud minima del mejor fragmento por significado. Si ninguno llega, la
     *     pregunta no trata de la normativa y no se devuelve nada
     */
    public List<Document> buscar(String texto, String archivo, int topK, double umbral) {
        SearchRequest.Builder peticion = SearchRequest.builder()
                .query(texto)
                .topK(CANDIDATOS)
                .similarityThreshold(umbral);
        if (archivo != null) {
            peticion.filterExpression(new FilterExpressionBuilder().eq("archivo", archivo).build());
        }
        List<Document> pedidos = articulosPedidos(texto, archivo);
        List<Document> porSignificado = vectorStore.similaritySearch(peticion.build());
        if (porSignificado == null || porSignificado.isEmpty()) {
            return fusionar(pedidos, List.of(), topK);
        }
        List<Document> encontrados = fusionar(porSignificado, porPalabras(texto, archivo), topK);
        return pedidos.isEmpty() ? encontrados : anteponer(pedidos, encontrados, topK);
    }

    /**
     * Si la pregunta nombra un articulo ("articulo 57 de la Ley Organica"), lo trae por su numero:
     * ni el significado ni las palabras distinguen bien un numero de otro. Se queda con la ley cuyo
     * nombre de archivo mas se parece a la pregunta.
     */
    private List<Document> articulosPedidos(String texto, String archivo) {
        Matcher articulo = ARTICULO.matcher(texto);
        if (!articulo.find()) {
            return List.of();
        }
        List<Document> candidatos = jdbcTemplate.query("""
                        SELECT id::text AS id, content, metadata::text AS metadata
                        FROM vector_store
                        WHERE metadata->>'articulo' = ? AND (?::text IS NULL OR metadata->>'archivo' = ?)
                        ORDER BY metadata->>'archivo', NULLIF(metadata->>'page_number', '')::int NULLS LAST, id
                        """,
                (fila, numero) -> new Document(
                        fila.getString("id"), fila.getString("content"), metadata(fila.getString("metadata"))),
                articulo.group(1), archivo, archivo);
        return archivo != null ? candidatos : deLaLeyNombrada(texto, candidatos);
    }

    static List<Document> deLaLeyNombrada(String texto, List<Document> candidatos) {
        List<String> palabras = palabras(texto);
        long mejor = candidatos.stream().mapToLong(d -> coincidencias(d, palabras)).max().orElse(0);
        if (mejor == 0) {
            return List.of();
        }
        return candidatos.stream().filter(d -> coincidencias(d, palabras) == mejor).toList();
    }

    private static long coincidencias(Document documento, List<String> palabras) {
        String nombre = archivo(documento);
        nombre = nombre.substring(nombre.lastIndexOf('/') + 1).replaceFirst("\\.[^.]+$", "");
        return palabras(nombre).stream().distinct().filter(palabras::contains).count();
    }

    private static List<String> palabras(String texto) {
        String plano = Normalizer.normalize(texto, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
        return Arrays.stream(plano.split("[^a-z0-9]+")).filter(p -> p.length() > 2).toList();
    }

    private static List<Document> anteponer(List<Document> primeros, List<Document> resto, int topK) {
        Map<String, Document> unidos = new LinkedHashMap<>();
        primeros.forEach(d -> unidos.putIfAbsent(clave(d), d));
        resto.forEach(d -> unidos.putIfAbsent(clave(d), d));
        return unidos.values().stream().limit(topK).toList();
    }

    private List<Document> porPalabras(String texto, String archivo) {
        return jdbcTemplate.query(BM25,
                (fila, numero) -> new Document(
                        fila.getString("id"), fila.getString("content"), metadata(fila.getString("metadata"))),
                archivo, archivo, texto, CANDIDATOS);
    }

    static List<Document> fusionar(List<Document> porSignificado, List<Document> porPalabras, int topK) {
        Map<String, Document> elegidos = new LinkedHashMap<>();
        Map<String, Double> puntos = new LinkedHashMap<>();
        for (List<Document> lista : List.of(porSignificado, porPalabras)) {
            List<String> vistos = new ArrayList<>();
            for (Document documento : lista) {
                String clave = clave(documento);
                // Entre copias iguales se cita siempre la misma: la primera por nombre de archivo.
                elegidos.merge(clave, documento, (a, b) -> archivo(b).compareTo(archivo(a)) < 0 ? b : a);
                if (!vistos.contains(clave)) {
                    vistos.add(clave);
                    puntos.merge(clave, 1.0 / (K_RRF + vistos.size()), Double::sum);
                }
            }
        }
        return puntos.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue(Comparator.reverseOrder()))
                .limit(topK)
                .map(entrada -> elegidos.get(entrada.getKey()))
                .toList();
    }

    private static String clave(Document documento) {
        return documento.getText() == null ? documento.getId() : documento.getText().replaceAll("[^\\p{L}\\p{N}]+", "");
    }

    private static String archivo(Document documento) {
        return String.valueOf(documento.getMetadata().getOrDefault("archivo", ""));
    }

    /** El filtro por ley llega como expresion "archivo == valor" en el contexto de la consulta. */
    static String archivoDelFiltro(Query query) {
        Object filtro = query.context().get(VectorStoreDocumentRetriever.FILTER_EXPRESSION);
        if (filtro instanceof Filter.Expression expresion
                && expresion.type() == Filter.ExpressionType.EQ
                && expresion.left() instanceof Filter.Key clave && "archivo".equals(clave.key())
                && expresion.right() instanceof Filter.Value valor
                && StringUtils.hasText(String.valueOf(valor.value()))) {
            return String.valueOf(valor.value());
        }
        return null;
    }

    private Map<String, Object> metadata(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
        }
        catch (JsonProcessingException ex) {
            throw new IllegalStateException("Metadata ilegible en vector_store", ex);
        }
    }
}
