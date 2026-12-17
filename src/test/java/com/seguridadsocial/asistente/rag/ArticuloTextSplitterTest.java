package com.seguridadsocial.asistente.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;

class ArticuloTextSplitterTest {

    private final ArticuloTextSplitter splitter = new ArticuloTextSplitter(new TokenTextSplitter());

    @Test
    void separaPorArticulosConPaginaYNumero() {
        List<Document> paginas = List.of(
                pagina(1, """
                        LEY GENERAL DE SEGUROS
                        Considerando que es necesario regular la actividad aseguradora del pais.
                        Artículo 1.- Objeto. La presente ley regula la actividad de seguros.
                        Art. 2 Ambito. Se aplica a todas las instituciones de seguros autorizadas.
                        """),
                pagina(2, """
                        continua el ambito de aplicacion para reaseguradoras y corredores.
                        Arto. 3º.- Definiciones. Para efectos de esta ley se entiende por asegurado
                        la persona cubierta, conforme al Arto. 2 de esta ley.
                        """));

        List<Document> fragmentos = splitter.trocear(paginas);

        assertThat(fragmentos).hasSize(4);
        assertThat(fragmentos.get(0).getMetadata()).doesNotContainKey("articulo");
        assertThat(fragmentos.get(1).getMetadata()).containsEntry("articulo", "1").containsEntry("page_number", 1);
        Document segundo = fragmentos.get(2);
        assertThat(segundo.getMetadata())
                .containsEntry("articulo", "2")
                .containsEntry("page_number", 1)
                .containsEntry("end_page_number", 2);
        assertThat(segundo.getText()).contains("reaseguradoras");
        assertThat(fragmentos.get(3).getMetadata()).containsEntry("articulo", "3");
        assertThat(fragmentos.get(3).getText()).contains("conforme al Arto. 2");
    }

    @Test
    void devuelveNullSiNoHayArticulos() {
        List<Document> paginas = List.of(pagina(1, "Decreto sobre pension reducida sin articulado numerado claro."));
        assertThat(splitter.trocear(paginas)).isNull();
    }

    private static Document pagina(int numero, String texto) {
        return new Document(texto, Map.of("archivo", "ley.pdf", "page_number", numero, "transcripcion", false));
    }
}
