package com.seguridadsocial.asistente.normativa;

import static org.assertj.core.api.Assertions.assertThat;

import com.seguridadsocial.asistente.config.FuentesProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FuentesPathResolverTest {

    @TempDir
    Path temp;

    @Test
    void aceptaArchivosDentroDeFuentesYRechazaSalidas() throws IOException {
        Path archivo = temp.resolve("ley.pdf");
        Files.writeString(archivo, "%PDF");
        FuentesPathResolver resolver = new FuentesPathResolver(new FuentesProperties(temp.toString()));

        assertThat(resolver.resolver("ley.pdf")).contains(archivo.toAbsolutePath().normalize());
        assertThat(resolver.resolver("../ley.pdf")).isEmpty();
        assertThat(resolver.resolver("..\\secreto.txt")).isEmpty();
        assertThat(resolver.resolver("/etc/passwd")).isEmpty();
        assertThat(FuentesPathResolver.rutaSegura("docs/ley.pdf")).isTrue();
        assertThat(FuentesPathResolver.rutaSegura("../x")).isFalse();
    }
}
