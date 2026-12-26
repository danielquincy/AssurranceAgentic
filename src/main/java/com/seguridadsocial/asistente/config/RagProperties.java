package com.seguridadsocial.asistente.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Parametros de recuperacion del RAG. Se ajustan con la evaluacion (perfil "evaluacion").
 *
 * @param topK fragmentos que recibe el modelo en cada turno del chat
 * @param umbral similitud minima (0 a 1) por significado; si ningun fragmento llega, la pregunta se
 *     considera ajena a la normativa
 * @param busquedaTopK resultados de la busqueda semantica del visor
 * @param busquedaUmbral similitud minima en la busqueda del visor
 */
@ConfigurationProperties(prefix = "asistente.rag")
public record RagProperties(int topK, double umbral, int busquedaTopK, double busquedaUmbral) {

    public RagProperties {
        topK = topK > 0 ? topK : 6;
        umbral = umbral > 0 ? umbral : 0.65;
        busquedaTopK = busquedaTopK > 0 ? busquedaTopK : 8;
        busquedaUmbral = busquedaUmbral > 0 ? busquedaUmbral : 0.35;
    }
}
