package com.seguridadsocial.asistente.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IngestaFuentesRunnerTest {

    @Test
    void paginaEscaneadaSinTextoNoEsUtil() {
        assertThat(IngestaFuentesRunner.tieneTextoUtil(null)).isFalse();
        assertThat(IngestaFuentesRunner.tieneTextoUtil("   \n\f  ")).isFalse();
        assertThat(IngestaFuentesRunner.tieneTextoUtil("12 \n - 3 -")).isFalse();
    }

    @Test
    void paginaConParrafosEsUtil() {
        String texto = "Articulo 1. La presente ley regula el regimen de seguridad social y las prestaciones "
                + "de invalidez, vejez y muerte de los asegurados.";
        assertThat(IngestaFuentesRunner.tieneTextoUtil(texto)).isTrue();
    }

    @Test
    void unaNegativaDelModeloNoEsTranscripcion() {
        assertThat(IngestaFuentesRunner.esNegativa(
                "Lo siento, pero no puedo ayudarte con la transcripción de textos en imágenes.")).isTrue();
        assertThat(IngestaFuentesRunner.esNegativa("I'm sorry, but I can't assist with that.")).isTrue();
        assertThat(IngestaFuentesRunner.esNegativa(
                "DECRETO No. 12-2015\nArtículo 1. Se reforma el artículo 56 del Decreto No. 975")).isFalse();
    }

    @Test
    void lasPaginasEnormesSeReducenAntesDeEnviarse() {
        PDRectangle enorme = new PDRectangle(2524, 3507);
        assertThat(enorme.getHeight() * IngestaFuentesRunner.escala(enorme))
                .isLessThanOrEqualTo(IngestaFuentesRunner.MAX_LADO_IMAGEN + 1f);
        assertThat(IngestaFuentesRunner.escala(PDRectangle.LETTER)).isEqualTo(150 / 72f);

        BufferedImage grande = new BufferedImage(5259, 7307, BufferedImage.TYPE_BYTE_GRAY);
        BufferedImage reducida = IngestaFuentesRunner.reducir(grande);
        assertThat(reducida.getHeight()).isEqualTo(IngestaFuentesRunner.MAX_LADO_IMAGEN);
        assertThat(reducida.getWidth()).isEqualTo(1295);
    }

    @Test
    void hashCambiaSiCambiaElContenido(@TempDir Path dir) throws Exception {
        Path archivo = dir.resolve("ley.pdf");
        Files.writeString(archivo, "version 1");
        String primero = IngestaFuentesRunner.sha256(archivo);
        assertThat(primero).hasSize(64).isEqualTo(IngestaFuentesRunner.sha256(archivo));
        Files.writeString(archivo, "version 2");
        assertThat(IngestaFuentesRunner.sha256(archivo)).isNotEqualTo(primero);
    }
}
