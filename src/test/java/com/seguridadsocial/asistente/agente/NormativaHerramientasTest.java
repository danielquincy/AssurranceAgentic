package com.seguridadsocial.asistente.agente;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.document.Document;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.jdbc.core.JdbcTemplate;

class NormativaHerramientasTest {

    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final VectorStore vectorStore = mock(VectorStore.class);
    private final NormativaHerramientas herramientas = new NormativaHerramientas(jdbcTemplate, vectorStore);

    @Test
    void exponeLasTresHerramientas() {
        ToolCallback[] callbacks = ToolCallbacks.from(herramientas);
        assertThat(Arrays.stream(callbacks).map(c -> c.getToolDefinition().name()))
                .containsExactlyInAnyOrder("listar_normativas", "buscar_en_normativa", "obtener_articulo");
    }

    @Test
    void buscarFiltraPorElArchivoResuelto() {
        when(jdbcTemplate.queryForList(anyString(), eq(String.class), eq("Ley_organica")))
                .thenReturn(List.of("Decretos/Ley_organica.pdf"));
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(new Document(
                "Arto. 48 La edad minima de retiro...",
                Map.of("archivo", "Decretos/Ley_organica.pdf", "page_number", 9, "articulo", "48"))));

        List<NormativaHerramientas.Resultado> resultados = herramientas.buscarEnNormativa("edad de retiro", "Ley_organica.pdf");

        ArgumentCaptor<SearchRequest> peticion = ArgumentCaptor.forClass(SearchRequest.class);
        org.mockito.Mockito.verify(vectorStore).similaritySearch(peticion.capture());
        assertThat(peticion.getValue().getFilterExpression()).isNotNull();
        assertThat(resultados).singleElement().satisfies(r -> {
            assertThat(r.articulo()).isEqualTo("48");
            assertThat(r.pagina()).isEqualTo(9);
        });
    }

    @Test
    void obtenerArticuloAvisaSiElNombreEsAmbiguo() {
        when(jdbcTemplate.queryForList(anyString(), eq(String.class), eq("jubilados")))
                .thenReturn(List.of("Decretos/Beneficios_personas_jubiladas.pdf", "Decretos/ley_personas_jubiladas.pdf"));

        NormativaHerramientas.Articulo articulo = herramientas.obtenerArticulo("jubilados", "art. 4");

        assertThat(articulo.articulo()).isEqualTo("4");
        assertThat(articulo.texto()).isNull();
        assertThat(articulo.aviso()).contains("varios archivos");
    }
}
