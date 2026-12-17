package com.seguridadsocial.asistente.rag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;

/**
 * Trocea un documento normativo por articulos. Reconoce encabezados al inicio de linea como
 * "Articulo 5", "Art. 5", "Arto. 5" o "Arto 5o.-". Cada articulo es un fragmento con su numero
 * en la metadata ("articulo") y las paginas donde empieza y termina. Los articulos muy largos se
 * subdividen conservando esa metadata. Si el documento no tiene suficientes articulos
 * reconocibles devuelve null y quien llama aplica el troceo por tokens.
 */
public class ArticuloTextSplitter {

    static final Pattern ENCABEZADO = Pattern.compile(
            "(?imu)^[ \\t]*(?:art[ií]culo|arto\\.?|art\\.)[ \\t]*(\\d{1,4})(?![\\d])");

    private static final int MIN_ARTICULOS = 3;
    private static final int MAX_CARACTERES = 4_000;

    private final TokenTextSplitter subdivisor;

    public ArticuloTextSplitter(TokenTextSplitter subdivisor) {
        this.subdivisor = subdivisor;
    }

    /**
     * @param paginas paginas del mismo archivo, en orden, con metadata "page_number" y
     *     "transcripcion"
     * @return fragmentos por articulo, o null si el documento no esta organizado en articulos
     */
    public List<Document> trocear(List<Document> paginas) {
        StringBuilder texto = new StringBuilder();
        List<Integer> inicios = new ArrayList<>();
        for (Document pagina : paginas) {
            inicios.add(texto.length());
            texto.append(pagina.getText() == null ? "" : pagina.getText()).append('\n');
        }
        Matcher matcher = ENCABEZADO.matcher(texto);
        List<int[]> cortes = new ArrayList<>();
        List<String> numeros = new ArrayList<>();
        while (matcher.find()) {
            cortes.add(new int[] {matcher.start()});
            numeros.add(matcher.group(1));
        }
        if (cortes.size() < MIN_ARTICULOS) {
            return null;
        }
        List<Document> fragmentos = new ArrayList<>();
        int primero = cortes.get(0)[0];
        agregar(fragmentos, paginas, inicios, texto, 0, primero, null);
        for (int i = 0; i < cortes.size(); i++) {
            int inicio = cortes.get(i)[0];
            int fin = i + 1 < cortes.size() ? cortes.get(i + 1)[0] : texto.length();
            agregar(fragmentos, paginas, inicios, texto, inicio, fin, numeros.get(i));
        }
        return fragmentos;
    }

    private void agregar(
            List<Document> destino,
            List<Document> paginas,
            List<Integer> inicios,
            CharSequence texto,
            int inicio,
            int fin,
            String articulo) {
        String contenido = texto.subSequence(inicio, fin).toString().strip();
        if (contenido.chars().filter(Character::isLetterOrDigit).count() < 20) {
            return;
        }
        int paginaInicio = indicePagina(inicios, inicio);
        int paginaFin = indicePagina(inicios, Math.max(inicio, fin - 1));
        Map<String, Object> metadata = new HashMap<>(paginas.get(paginaInicio).getMetadata());
        Object numeroFin = paginas.get(paginaFin).getMetadata().get("page_number");
        if (numeroFin != null) {
            metadata.put("end_page_number", numeroFin);
        }
        if (articulo != null) {
            metadata.put("articulo", articulo);
        }
        Document fragmento = new Document(contenido, metadata);
        if (contenido.length() <= MAX_CARACTERES) {
            destino.add(fragmento);
            return;
        }
        for (Document parte : subdivisor.apply(List.of(fragmento))) {
            if (parte.getText() != null && !parte.getText().isBlank()) {
                destino.add(new Document(parte.getText(), new HashMap<>(metadata)));
            }
        }
    }

    private static int indicePagina(List<Integer> inicios, int posicion) {
        int indice = 0;
        for (int i = 0; i < inicios.size(); i++) {
            if (inicios.get(i) <= posicion) {
                indice = i;
            }
            else {
                break;
            }
        }
        return indice;
    }
}
