package com.seguridadsocial.asistente.rag;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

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
}
