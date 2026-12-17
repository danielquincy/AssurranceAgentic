package com.seguridadsocial.asistente.chat;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RespuestaTextoSanitizerTest {

    @Test
    void detectaToolCallYSqlPegados() {
        assertTrue(RespuestaTextoSanitizer.esBasura(
                "##Funciónparaobtenerinformación{\"name\":\"consultar_sql\",\"parameters\":{\"sql\":\"SELECT*FROMsolicitudes_beneficio\"}}"));
        assertTrue(RespuestaTextoSanitizer.esBasura("SELECT * FROM articulo_61 LIMIT 200"));
        assertTrue(RespuestaTextoSanitizer.esBasura(
                "consultar_sql {\"parameters\":{\"sql\":\"SELECT 1\"}}"));
    }

    @Test
    void detectaCualquierToolCallEscritoComoTexto() {
        assertTrue(RespuestaTextoSanitizer.esBasura(
                "{\"name\": \"buscar_en_ley\", \"parameters\": {\"consulta\": \"vejez\"}}"));
        assertTrue(RespuestaTextoSanitizer.esBasura(
                "{\"name\":\"listar_leyes\",\"arguments\":{}}"));
    }

    @Test
    void permiteTextoNormal() {
        assertFalse(RespuestaTextoSanitizer.esBasura(
                "## Prestaciones\n\n- La ley garantiza cobertura en los términos del régimen."));
        assertFalse(RespuestaTextoSanitizer.esBasura("La pensión de vejez se reconoce según la ley."));
        assertFalse(RespuestaTextoSanitizer.esBasura("Voy a revisar el decreto para responder."));
    }

    @Test
    void detectaSqlEnBloqueYPegadoSinEspacios() {
        assertTrue(RespuestaTextoSanitizer.esBasura("```sql\nSELECT COUNT(*) FROM asegurados WHERE estado='ACTIVO'"));
        assertTrue(RespuestaTextoSanitizer.esBasura("SELECTCOUNT(*)FROMaseguradosWHEREestado='ACTIVO'"));
    }
}
