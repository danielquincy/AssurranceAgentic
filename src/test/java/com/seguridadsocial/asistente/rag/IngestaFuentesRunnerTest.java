package com.seguridadsocial.asistente.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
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
    void hashCambiaSiCambiaElContenido(@TempDir Path dir) throws Exception {
        Path archivo = dir.resolve("ley.pdf");
        Files.writeString(archivo, "version 1");
        String primero = IngestaFuentesRunner.sha256(archivo);
        assertThat(primero).hasSize(64).isEqualTo(IngestaFuentesRunner.sha256(archivo));
        Files.writeString(archivo, "version 2");
        assertThat(IngestaFuentesRunner.sha256(archivo)).isNotEqualTo(primero);
    }
}
