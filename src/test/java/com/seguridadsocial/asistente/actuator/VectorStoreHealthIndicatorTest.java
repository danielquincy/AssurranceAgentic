package com.seguridadsocial.asistente.actuator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.seguridadsocial.asistente.normativa.NormativaCatalogoService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Status;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class VectorStoreHealthIndicatorTest {

    @Test
    void indiceVacioEsDownYConFilasEsUp() {
        NormativaCatalogoService catalogo = mock(NormativaCatalogoService.class);
        VectorStoreHealthIndicator indicador = new VectorStoreHealthIndicator(catalogo);

        when(catalogo.contadores()).thenReturn(Mono.just(new NormativaCatalogoService.ContadoresIndice(0, 0)));
        StepVerifier.create(indicador.health())
                .assertNext(health -> assertThat(health.getStatus()).isEqualTo(Status.DOWN))
                .verifyComplete();

        when(catalogo.contadores()).thenReturn(Mono.just(new NormativaCatalogoService.ContadoresIndice(2, 10)));
        StepVerifier.create(indicador.health())
                .assertNext(health -> {
                    assertThat(health.getStatus()).isEqualTo(Status.UP);
                    assertThat(health.getDetails()).containsEntry("documentos", 2L);
                    assertThat(health.getDetails()).containsEntry("fragmentos", 10L);
                })
                .verifyComplete();
    }
}
