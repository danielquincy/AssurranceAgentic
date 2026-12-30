package com.seguridadsocial.asistente.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.retrieval.search.VectorStoreDocumentRetriever;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;

class BuscadorHibridoTest {

    @Test
    void premiaLoQueApareceEnLasDosBusquedas() {
        Document soloSignificado = documento("a.pdf", "texto uno");
        Document enAmbas = documento("a.pdf", "texto dos");
        Document soloPalabras = documento("a.pdf", "texto tres");

        List<Document> resultado = BuscadorHibrido.fusionar(
                List.of(soloSignificado, enAmbas), List.of(soloPalabras, enAmbas), 2);

        assertThat(resultado).hasSize(2);
        assertThat(resultado.get(0).getText()).isEqualTo("texto dos");
    }

    @Test
    void lasCopiasCuentanUnaVezYSeCitaSiempreElMismoArchivo() {
        List<Document> resultado = BuscadorHibrido.fusionar(
                List.of(documento("ley_personas_jubiladas.pdf", "Arto. 48.- Edad"),
                        documento("Ley_organica.pdf", "Arto. 48.-  Edad"),
                        documento("Reglamento.pdf", "Arto. 55")),
                List.of(), 5);

        assertThat(resultado).extracting(d -> d.getMetadata().get("archivo"))
                .containsExactly("Ley_organica.pdf", "Reglamento.pdf");
    }

    @Test
    void elArticuloPedidoSaleDeLaLeyNombrada() {
        List<Document> candidatos = List.of(
                documento("Decretos/Reglamento_General.pdf", "Arto. 57 del reglamento"),
                documento("Decretos/Ley_organica.pdf", "Arto. 57 de la ley"),
                documento("Decretos/ley_general_de_salud.pdf", "Arto. 57 de salud"));

        assertThat(BuscadorHibrido.deLaLeyNombrada("texto del artículo 57 de la Ley Orgánica", candidatos))
                .singleElement()
                .satisfies(d -> assertThat(d.getMetadata().get("archivo")).isEqualTo("Decretos/Ley_organica.pdf"));
        assertThat(BuscadorHibrido.deLaLeyNombrada("¿qué dice el artículo 57?", candidatos)).isEmpty();
    }

    @Test
    void leeElFiltroPorLeyDelContexto() {
        Query conFiltro = Query.builder().text("edad").context(Map.of(
                VectorStoreDocumentRetriever.FILTER_EXPRESSION,
                new FilterExpressionBuilder().eq("archivo", "Decretos/Ley_organica.pdf").build())).build();
        assertThat(BuscadorHibrido.archivoDelFiltro(conFiltro)).isEqualTo("Decretos/Ley_organica.pdf");
        assertThat(BuscadorHibrido.archivoDelFiltro(new Query("edad"))).isNull();
    }

    @Test
    void laPreguntaDeSeguimientoSeBuscaConElTemaAnterior() {
        SeguimientoQueryTransformer transformador = new SeguimientoQueryTransformer();
        Query seguimiento = Query.builder().text("¿y qué requisitos hay?").history(
                new UserMessage("¿Qué es la pensión de vejez?"),
                new AssistantMessage("Es..."),
                new UserMessage("¿y qué requisitos hay?")).build();
        assertThat(transformador.transform(seguimiento).text())
                .isEqualTo("¿Qué es la pensión de vejez? ¿y qué requisitos hay?");

        Query independiente = seguimiento.mutate().text("¿Qué es un accidente de trabajo?").build();
        assertThat(transformador.transform(independiente).text()).isEqualTo("¿Qué es un accidente de trabajo?");
    }

    private static Document documento(String archivo, String texto) {
        return new Document(texto, Map.of("archivo", archivo));
    }
}
