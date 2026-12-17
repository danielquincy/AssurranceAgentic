package com.seguridadsocial.asistente.normativa;

import com.seguridadsocial.asistente.config.FuentesProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class FuentesPathResolver {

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
        if (!objetivo.startsWith(raiz) || !Files.isRegularFile(objetivo)) {
            return Optional.empty();
        }
        return Optional.of(objetivo);
    }

    public static boolean rutaSegura(String relativo) {
        if (relativo == null || relativo.isBlank()) {
            return false;
        }
        String limpio = relativo.trim().replace('\\', '/');
        return !limpio.startsWith("/") && !limpio.contains("..");
    }
}
