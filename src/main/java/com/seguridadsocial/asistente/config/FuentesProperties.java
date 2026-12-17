package com.seguridadsocial.asistente.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "asistente.fuentes")
public record FuentesProperties(String directorio) {
}
