# Flujo de pruebas y procesos

Guía para levantar el asistente, cargar la normativa y comprobar cada parte: ingesta, evaluación del RAG, chat con citas, agente con herramientas y Actuator. Sigue los pasos en orden la primera vez.

## Procesos del sistema

```mermaid
flowchart TD
  subgraph Ingesta["Ingesta (perfil ingest, se ejecuta y termina)"]
    F[Fuentes/*.pdf y *.jpg] --> H{¿Hash y versión<br/>ya indexados?}
    H -- sí --> S[Se omite]
    H -- no o cambió --> B[Borrar fragmentos viejos]
    B --> P{¿Página con texto?}
    P -- sí --> T[Texto con PDFBox]
    P -- no --> V[Transcripción con modelo de visión]
    T --> A[Troceo por artículo]
    V --> A
    A --> E[Embeddings nomic-embed-text]
    E --> PG[(pgvector)]
    F -. archivo borrado .-> O[Eliminar huérfanos]
  end

  subgraph Chat["Chat (app en 8080)"]
    U[Angular] -->|POST /api/v1/chat/stream| C[ChatController]
    C --> M[Memoria de conversación]
    M --> R[RAG: topK fragmentos de pgvector]
    R --> L[Ollama llama3.2]
    L <-->|tool calling| HT[listar_normativas<br/>buscar_en_normativa<br/>obtener_articulo]
    L --> SSE[SSE: estado, cita, token]
    SSE --> U
  end

  PG --> R
  PG --> HT

  subgraph Evaluacion["Evaluación (perfil evaluacion)"]
    Q[evaluacion/preguntas.json] --> X[Búsqueda en pgvector]
    X --> Y[Tabla acierto por topK y umbral]
  end
  PG --> X
```

| Proceso | Cómo se lanza | Qué hace |
| --- | --- | --- |
| Aplicación | `docker compose up -d --build` | API, SPA y Actuator. Lee el índice; no lo escribe. |
| Ingesta | `docker compose --profile ingest run --rm app-ingest` | Indexa archivos nuevos o modificados y borra los que ya no están. Se puede repetir sin miedo. |
| Evaluación | `docker compose --profile evaluacion run --rm app-evaluacion` | Mide la recuperación con 26 preguntas de respuesta conocida. |
| Pruebas | `mvn test` | Unitarias siempre; integración con Testcontainers si hay Docker. |

## 1. Preparación

1. Copia `.env.example` a `.env` y completa al menos `POSTGRES_PASSWORD`, `DB_PASSWORD` y `ACTUATOR_PASSWORD`.
2. Activa el modelo de visión para los PDF escaneados y la imagen:

   ```
   OLLAMA_VISION_MODEL=glm-ocr
   ```

   Si la transcripción sale con muchos errores, prueba `qwen2.5vl` o `llama3.2-vision` cambiando solo esa variable.

3. Si ya tenías el volumen de Postgres de antes, no hace falta borrarlo. El índice cambió de formato (troceo por artículo), así que la próxima ingesta reindexa todo por sí sola.

**Comprobación:** `docker compose config` no da errores.

## 2. Construir y levantar

```bash
docker compose build
docker compose up -d postgres ollama
docker compose up ollama-init
```

`ollama-init` descarga `llama3.2`, `nomic-embed-text` y el modelo de visión. La primera vez tarda varios minutos.

**Comprobación:** `docker exec asistente-bi-ollama ollama list` muestra los tres modelos.

## 3. Ingesta

```bash
docker compose --profile ingest run --rm app-ingest
```

Qué buscar en el log:

- `Modelo de vision para transcripciones: glm-ocr`
- `troceado por articulos` en las leyes con texto
- `Transcribiendo Decretos/decreto_pension_reducida.pdf pagina N/M` recorriendo **todas** las páginas, no solo 6
- `Transcribiendo imagen Decretos/Relativo_a_la_Pensión-de_Vejez_Reducida.jpg`
- Al final, `Ingesta terminada`

**Comprobación en base de datos:**

```bash
docker exec -e PGPASSWORD=$POSTGRES_PASSWORD asistente-bi-postgres psql -U bi_admin -d seguridad_social -c "
SELECT metadata->>'archivo' AS archivo,
       COUNT(*) AS fragmentos,
       COUNT(metadata->>'articulo') AS con_articulo,
       BOOL_OR((metadata->>'transcripcion')::boolean) AS transcrito
FROM vector_store GROUP BY 1 ORDER BY 1;"
```

Debe haber 14 archivos. La Ley 733 tiene alrededor de 214 fragmentos, casi todos con artículo, y los escaneados aparecen con `transcrito = t`.

**Reindexado incremental:** vuelve a ejecutar la ingesta. Todos los archivos deben salir como `Ya indexado y sin cambios`. Si modificas o reemplazas un PDF, solo ese se reindexa; si lo borras de `Fuentes/`, sus fragmentos desaparecen.

> Aviso: `Decretos/Ley_organica.pdf` y `Decretos/ley_personas_jubiladas.pdf` son el mismo archivo (mismo contenido). Conviene quitar uno para no duplicar citas; la ingesta borrará sus fragmentos en la siguiente ejecución.

## 4. Evaluación del RAG

```bash
docker compose --profile evaluacion run --rm app-evaluacion
```

Muestra el detalle por pregunta (`OK` o `NO`, posición y similitud) y una tabla de acierto por `topK` y umbral. Elige la combinación con más acierto y menos fragmentos, y ponla en `.env`:

```
ASISTENTE_RAG_TOP_K=6
ASISTENTE_RAG_UMBRAL=0.3
```

Después: `docker compose up -d app`. Cuando una respuesta del chat sea mala, añade esa pregunta a `src/main/resources/evaluacion/preguntas.json` con el archivo y el artículo correctos.

