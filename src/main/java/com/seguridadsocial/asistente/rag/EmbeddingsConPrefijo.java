package com.seguridadsocial.asistente.rag;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

/**
 * EmbeddingGemma se entreno con un prefijo distinto para preguntas y para documentos, y Ollama no
 * los anade. Con otros modelos el texto pasa sin cambios. Se usa igual al indexar y al buscar: si
 * los prefijos cambian hay que reindexar.
 */
public class EmbeddingsConPrefijo implements EmbeddingModel {

    private final EmbeddingModel base;
    private final String prefijoPregunta;
    private final String prefijoDocumento;

    public EmbeddingsConPrefijo(EmbeddingModel base, String modelo) {
        this.base = base;
        boolean gemma = modelo != null && modelo.startsWith("embeddinggemma");
        this.prefijoPregunta = gemma ? "task: search result | query: " : "";
        this.prefijoDocumento = gemma ? "title: none | text: " : "";
    }

    @Override
    public EmbeddingResponse call(EmbeddingRequest request) {
        return base.call(request);
    }

    @Override
    public float[] embed(String pregunta) {
        return base.embed(prefijoPregunta + pregunta);
    }

    @Override
    public float[] embed(Document document) {
        return base.embed(getEmbeddingContent(document));
    }

    @Override
    public String getEmbeddingContent(Document document) {
        return prefijoDocumento + document.getText();
    }

    @Override
    public int dimensions() {
        return base.dimensions();
    }
}
