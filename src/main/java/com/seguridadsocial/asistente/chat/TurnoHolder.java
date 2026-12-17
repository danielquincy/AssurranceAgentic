package com.seguridadsocial.asistente.chat;

import org.springframework.stereotype.Component;

@Component
public class TurnoHolder {

    private final ThreadLocal<TurnoContexto> actual = new ThreadLocal<>();

    public void bind(TurnoContexto contexto) {
        actual.set(contexto);
    }

    public TurnoContexto get() {
        return actual.get();
    }

    public void unbind() {
        actual.remove();
    }
}
