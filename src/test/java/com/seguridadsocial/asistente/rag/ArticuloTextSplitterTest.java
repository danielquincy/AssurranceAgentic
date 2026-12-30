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
    void cadaArticuloLlevaElTituloYElCapituloAlQuePertenece() {
        List<Document> fragmentos = splitter.trocear(List.of(pagina(1, """
                TITULO III
                CONTINGENCIAS Y PRESTACIONES
                CAPITULO I:
                Invalidez
                Arto. 45.- Las prestaciones de invalidez se pagan segun lo que dispone el
                Título II de esta ley y su reglamento.
                CAPITULO II:
                Vejez
                Arto. 46.- Las prestaciones de vejez cubren las necesidades basicas del asegurado.
                Arto. 48.- La edad mínima de retiro no podrá exceder de 60 años.
                TÍTULO lV
                SANCIONES
                Arto. 49.- Las infracciones se sancionan con multa segun su gravedad.
                """)));

        Document invalidez = articulo(fragmentos, "45");
        assertThat(invalidez.getText())
                .startsWith("Título III: CONTINGENCIAS Y PRESTACIONES. Capítulo I: Invalidez\nArto. 45")
                .contains("Título II de esta ley")
                .doesNotContain("Vejez");
        assertThat(articulo(fragmentos, "48").getText())
                .startsWith("Título III: CONTINGENCIAS Y PRESTACIONES. Capítulo II: Vejez\nArto. 48")
                .endsWith("60 años.");
        assertThat(articulo(fragmentos, "49").getText()).startsWith("Título IV: SANCIONES\nArto. 49");
    }

    private static Document articulo(List<Document> fragmentos, String numero) {
        return fragmentos.stream().filter(f -> numero.equals(f.getMetadata().get("articulo"))).findFirst().orElseThrow();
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
