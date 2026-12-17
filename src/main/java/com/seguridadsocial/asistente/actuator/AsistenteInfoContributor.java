package com.seguridadsocial.asistente.actuator;

import com.seguridadsocial.asistente.config.FuentesProperties;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.stereotype.Component;

@Component
public class AsistenteInfoContributor implements InfoContributor {

    private final String modeloChat;
    private final String modeloEmbedding;
    private final String ollamaBaseUrl;
    private final FuentesProperties fuentesProperties;

    public AsistenteInfoContributor(
            @Value("${spring.ai.ollama.chat.model:desconocido}") String modeloChat,
            @Value("${spring.ai.ollama.embedding.model:desconocido}") String modeloEmbedding,
            @Value("${spring.ai.ollama.base-url:http://localhost:11434}") String ollamaBaseUrl,
            FuentesProperties fuentesProperties) {
        this.modeloChat = modeloChat;
        this.modeloEmbedding = modeloEmbedding;
        this.ollamaBaseUrl = ollamaBaseUrl;
        this.fuentesProperties = fuentesProperties;
    }

    @Override
    public void contribute(Info.Builder builder) {
        Map<String, Object> asistente = new LinkedHashMap<>();
        asistente.put("modelo", modeloChat);
        asistente.put("embedding", modeloEmbedding);
        asistente.put("ollama", ollamaBaseUrl);
        asistente.put("fuentes", fuentesProperties.directorio());
        builder.withDetail("asistente", asistente);
    }
}
