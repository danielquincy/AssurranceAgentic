package com.seguridadsocial.asistente.normativa;

import java.time.Duration;
import java.util.List;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class NormativaCatalogoService {

    private final DatabaseClient databaseClient;
    private final NormativaMetricas metricas;

    public NormativaCatalogoService(DatabaseClient databaseClient, NormativaMetricas metricas) {
        this.databaseClient = databaseClient;
        this.metricas = metricas;
    }

    public Flux<DocumentoNormativa> catalogo() {
        return databaseClient.sql("""
                        SELECT metadata->>'archivo' AS archivo,
                               COUNT(*) AS fragmentos,
                               MAX(NULLIF(metadata->>'page_number', '')::int) AS pagina_maxima,
                               BOOL_OR(COALESCE((metadata->>'transcripcion')::boolean, false)) AS transcripcion
                        FROM vector_store
                        WHERE metadata->>'archivo' IS NOT NULL
                        GROUP BY metadata->>'archivo'
                        ORDER BY metadata->>'archivo'
                        """)
                .map((row, metadata) -> new DocumentoNormativa(
                        row.get("archivo", String.class),
                        row.get("fragmentos", Long.class) == null ? 0L : row.get("fragmentos", Long.class),
                        row.get("pagina_maxima", Integer.class),
                        Boolean.TRUE.equals(row.get("transcripcion", Boolean.class))))
                .all()
                .collectList()
                .doOnNext(this::actualizarMetricas)
                .flatMapMany(Flux::fromIterable);
    }

    public Mono<Boolean> existe(String archivo) {
        return databaseClient.sql("""
                        SELECT COUNT(*) AS total
                        FROM vector_store
                        WHERE metadata->>'archivo' = :archivo
                        """)
                .bind("archivo", archivo)
                .map((row, metadata) -> row.get("total", Long.class))
                .one()
                .map(total -> total != null && total > 0)
                .defaultIfEmpty(false)
                .timeout(Duration.ofSeconds(5));
    }

    public Flux<FragmentoNormativa> fragmentos(String archivo) {
        metricas.registrarAperturaFragmentos();
        return databaseClient.sql("""
                        SELECT id::text AS id,
                               metadata->>'archivo' AS archivo,
                               NULLIF(metadata->>'page_number', '')::int AS pagina,
                               metadata->>'articulo' AS articulo,
                               content AS texto,
                               COALESCE((metadata->>'transcripcion')::boolean, false) AS transcripcion
                        FROM vector_store
                        WHERE metadata->>'archivo' = :archivo
                        ORDER BY (metadata->>'page_number')::int NULLS LAST, id
                        """)
                .bind("archivo", archivo)
                .map((row, metadata) -> new FragmentoNormativa(
                        row.get("id", String.class),
                        row.get("archivo", String.class),
                        row.get("pagina", Integer.class),
                        row.get("articulo", String.class),
                        row.get("texto", String.class),
                        Boolean.TRUE.equals(row.get("transcripcion", Boolean.class))))
                .all();
    }

    public Mono<ContadoresIndice> contadores() {
        return databaseClient.sql("""
                        SELECT COUNT(*) AS fragmentos,
                               COUNT(DISTINCT metadata->>'archivo') AS documentos
                        FROM vector_store
                        """)
                .map((row, metadata) -> new ContadoresIndice(
                        row.get("documentos", Long.class) == null ? 0L : row.get("documentos", Long.class),
                        row.get("fragmentos", Long.class) == null ? 0L : row.get("fragmentos", Long.class)))
                .one()
                .defaultIfEmpty(new ContadoresIndice(0, 0))
                .doOnNext(c -> metricas.actualizar(c.documentos(), c.fragmentos()));
    }

    private void actualizarMetricas(List<DocumentoNormativa> documentos) {
        long fragmentos = documentos.stream().mapToLong(DocumentoNormativa::fragmentos).sum();
        metricas.actualizar(documentos.size(), fragmentos);
    }

    public record ContadoresIndice(long documentos, long fragmentos) {
    }
}
