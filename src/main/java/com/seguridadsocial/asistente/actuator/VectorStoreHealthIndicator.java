package com.seguridadsocial.asistente.actuator;

import com.seguridadsocial.asistente.normativa.NormativaCatalogoService;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.ReactiveHealthIndicator;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component("vectorIndex")
public class VectorStoreHealthIndicator implements ReactiveHealthIndicator {

    private final NormativaCatalogoService catalogoService;

    public VectorStoreHealthIndicator(NormativaCatalogoService catalogoService) {
        this.catalogoService = catalogoService;
    }

    @Override
    public Mono<Health> health() {
        return catalogoService.contadores()
                .map(contadores -> {
                    if (contadores.fragmentos() <= 0) {
                        return Health.down()
                                .withDetail("documentos", contadores.documentos())
                                .withDetail("fragmentos", contadores.fragmentos())
                                .withDetail("motivo", "El indice vectorial esta vacio")
                                .build();
                    }
                    return Health.up()
                            .withDetail("documentos", contadores.documentos())
                            .withDetail("fragmentos", contadores.fragmentos())
                            .build();
                })
                .onErrorResume(error -> Mono.just(Health.down(error).build()));
    }
}
