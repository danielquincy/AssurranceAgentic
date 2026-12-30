package com.seguridadsocial.asistente.rag;

import java.util.List;
import java.util.regex.Pattern;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.preretrieval.query.transformation.QueryTransformer;

/**
 * Una pregunta de seguimiento ("¿y que requisitos hay?") no dice de que tema trata. Para buscar en
 * la normativa se le antepone la pregunta anterior del usuario. No usa el modelo de lenguaje: en
 * CPU, reescribir la pregunta anadiria muchos segundos a cada respuesta.
 */
public class SeguimientoQueryTransformer implements QueryTransformer {

    private static final Pattern SEGUIMIENTO = Pattern.compile(
            "(?iu)^[¿¡\\s]*(?:(?:y|e|pero|entonces|adem[aá]s|tambi[eé]n)\\b"
                    + "|(?:qu[eé]|cu[aá]l|cu[aá]nto|c[oó]mo|qui[eé]n(?:es)?)\\s+(?:es|son|hay|dice)\\s+(?:eso|esa|ese|esos|esas)\\b).*");

    @Override
    public Query transform(Query query) {
        if (!SEGUIMIENTO.matcher(query.text().replaceAll("\\s+", " ")).matches()) {
            return query;
        }
        String anterior = preguntaAnterior(query);
        return anterior == null ? query : query.mutate().text(anterior + " " + query.text()).build();
    }

    private static String preguntaAnterior(Query query) {
        List<Message> historial = query.history();
        for (int i = historial.size() - 1; i >= 0; i--) {
            Message mensaje = historial.get(i);
            if (mensaje.getMessageType() == MessageType.USER && !query.text().equals(mensaje.getText())) {
                return mensaje.getText();
            }
        }
        return null;
    }
}
