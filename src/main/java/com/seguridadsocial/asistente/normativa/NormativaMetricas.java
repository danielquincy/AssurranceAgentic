package com.seguridadsocial.asistente.normativa;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

@Component
public class NormativaMetricas {

    private final AtomicLong documentos = new AtomicLong();
    private final AtomicLong fragmentos = new AtomicLong();
    private final Counter aperturasOriginal;
    private final Counter aperturasFragmentos;
    private final Counter aperturasBusqueda;

    public NormativaMetricas(MeterRegistry meterRegistry) {
        Gauge.builder("asistente.normativa.documentos", documentos, AtomicLong::get)
                .description("Documentos distintos indexados en el RAG")
                .register(meterRegistry);
        Gauge.builder("asistente.normativa.fragmentos", fragmentos, AtomicLong::get)
                .description("Fragmentos indexados en el RAG")
                .register(meterRegistry);
        this.aperturasOriginal = Counter.builder("asistente.normativa.aperturas")
                .tag("tipo", "original")
                .description("Aperturas del visor de normativa")
                .register(meterRegistry);
        this.aperturasFragmentos = Counter.builder("asistente.normativa.aperturas")
                .tag("tipo", "fragmentos")
                .register(meterRegistry);
        this.aperturasBusqueda = Counter.builder("asistente.normativa.aperturas")
                .tag("tipo", "busqueda")
                .register(meterRegistry);
    }

    public void actualizar(long documentos, long fragmentos) {
        this.documentos.set(documentos);
        this.fragmentos.set(fragmentos);
    }

    public long documentos() {
        return documentos.get();
    }

    public long fragmentos() {
        return fragmentos.get();
    }

    public void registrarAperturaOriginal() {
        aperturasOriginal.increment();
    }

    public void registrarAperturaFragmentos() {
        aperturasFragmentos.increment();
    }

    public void registrarBusqueda() {
        aperturasBusqueda.increment();
    }
}
