package com.seguridadsocial.asistente.evaluacion;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seguridadsocial.asistente.evaluacion.EvaluacionRagRunner.Pregunta;
import com.seguridadsocial.asistente.evaluacion.EvaluacionRagRunner.Recuperado;
import java.io.InputStream;
import java.util.List;
import org.junit.jupiter.api.Test;

class EvaluacionRagRunnerTest {

    @Test
    void elConjuntoDePreguntasEsValido() throws Exception {
        try (InputStream entrada = getClass().getResourceAsStream("/evaluacion/preguntas.json")) {
            List<Pregunta> preguntas = new ObjectMapper().readValue(entrada, new TypeReference<List<Pregunta>>() {
            });
            assertThat(preguntas).hasSizeGreaterThanOrEqualTo(20);
            assertThat(preguntas).allSatisfy(p -> {
                assertThat(p.pregunta()).isNotBlank();
                assertThat(p.archivos()).isNotEmpty();
            });
        }
    }

    @Test
    void calculaLaPosicionDelPrimerAciertoRespetandoTopKYUmbral() {
        Pregunta pregunta = new Pregunta("edad de retiro", List.of("Decretos/Ley_organica.pdf"), List.of("48"));
        List<Recuperado> recuperados = List.of(
                new Recuperado("Decretos/Reglamento_General.pdf", "55", 0.71),
                new Recuperado("Decretos/Ley_organica.pdf", "47", 0.66),
                new Recuperado("Decretos/Ley_organica.pdf", "48", 0.52));

        assertThat(EvaluacionRagRunner.posicionAcierto(pregunta, recuperados, 10, 0.0)).isEqualTo(3);
        assertThat(EvaluacionRagRunner.posicionAcierto(pregunta, recuperados, 2, 0.0)).isZero();
        assertThat(EvaluacionRagRunner.posicionAcierto(pregunta, recuperados, 10, 0.6)).isZero();
    }
}