## 5. Aplicación y Actuator

```bash
docker compose up -d app
```

| Comprobación | Comando | Resultado esperado |
| --- | --- | --- |
| Liveness | `curl localhost:8081/actuator/health/liveness` | `200` y `UP` |
| Readiness | `curl localhost:8081/actuator/health/readiness` | `200` (falla con `503` si el índice está vacío o Ollama no responde) |
| Detalle de health | `curl -u actuator:$ACTUATOR_PASSWORD localhost:8081/actuator/health` | Componentes `vectorIndex` con documentos y fragmentos, `ollama` con modelos |
| Métricas sin usuario | `curl -i localhost:8081/actuator/prometheus` | `401` |
| Métricas con usuario | `curl -u actuator:$ACTUATOR_PASSWORD localhost:8081/actuator/prometheus \| grep asistente_` | `asistente_normativa_documentos`, `asistente_normativa_fragmentos`, `asistente_respuesta_*` |
| Info | `curl localhost:8081/actuator/info` | Modelo, embedding y carpeta de fuentes |
| Catálogo | `curl localhost:8080/api/v1/normativa` | Lista de archivos con fragmentos |
| Artículo en el visor | `curl "localhost:8080/api/v1/normativa/fragmentos?archivo=Decretos/Ley_organica.pdf"` | Fragmentos con `articulo` |

## 6. Chat y citas

Abre `http://localhost:8080` y prueba:

| Pregunta | Qué comprobar |
| --- | --- |
| ¿Cuál es la edad mínima de retiro para la pensión de vejez? | Respuesta basada en el Arto. 48 de la Ley Orgánica; bajo la respuesta aparecen citas con `pág.` y `art.`. |
| ¿Qué beneficios tienen los jubilados en la tarifa eléctrica? | Cita a `Beneficios_personas_jubiladas.pdf`, art. 6. |
| ¿Qué es la pensión de vejez reducida? | Usa el texto transcrito del decreto escaneado o de la imagen. |
| Una pregunta fuera de tema (por ejemplo, la receta de un pastel) | Dice que no encontró normativa suficiente, sin inventar. |

Prueba también el filtro por ley del compositor: elige una ley y pregunta algo que esté en otra. La respuesta debe limitarse a la ley elegida.

Por línea de comandos:

```bash
curl -N -X POST localhost:8080/api/v1/chat/stream -H 'Content-Type: application/json' \
  -d '{"pregunta":"¿Qué grados de invalidez existen?","conversacionId":"11111111-1111-1111-1111-111111111111"}'
```

Deben llegar `event:estado`, luego varios `event:cita` y después los `event:token`.

**Memoria:** en la misma conversación pregunta «¿y cuál es la pensión en el grado parcial?». El asistente debe entender que sigues hablando de invalidez.

## 7. Agente con herramientas

| Pregunta | Herramienta esperada (ver log de la app) |
| --- | --- |
| ¿Qué leyes tienes disponibles? | `Herramienta listar_normativas` |
| Dame el texto completo del artículo 57 de la Ley Orgánica | `Herramienta obtener_articulo: archivo='Ley_organica' numero='57'` |
| Busca en el Reglamento General qué pasa con los asegurados cesantes | `Herramienta buscar_en_normativa ... archivo='Reglamento_General'` |

```bash
docker logs -f asistente-bi-app | grep Herramienta
```

Si el modelo escribe la llamada como texto en lugar de ejecutarla, el sanitizador la oculta y muestra «No pude generar una respuesta válida...». Si pasa a menudo, prueba un modelo con mejor soporte de herramientas (`OLLAMA_CHAT_MODEL=qwen2.5:7b` o `llama3.1:8b`) o desactívalas con `ASISTENTE_HERRAMIENTAS=false`.

## 8. Errores controlados

| Escenario | Cómo provocarlo | Esperado |
| --- | --- | --- |
| Ollama caído | `docker stop asistente-bi-ollama` y preguntar | Token «No pude conectar con el modelo de lenguaje (Ollama)...»; readiness en `503` |
| Modelo no descargado | `OLLAMA_CHAT_MODEL=no-existe` y reiniciar `app` | «El modelo configurado no está descargado en Ollama.» |
| Pregunta vacía | `-d '{"pregunta":"","conversacionId":"x"}'` | `400` |
| Ruta maliciosa | `curl "localhost:8080/api/v1/normativa/archivo?archivo=../../etc/passwd"` | `404` |

Recuerda volver a arrancar Ollama: `docker start asistente-bi-ollama`.

## 9. Pruebas automáticas

```bash
mvn test
```

- Unitarias (siempre): stream SSE y citas, sanitizador, troceo por artículos, detección de páginas escaneadas, hash de archivos, herramientas del agente, evaluación y rutas seguras.
- Integración (`AplicacionIntegracionTest`, solo con Docker): levanta `pgvector/pgvector:pg17` con Testcontainers y comprueba catálogo, SPA, validación del chat, liveness, readiness y la protección de las métricas. Sin Docker aparece como omitida (*skipped*).

Frontend:

```bash
cd frontend && npm ci && npm run build
```

## Lista de verificación rápida

- [ ] `ollama list` muestra chat, embeddings y visión
- [ ] La ingesta procesa todas las páginas de los escaneados
- [ ] La segunda ingesta no reindexa nada
- [ ] La evaluación está por encima del 80 % de acierto con el topK elegido
- [ ] Readiness `200`, prometheus `401` sin usuario
- [ ] Las citas muestran página y artículo
- [ ] `obtener_articulo` aparece en el log al pedir un artículo concreto
- [ ] Con Ollama detenido, el chat muestra un error legible
- [ ] `mvn test` en verde
