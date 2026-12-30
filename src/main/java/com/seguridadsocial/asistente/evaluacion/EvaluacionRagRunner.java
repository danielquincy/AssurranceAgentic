package com.seguridadsocial.asistente.evaluacion;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seguridadsocial.asistente.rag.BuscadorHibrido;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/**
 * Mide la calidad de la recuperacion del RAG con un conjunto de preguntas cuya respuesta se
 * conoce (archivo y articulo). No usa el modelo de chat, solo embeddings y pgvector, asi que es
 * rapido y repetible. Para cada combinacion de topK y umbral informa:
 *
 * <ul>
 *   <li>acierto: % de preguntas con al menos un fragmento correcto entre los recuperados
 *   <li>fragmentos: promedio de fragmentos que llegarian al modelo (contexto)
 * </ul>
 *
 * Se ejecuta con el perfil "evaluacion" y termina al acabar.
 */
@Component
@Profile("evaluacion")
public class EvaluacionRagRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(EvaluacionRagRunner.class);
    private static final int[] TOP_KS = {2, 4, 5, 6, 8};
    private static final double[] UMBRALES = {0.0, 0.35, 0.4, 0.45, 0.5};

    private final BuscadorHibrido buscador;
    private final ObjectMapper objectMapper;
    private final Resource preguntas;

    public EvaluacionRagRunner(
            BuscadorHibrido buscador,
            ObjectMapper objectMapper,
            @Value("${asistente.evaluacion.preguntas:classpath:evaluacion/preguntas.json}") Resource preguntas) {
        this.buscador = buscador;
        this.objectMapper = objectMapper;
        this.preguntas = preguntas;
    }

    public record Pregunta(String pregunta, List<String> archivos, List<String> articulos) {
    }

    record Recuperado(String archivo, String articulo, double puntuacion) {
    }

    @Override
    public void run(String... args) throws IOException {
        List<Pregunta> lista = cargar();
        int maxK = TOP_KS[TOP_KS.length - 1];
        log.info("Evaluando {} preguntas (topK maximo {})", lista.size(), maxK);
        Map<Double, List<List<Recuperado>>> porUmbral = new LinkedHashMap<>();
        for (double umbral : UMBRALES) {
            porUmbral.put(umbral, recuperar(lista, maxK, umbral));
        }
        informarDetalle(lista, porUmbral.get(UMBRALES[0]), maxK);
        informarTabla(lista, porUmbral);
    }

    /** Usa el mismo buscador que el chat, para medir lo que de verdad recibe el modelo. */
    private List<List<Recuperado>> recuperar(List<Pregunta> lista, int maxK, double umbral) {
        List<List<Recuperado>> resultados = new ArrayList<>();
        for (Pregunta pregunta : lista) {
            List<Recuperado> recuperados = new ArrayList<>();
            for (Document documento : buscador.buscar(pregunta.pregunta(), null, maxK, umbral)) {
                Map<String, Object> metadata = documento.getMetadata();
                recuperados.add(new Recuperado(
                        String.valueOf(metadata.getOrDefault("archivo", "")),
                        metadata.get("articulo") == null ? null : String.valueOf(metadata.get("articulo")),
                        documento.getScore() == null ? 0.0 : documento.getScore()));
            }
            resultados.add(recuperados);
        }
        return resultados;
    }

    private List<Pregunta> cargar() throws IOException {
        try (InputStream entrada = preguntas.getInputStream()) {
            return objectMapper.readValue(entrada, new TypeReference<List<Pregunta>>() {
            });
        }
    }

    static boolean esCorrecto(Pregunta pregunta, Recuperado recuperado) {
        if (!pregunta.archivos().contains(recuperado.archivo())) {
            return false;
        }
        List<String> articulos = pregunta.articulos();
        return articulos == null || articulos.isEmpty() || articulos.contains(recuperado.articulo());
    }

    /** Posicion (1..n) del primer fragmento correcto, o 0 si no aparece. */
    static int posicionAcierto(Pregunta pregunta, List<Recuperado> recuperados, int topK, double umbral) {
        for (int i = 0; i < Math.min(topK, recuperados.size()); i++) {
            Recuperado recuperado = recuperados.get(i);
            if (recuperado.puntuacion() < umbral) {
                break;
            }
            if (esCorrecto(pregunta, recuperado)) {
                return i + 1;
            }
        }
        return 0;
    }

    private void informarDetalle(List<Pregunta> lista, List<List<Recuperado>> resultados, int maxK) {
        StringBuilder texto = new StringBuilder("\nDetalle por pregunta (topK " + maxK + ", sin umbral)\n");
        for (int i = 0; i < lista.size(); i++) {
            Pregunta pregunta = lista.get(i);
            List<Recuperado> recuperados = resultados.get(i);
            int posicion = posicionAcierto(pregunta, recuperados, maxK, 0.0);
            texto.append(String.format(Locale.ROOT, "%s %2d. %s%n",
                    posicion > 0 ? "OK " : "NO ", i + 1, pregunta.pregunta()));
            if (posicion > 0) {
                Recuperado acierto = recuperados.get(posicion - 1);
                texto.append(String.format(Locale.ROOT, "       acierto en posicion %d: %s art. %s%n",
                        posicion, acierto.archivo(), acierto.articulo()));
            }
            else if (!recuperados.isEmpty()) {
                Recuperado primero = recuperados.get(0);
                texto.append(String.format(Locale.ROOT, "       primero recuperado: %s art. %s%n",
                        primero.archivo(), primero.articulo()));
            }
        }
        log.info(texto.toString());
    }

    private void informarTabla(List<Pregunta> lista, Map<Double, List<List<Recuperado>>> porUmbral) {
        StringBuilder texto = new StringBuilder("\nAcierto % (fragmentos promedio al modelo)\n");
        texto.append(String.format(Locale.ROOT, "%-8s", "umbral"));
        for (int topK : TOP_KS) {
            texto.append(String.format(Locale.ROOT, "%16s", "topK " + topK));
        }
        texto.append('\n');
        for (double umbral : UMBRALES) {
            List<List<Recuperado>> resultados = porUmbral.get(umbral);
            texto.append(String.format(Locale.ROOT, "%-8.2f", umbral));
            for (int topK : TOP_KS) {
                int aciertos = 0;
                long fragmentos = 0;
                for (int i = 0; i < lista.size(); i++) {
                    if (posicionAcierto(lista.get(i), resultados.get(i), topK, 0.0) > 0) {
                        aciertos++;
                    }
                    fragmentos += resultados.get(i).stream().limit(topK).count();
                }
                double porcentaje = lista.isEmpty() ? 0 : 100.0 * aciertos / lista.size();
                double promedio = lista.isEmpty() ? 0 : (double) fragmentos / lista.size();
                texto.append(String.format(Locale.ROOT, "%9.0f%% (%4.1f)", porcentaje, promedio));
            }
            texto.append('\n');
        }
        texto.append("Elige la combinacion con mas acierto y menos fragmentos, y fijala en ")
                .append("ASISTENTE_RAG_TOP_K / ASISTENTE_RAG_UMBRAL.\n");
        log.info(texto.toString());
    }
}
