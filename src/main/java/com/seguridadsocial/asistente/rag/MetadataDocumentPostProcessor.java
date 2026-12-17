package com.seguridadsocial.asistente.rag;

import java.util.ArrayList;
import java.util.List;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.postretrieval.document.DocumentPostProcessor;

public class MetadataDocumentPostProcessor implements DocumentPostProcessor {

    public static final String PREFIJO = "Fuente: ";

    @Override
    public List<Document> process(Query query, List<Document> documents) {
        if (documents == null || documents.isEmpty()) {
            return List.of();
        }
        List<Document> procesados = new ArrayList<>(documents.size());
        for (Document documento : documents) {
            String archivo = String.valueOf(documento.getMetadata().getOrDefault("archivo", "desconocida"));
            Object pagina = documento.getMetadata().get("page_number");
            Object articulo = documento.getMetadata().get("articulo");
            StringBuilder encabezado = new StringBuilder(PREFIJO).append(archivo);
            if (pagina != null) {
                encabezado.append(", pagina ").append(pagina);
            }
            if (articulo != null) {
                encabezado.append(", articulo ").append(articulo);
            }
            encabezado.append('\n');
            String texto = documento.getText() == null ? "" : documento.getText();
            procesados.add(new Document(encabezado.toString() + texto, documento.getMetadata()));
        }
        return procesados;
    }
}
