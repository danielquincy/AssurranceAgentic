package com.seguridadsocial.asistente.normativa;

import com.seguridadsocial.asistente.config.FuentesProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class FuentesPathResolver {

    /** Lo unico que se entrega: cualquier otro archivo que caiga en Fuentes no debe salir por la API. */
    private static final List<String> EXTENSIONES = List.of(".pdf", ".jpg", ".jpeg", ".png");

    private final Path raiz;

    public FuentesPathResolver(FuentesProperties fuentesProperties) {
        this.raiz = Path.of(fuentesProperties.directorio()).toAbsolutePath().normalize();
    }

    public Path raiz() {
        return raiz;
    }

    public Optional<Path> resolver(String relativo) {
        if (relativo == null || relativo.isBlank()) {
            return Optional.empty();
        }
        String limpio = relativo.trim().replace('\\', '/');
        if (limpio.startsWith("/") || limpio.contains("..")) {
            return Optional.empty();
        }
        Path objetivo = raiz.resolve(limpio).normalize();
        if (!objetivo.startsWith(raiz) || !esDocumento(objetivo) || !Files.isRegularFile(objetivo)) {
            return Optional.empty();
        }
        return Optional.of(objetivo);
    }

    private static boolean esDocumento(Path archivo) {
        String nombre = archivo.getFileName().toString().toLowerCase(Locale.ROOT);
        return EXTENSIONES.stream().anyMatch(nombre::endsWith);
    }

    public static boolean rutaSegura(String relativo) {
        if (relativo == null || relativo.isBlank()) {
            return false;
        }
        String limpio = relativo.trim().replace('\\', '/');
        return !limpio.startsWith("/") && !limpio.contains("..");
    }
}
