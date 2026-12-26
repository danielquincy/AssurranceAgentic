package com.seguridadsocial.asistente.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.seguridadsocial.asistente.rag.BuscadorHibrido;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

class AsistenteChatServiceStreamTest {

    @Test
    void emiteEstadoCitasYTokensEnOrden() {
        Document documento = new Document(
                "Fuente: ley.pdf, pagina 3\ntexto normativo",
                java.util.Map.of("archivo", "ley.pdf", "page_number", 3));
        ChatResponse conDocumentos = ChatResponse.builder()
                .from(respuesta("Hola"))
                .metadata(RetrievalAugmentationAdvisor.DOCUMENT_CONTEXT, List.of(documento))
                .build();

        Flux<ChatResponse> fuente = Flux.just(conDocumentos, respuesta(" mundo"));
        AtomicBoolean citas = new AtomicBoolean();

        AsistenteChatService servicio = servicioMinimo();
        StepVerifier.create(servicio.componerStream(fuente, citas))
                .assertNext(evento -> {
                    assertThat(evento.event()).isEqualTo("estado");
                    assertThat(evento.data()).contains("normativa");
                })
                .assertNext(evento -> {
                    assertThat(evento.event()).isEqualTo("cita");
                    assertThat(evento.data()).contains("ley.pdf").contains("texto normativo");
                    assertThat(evento.data()).doesNotContain("Fuente:");
                })
                .assertNext(evento -> {
                    assertThat(evento.event()).isEqualTo("token");
                    assertThat(evento.data()).isEqualTo("Hola");
                })
                .assertNext(evento -> assertThat(evento.data()).isEqualTo(" mundo"))
                .verifyComplete();
    }

    @Test
    void conservaLosTokensQueSoloTienenEspacios() {
        Flux<ChatResponse> fuente = Flux.just(
                respuesta("## Edad"), respuesta("\n\n"), respuesta("Son"), respuesta(" "), respuesta("60"));
        StepVerifier.create(servicioMinimo().componerStream(fuente, new AtomicBoolean())
                        .filter(evento -> "token".equals(evento.event()))
                        .map(ServerSentEvent::data)
                        .reduce("", String::concat))
                .expectNext("## Edad\n\nSon 60")
                .verifyComplete();
    }

    @Test
    void avisaCuandoLaRespuestaAlcanzaElLimite() {
        ChatResponse ultima = new ChatResponse(List.of(new Generation(
                new AssistantMessage(" fin"),
                org.springframework.ai.chat.metadata.ChatGenerationMetadata.builder().finishReason("length").build())));
        StepVerifier.create(servicioMinimo()
                        .componerStream(Flux.just(respuesta("texto"), ultima), new AtomicBoolean())
                        .filter(evento -> "token".equals(evento.event()))
                        .map(ServerSentEvent::data))
                .expectNext("texto", " fin", AsistenteChatService.AVISO_RECORTADA)
                .verifyComplete();
    }

    @Test
    void unaPreguntaAjenaNoLlegaAlModelo() {
        BuscadorHibrido buscador = org.mockito.Mockito.mock(BuscadorHibrido.class);
        AsistenteChatService servicio = new AsistenteChatService(
                null,
                org.mockito.Mockito.mock(org.springframework.ai.chat.memory.ChatMemory.class),
                null,
                buscador,
                io.micrometer.observation.ObservationRegistry.NOOP,
                new com.fasterxml.jackson.databind.ObjectMapper());
        org.mockito.Mockito.when(buscador.hayNormativaSobre("¿Qué es la pensión de vejez?", null)).thenReturn(true);

        assertThat(servicio.fueraDeTema(solicitud("¿Cómo se prepara un pastel?"), null)).isTrue();
        assertThat(servicio.fueraDeTema(solicitud("¿Qué es la pensión de vejez?"), null)).isFalse();
        assertThat(servicio.fueraDeTema(solicitud("¿Qué leyes tienes disponibles?"), null)).isFalse();

        StepVerifier.create(servicio.responder(solicitud("¿Cómo se prepara un pastel?")).map(ServerSentEvent::data))
                .expectNextCount(1)
                .expectNext(AsistenteChatService.FUERA_DE_TEMA)
                .verifyComplete();
    }

    @Test
    void reconoceCuandoSePideLaListaDeNormativa() {
        assertThat(AsistenteChatService.pideCatalogo("¿Qué leyes tienes disponibles?")).isTrue();
        assertThat(AsistenteChatService.pideCatalogo("que documentos hay cargados")).isTrue();
        assertThat(AsistenteChatService.pideCatalogo("¿Qué normativa puedo consultar?")).isTrue();
        assertThat(AsistenteChatService.pideCatalogo("¿Qué leyes hay sobre salud?")).isFalse();
        assertThat(AsistenteChatService.pideCatalogo("¿Qué beneficios contempla la normativa para jubilados?")).isFalse();
        assertThat(AsistenteChatService.nombreLegible("Decretos/Ley_organica.pdf")).isEqualTo("Ley organica");
    }

    private static ChatSolicitud solicitud(String pregunta) {
        return new ChatSolicitud(pregunta, "c1", null, null);
    }

    @Test
    void sustituyeToolCallInventadoPorMensajeClaro() {
        Flux<ChatResponse> fuente = Flux.just(respuesta(
                "{\"name\":\"consultar_sql\",\"parameters\":{\"sql\":\"SELECT * FROM solicitudes_beneficio\"}}"));
        AsistenteChatService servicio = servicioMinimo();
        StepVerifier.create(servicio.componerStream(fuente, new AtomicBoolean()))
                .assertNext(evento -> assertThat(evento.event()).isEqualTo("estado"))
                .assertNext(evento -> {
                    assertThat(evento.event()).isEqualTo("token");
                    assertThat(evento.data()).isEqualTo(RespuestaTextoSanitizer.MENSAJE_BLOQUEADO);
                })
                .verifyComplete();
    }

    @Test
    void traduceErroresATokenLegible() {
        Flux<ServerSentEvent<String>> flujo = Flux.defer(() -> Flux.<ServerSentEvent<String>>error(new RuntimeException("timeout")))
                .onErrorResume(ex -> Flux.just(AsistenteChatService.evento("token", "La respuesta tardo demasiado. Intentalo de nuevo.")));

        StepVerifier.create(flujo)
                .assertNext(evento -> {
                    assertThat(evento.event()).isEqualTo("token");
                    assertThat(evento.data()).contains("tardo");
                })
                .verifyComplete();
    }

    @Test
    void cancelaSinEmitirMasElementos() {
        Flux<ChatResponse> fuente = Flux.<ChatResponse>never();
        AsistenteChatService servicio = servicioMinimo();
        StepVerifier.create(servicio.componerStream(fuente, new AtomicBoolean()))
                .expectNextMatches(evento -> "estado".equals(evento.event()))
                .thenCancel()
                .verify();
    }

    private AsistenteChatService servicioMinimo() {
        return new AsistenteChatService(
                null,
                null,
                null,
                null,
                io.micrometer.observation.ObservationRegistry.NOOP,
                new com.fasterxml.jackson.databind.ObjectMapper());
    }

    private ChatResponse respuesta(String texto) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(texto))));
    }
}
