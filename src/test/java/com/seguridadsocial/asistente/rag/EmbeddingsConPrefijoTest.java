package com.seguridadsocial.asistente.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingOptions;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

class EmbeddingsConPrefijoTest {

    private final EmbeddingModel base = mock(EmbeddingModel.class);

    @Test
    void gemmaRecibeUnPrefijoDistintoParaPreguntasYDocumentos() {
        when(base.call(any())).thenReturn(new EmbeddingResponse(List.of(new Embedding(new float[] {1f}, 0))));
        EmbeddingsConPrefijo modelo = new EmbeddingsConPrefijo(base, "embeddinggemma:latest");

        modelo.embed("edad de retiro");
        modelo.embed(List.of(new Document("Arto. 48")), EmbeddingOptions.builder().build(), List::of);

        verify(base).embed("task: search result | query: edad de retiro");
        ArgumentCaptor<EmbeddingRequest> peticion = ArgumentCaptor.forClass(EmbeddingRequest.class);
        verify(base).call(peticion.capture());
        assertThat(peticion.getValue().getInstructions()).containsExactly("title: none | text: Arto. 48");
    }

    @Test
    void otrosModelosRecibenElTextoSinCambios() {
        EmbeddingsConPrefijo modelo = new EmbeddingsConPrefijo(base, "nomic-embed-text");
        modelo.embed("edad de retiro");
        verify(base).embed("edad de retiro");
        assertThat(modelo.getEmbeddingContent(new Document("Arto. 48"))).isEqualTo("Arto. 48");
    }
}
