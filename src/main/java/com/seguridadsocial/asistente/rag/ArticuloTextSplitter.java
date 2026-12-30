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
 * subdividen conservando esa metadata. Cada fragmento empieza con el titulo y el capitulo al que
 * pertenece: un articulo como "La edad minima de retiro no podra exceder de 60 anos" no dice que
 * trata de la pension de vejez, y sin ese contexto la busqueda no lo encuentra. Si el documento no tiene suficientes articulos
 * reconocibles devuelve null y quien llama aplica el troceo por tokens.
 */
public class ArticuloTextSplitter {

    static final Pattern ENCABEZADO = Pattern.compile(
            "(?imu)^[ \\t]*(?:art[ií]culo|arto\\.?|art\\.)[ \\t]*(\\d{1,4})(?![\\d])");

    /** "CAPITULO II: Vejez". El nombre puede estar en la linea siguiente. */
    static final Pattern DIVISION = Pattern.compile(
            "(?mu)^[ \\t]*(T[IÍií]TULO|T[ií]tulo|CAP[IÍ]TULO|Cap[ií]tulo)[ \\t]+([IVXLl]{1,7}|\\d{1,2})\\b[ \\t]*[.:\\-]*"
                    + "[ \\t]*([^\\n]*)(?:\\n(?![ \\t]*(?:T[IÍ]TULO|CAP[IÍ]TULO)\\b)[ \\t]*([^\\n]*))?");

    private static final int MAX_NOMBRE_DIVISION = 120;
    /** Un encabezado de capitulo al final de un articulo pertenece al articulo siguiente. */
    private static final int MAX_COLA_DIVISION = 250;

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
        List<Division> divisiones = divisiones(texto);
        List<Document> fragmentos = new ArrayList<>();
        int primero = cortes.get(0)[0];
        agregar(fragmentos, paginas, inicios, texto, 0, primero, null, null);
        for (int i = 0; i < cortes.size(); i++) {
            int inicio = cortes.get(i)[0];
            int fin = i + 1 < cortes.size() ? cortes.get(i + 1)[0] : texto.length();
            agregar(fragmentos, paginas, inicios, texto, inicio, finSinDivision(divisiones, inicio, fin),
                    numeros.get(i), contexto(divisiones, inicio));
        }
        return fragmentos;
    }

    private record Division(int inicio, boolean titulo, String texto) {
    }

    private static List<Division> divisiones(CharSequence texto) {
        List<Division> divisiones = new ArrayList<>();
        Matcher matcher = DIVISION.matcher(texto);
        while (matcher.find()) {
            String nombre = matcher.group(3).strip();
            if (nombre.isEmpty() && matcher.group(4) != null
                    && !ENCABEZADO.matcher(matcher.group(4)).find()) {
                nombre = matcher.group(4).strip();
            }
            // "Titulo II de esta ley" dentro de un articulo es una referencia, no un encabezado.
            if (!nombre.isEmpty() && Character.isLowerCase(nombre.charAt(0))) {
                continue;
            }
            if (nombre.length() > MAX_NOMBRE_DIVISION) {
                nombre = nombre.substring(0, MAX_NOMBRE_DIVISION).strip();
            }
            boolean titulo = Character.toUpperCase(matcher.group(1).charAt(0)) == 'T';
            String numero = matcher.group(2).replace('l', 'I');
            divisiones.add(new Division(matcher.start(), titulo,
                    (titulo ? "Título " : "Capítulo ") + numero + (nombre.isEmpty() ? "" : ": " + nombre)));
        }
        return divisiones;
    }

    /** Titulo y capitulo vigentes en esa posicion, o null si el documento no los tiene. */
    private static String contexto(List<Division> divisiones, int posicion) {
        String titulo = null;
        String capitulo = null;
        for (Division division : divisiones) {
            if (division.inicio() > posicion) {
                break;
            }
            if (division.titulo()) {
                titulo = division.texto();
                capitulo = null;
            }
            else {
                capitulo = division.texto();
            }
        }
        if (titulo == null) {
            return capitulo;
        }
        return capitulo == null ? titulo : titulo + ". " + capitulo;
    }

    private static int finSinDivision(List<Division> divisiones, int inicio, int fin) {
        return divisiones.stream()
                .mapToInt(Division::inicio)
                .filter(posicion -> posicion > inicio && posicion < fin && fin - posicion <= MAX_COLA_DIVISION)
                .findFirst()
                .orElse(fin);
    }

    private static String conContexto(String contexto, String contenido) {
        return contexto == null ? contenido : contexto + "\n" + contenido;
    }

    private void agregar(
            List<Document> destino,
            List<Document> paginas,
            List<Integer> inicios,
            CharSequence texto,
            int inicio,
            int fin,
            String articulo,
            String contexto) {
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
            destino.add(new Document(conContexto(contexto, contenido), metadata));
            return;
        }
        for (Document parte : subdivisor.apply(List.of(fragmento))) {
            if (parte.getText() != null && !parte.getText().isBlank()) {
                destino.add(new Document(conContexto(contexto, parte.getText()), new HashMap<>(metadata)));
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
