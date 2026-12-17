package com.seguridadsocial.asistente.chat;

import java.util.ArrayList;
import java.util.List;
import org.springframework.ai.document.Document;

public final class TurnoContexto {

    private final List<Document> documentos = new ArrayList<>();

    public synchronized void guardarDocumentos(List<Document> recuperados) {
        documentos.clear();
        if (recuperados != null) {
            documentos.addAll(recuperados);
        }
    }

    public synchronized List<Document> documentos() {
        return List.copyOf(documentos);
    }
}
