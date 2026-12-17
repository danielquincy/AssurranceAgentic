package com.seguridadsocial.asistente.rag;

import com.seguridadsocial.asistente.chat.TurnoContexto;
import com.seguridadsocial.asistente.chat.TurnoHolder;
import java.util.List;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.retrieval.search.DocumentRetriever;

public class CapturandoDocumentRetriever implements DocumentRetriever {

    private final DocumentRetriever delegado;
    private final TurnoHolder turnoHolder;

    public CapturandoDocumentRetriever(DocumentRetriever delegado, TurnoHolder turnoHolder) {
        this.delegado = delegado;
        this.turnoHolder = turnoHolder;
    }

    @Override
    public List<Document> retrieve(Query query) {
        List<Document> documentos = delegado.retrieve(query);
        TurnoContexto turno = turnoHolder.get();
        if (turno != null) {
            turno.guardarDocumentos(documentos);
        }
        return documentos;
    }
}
