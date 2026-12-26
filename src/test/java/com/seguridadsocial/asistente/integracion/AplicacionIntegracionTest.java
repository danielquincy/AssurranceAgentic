package com.seguridadsocial.asistente.integracion;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * Arranca la aplicacion completa contra un Postgres con pgvector real (Testcontainers). Ollama no
 * se levanta: se comprueba el arranque, la API, la SPA y la seguridad de Actuator. Si no hay
 * Docker disponible la prueba se omite.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "management.server.port=0",
            "spring.ai.vectorstore.pgvector.initialize-schema=true",
            "spring.ai.chat.memory.repository.jdbc.initialize-schema=always",
            "spring.ai.ollama.base-url=http://localhost:1",
            "asistente.actuator.usuario=monitor",
            "asistente.actuator.clave=clave-de-prueba"
        })
class AplicacionIntegracionTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("seguridad_social");

    @DynamicPropertySource
    static void baseDeDatos(DynamicPropertyRegistry registro) {
        registro.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registro.add("spring.datasource.username", POSTGRES::getUsername);
        registro.add("spring.datasource.password", POSTGRES::getPassword);
        registro.add("spring.r2dbc.url", () -> "r2dbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT) + "/" + POSTGRES.getDatabaseName());
        registro.add("spring.r2dbc.username", POSTGRES::getUsername);
        registro.add("spring.r2dbc.password", POSTGRES::getPassword);
    }

    @LocalServerPort
    int puerto;

    @LocalManagementPort
    int puertoGestion;

    private WebTestClient app() {
        return WebTestClient.bindToServer().baseUrl("http://localhost:" + puerto).build();
    }

    private WebTestClient gestion() {
        return WebTestClient.bindToServer().baseUrl("http://localhost:" + puertoGestion).build();
    }

    @Test
    void elCatalogoArrancaVacio() {
        app().get().uri("/api/v1/normativa").exchange()
                .expectStatus().isOk()
                .expectBody().json("[]");
    }

    @Test
    void laSpaSeSirveEnRutasDelFrontend() {
        app().get().uri("/normativa").exchange()
                .expectStatus().isOk();
    }

    @Test
    void elVisorPuedeIncrustarLosDocumentosDeLaPropiaAplicacion() {
        app().get().uri("/api/v1/normativa").exchange()
                .expectHeader().valueEquals("X-Frame-Options", "SAMEORIGIN");
    }

    @Test
    void elChatValidaLaPreguntaSinPedirCsrf() {
        app().post().uri("/api/v1/chat/stream")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"pregunta\":\"\",\"conversacionId\":\"c1\"}")
                .exchange()
                .expectStatus().isBadRequest();
    }

    @Test
    void ollamaNoUsaElClienteQueCortaALosDiezSegundos(
            @org.springframework.beans.factory.annotation.Autowired
            org.springframework.web.client.RestClient.Builder builder) {
        org.assertj.core.api.Assertions.assertThat(org.springframework.test.util.ReflectionTestUtils.getField(builder, "requestFactory"))
                .isInstanceOf(org.springframework.http.client.JdkClientHttpRequestFactory.class);
    }

    @Test
    void livenessEsPublico() {
        gestion().get().uri("/actuator/health/liveness").exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("UP");
    }

    @Test
    void readinessFallaConIndiceVacioYSinOllama() {
        gestion().get().uri("/actuator/health/readiness").exchange()
                .expectStatus().isEqualTo(503);
    }

    @Test
    void metricasExigenUsuarioDeActuator() {
        gestion().get().uri("/actuator/metrics").exchange()
                .expectStatus().isUnauthorized();
        gestion().get().uri("/actuator/metrics")
                .headers(h -> h.setBasicAuth("monitor", "clave-de-prueba"))
                .exchange()
                .expectStatus().isOk();
    }
}
