package com.seguridadsocial.asistente.normativa;

import com.seguridadsocial.asistente.config.RagProperties;
import java.util.List;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Service
public class NormativaBusquedaService {

    private final VectorStore vectorStore;
    private final NormativaMetricas metricas;
    private final RagProperties rag;

    public NormativaBusquedaService(VectorStore vectorStore, NormativaMetricas metricas, RagProperties rag) {
        this.vectorStore = vectorStore;
        this.metricas = metricas;
        this.rag = rag;
    }

    public Flux<FragmentoNormativa> buscar(String consulta, String archivo) {
        metricas.registrarBusqueda();
        return Mono.fromCallable(() -> {
                    SearchRequest.Builder builder = SearchRequest.builder()
                            .query(consulta)
                            .topK(rag.busquedaTopK())
                            .similarityThreshold(rag.busquedaUmbral());
                    if (archivo != null && !archivo.isBlank()) {
                        builder.filterExpression(new FilterExpressionBuilder().eq("archivo", archivo).build());
                    }
                    List<Document> documentos = vectorStore.similaritySearch(builder.build());
                    return documentos == null ? List.<Document>of() : documentos;
                })
                .subscribeOn(Schedulers.boundedElastic())
                .flatMapMany(Flux::fromIterable)
                .map(this::aFragmento);
    }

    private static String articulo(Document documento) {
        Object valor = documento.getMetadata().get("articulo");
        return valor == null ? null : String.valueOf(valor);
    }

    private FragmentoNormativa aFragmento(Document documento) {
        Object pagina = documento.getMetadata().get("page_number");
        Integer paginaEntera = null;
        if (pagina instanceof Number numero) {
            paginaEntera = numero.intValue();
        }
        else if (pagina != null) {
            try {
                paginaEntera = Integer.parseInt(pagina.toString());
            }
            catch (NumberFormatException ignored) {
                paginaEntera = null;
            }
        }
        boolean transcripcion = Boolean.TRUE.equals(documento.getMetadata().get("transcripcion"))
                || "true".equalsIgnoreCase(String.valueOf(documento.getMetadata().get("transcripcion")));
        String id = documento.getId();
        if (id == null || id.isBlank()) {
            id = String.valueOf(documento.getMetadata().getOrDefault("archivo", "doc"))
                    + "-"
                    + (paginaEntera == null ? "x" : paginaEntera)
                    + "-"
                    + Integer.toHexString(documento.getText() == null ? 0 : documento.getText().hashCode());
        }
        return new FragmentoNormativa(
                id,
                String.valueOf(documento.getMetadata().getOrDefault("archivo", "desconocida")),
                paginaEntera,
                articulo(documento),
                documento.getText(),
                transcripcion);
    }
}
