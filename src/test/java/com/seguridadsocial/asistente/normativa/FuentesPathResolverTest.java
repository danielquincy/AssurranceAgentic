package com.seguridadsocial.asistente.normativa;

import static org.assertj.core.api.Assertions.assertThat;

import com.seguridadsocial.asistente.config.FuentesProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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

    @Test
    void soloEntregaPdfEImagenes() throws IOException {
        FuentesPathResolver resolver = new FuentesPathResolver(new FuentesProperties(temp.toString()));

        for (String nombre : List.of("ley.pdf", "LEY2.PDF", "decreto.jpg", "decreto2.jpeg", "decreto3.png")) {
            Files.writeString(temp.resolve(nombre), "contenido");
            assertThat(resolver.resolver(nombre)).as(nombre).isPresent();
        }
        for (String nombre : List.of(".env", "Entorno.txt", "ley.pdf.txt", "notas", "clave.pem")) {
            Files.writeString(temp.resolve(nombre), "SECRETO=x");
            assertThat(resolver.resolver(nombre)).as(nombre).isEmpty();
        }
    }
}
