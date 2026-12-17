package com.seguridadsocial.asistente.actuator;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.ReactiveHealthIndicator;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component("ollama")
public class OllamaHealthIndicator implements ReactiveHealthIndicator {

    private final WebClient webClient;
    private final String chatModel;
    private final String embeddingModel;

    public OllamaHealthIndicator(
            WebClient.Builder webClientBuilder,
            @Value("${spring.ai.ollama.base-url:http://localhost:11434}") String baseUrl,
            @Value("${spring.ai.ollama.chat.model:llama3.2}") String chatModel,
            @Value("${spring.ai.ollama.embedding.model:nomic-embed-text}") String embeddingModel) {
        this.webClient = webClientBuilder.baseUrl(baseUrl).build();
        this.chatModel = chatModel;
        this.embeddingModel = embeddingModel;
    }

    @Override
    public Mono<Health> health() {
        return webClient.get()
                .uri("/api/tags")
                .retrieve()
                .bodyToMono(String.class)
                .timeout(Duration.ofSeconds(3))
                .map(cuerpo -> Health.up()
                        .withDetail("chatModel", chatModel)
                        .withDetail("embeddingModel", embeddingModel)
                        .withDetail("tags", cuerpo.length() > 400 ? cuerpo.substring(0, 400) + "…" : cuerpo)
                        .build())
                .onErrorResume(error -> Mono.just(Health.down(error)
                        .withDetail("motivo", "Ollama no responde en /api/tags")
                        .build()));
    }
}
