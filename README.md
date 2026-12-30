# Asistente BI — Spring AI, Reactor y Actuator

Asistente de normativa para seguridad social. La petición de chat no arma el prompt a mano ni bloquea con `join()`: los advisors recuperan la norma y la memoria, el `Flux` solo se decora al suscribirse, el visor lee el índice y los archivos por WebFlux, y Actuator publica readiness, info y métricas de negocio.

El modelo corre en **Ollama (Docker)**, sin dependencia de APIs externas.

Para probarla en Windows paso a paso: [docs/PASO-A-PASO-WINDOWS.md](docs/PASO-A-PASO-WINDOWS.md). Detalle técnico de cada proceso: [docs/PRUEBAS.md](docs/PRUEBAS.md).

## Capturas

**Inicio**

![Pantalla de inicio](docs/capturas/01-inicio.png)

**Respuesta con citas a la norma**

![Respuesta del chat con citas por archivo, página y artículo](docs/capturas/04-chat-con-citas.png)

**Visor del documento original**

![Visor con el PDF original](docs/capturas/03-visor-pdf.png)

**Catálogo de normativa indexada**

![Catálogo de documentos](docs/capturas/02-normativa.png)

**Leyes disponibles**

![Lista de leyes en el chat](docs/capturas/06-leyes-disponibles.png)

**Pregunta ajena a la normativa**

![El asistente no responde sobre temas ajenos](docs/capturas/05-pregunta-ajena.png)

## Flujo compuesto

```mermaid
flowchart LR
  ui[Angular] -->|POST stream| chat[ChatController]
  ui -->|GET catalogo archivo busqueda| normativa[NormativaController]
  chat --> flux[Flux.defer en boundedElastic]
  flux --> advisors[Memoria y RAG]
  advisors --> ollama[ChatClient.stream Ollama]
  ollama --> flux
  flux --> sse[Eventos SSE]
  normativa --> r2dbc[DatabaseClient]
  normativa --> disco[Fuentes]
  flux --> obs[Observation asistente.respuesta]
  r2dbc --> health[Readiness]
```

1. El cliente envía `POST /api/v1/chat/stream` con `pregunta`, `conversacionId`, `archivo` opcional e `historial` opcional.
2. `AsistenteChatService` arma un `Flux.defer` en `boundedElastic`: siembra memoria si hace falta, emite `estado`, y suscribe el stream del modelo.
3. `MessageChatMemoryAdvisor` y `RetrievalAugmentationAdvisor` enriquecen el turno (historial + fragmentos del RAG).
4. `ChatClient.stream()` habla con Ollama usando solo los fragmentos de normativa.
5. El stream publica eventos SSE (`estado`, `cita`, `token`). La observación `asistente.respuesta` registra el resultado.
6. El visor consulta catálogo y archivos por API reactiva; readiness falla si el índice vectorial está vacío o si Ollama no responde.

## Stack

| Capa | Tecnología |
| --- | --- |
| Backend | Java 17, Spring Boot 3.5.7, WebFlux |
| IA | Spring AI 1.1.8 + Ollama (`llama3.2`, embeddings `embeddinggemma`) |
| Datos | PostgreSQL, R2DBC (índice de normativa), JDBC (pgvector y memoria de chat) |
| Vector store | pgvector (cosine, HNSW, 768 dimensiones) |
| Observabilidad | Spring Boot Actuator, Micrometer, Prometheus |
| Frontend | Angular 21 (SPA servida desde `src/main/resources/static`) |

Puertos: aplicación `8080`, Actuator `8081`, Ollama `11434`, Postgres `5433`.

## Cobertura de las tres tecnologías

### Spring AI

- `MessageWindowChatMemory` sobre repositorio JDBC (ventana de 20 mensajes).
- `RetrievalAugmentationAdvisor` con `BuscadorHibrido`: combina embeddings y BM25 en español con Reciprocal Rank Fusion, descarta fragmentos repetidos y trae por número los artículos que nombra la pregunta (`topK` 6, umbral 0.4; la búsqueda del visor usa umbral 0.35). Si ningún fragmento alcanza el umbral, la pregunta se considera ajena a la normativa y no llega al modelo. Un post-procesador antepone `archivo` y `page_number` al fragmento.
- Filtro por ley en la petición con `VectorStoreDocumentRetriever.FILTER_EXPRESSION`.
- `DocumentRetriever` que captura los documentos del turno para emitir citas SSE.
- Agente con herramientas (`@Tool`): `listar_normativas`, `buscar_en_normativa` (opcionalmente dentro de un archivo) y `obtener_articulo` (texto completo de un artículo por número). El modelo decide cuándo llamarlas; se desactivan con `ASISTENTE_HERRAMIENTAS=false` si el modelo de Ollama no soporta tool calling.
- ChatClient de chat con advisors separado de la ingesta. El perfil `ingest` transcribe PDF escaneados e imágenes con el modelo de visión de `OLLAMA_VISION_MODEL` (por ejemplo `glm-ocr`), página por página y sin límite de páginas. Si la variable está vacía, esos archivos se omiten.

### Reactor / WebFlux

- Chat: `Flux.defer(...).subscribeOn(Schedulers.boundedElastic())`, `timeout`, `doOnCancel`, `onErrorResume`.
- Eventos SSE: `estado`, `cita`, `token`.
- Visor: catálogo y fragmentos con `DatabaseClient` reactivo; búsqueda semántica sin `join()`.

### Actuator

- Probes de liveness/readiness.
- Readiness: `readinessState`, R2DBC, JDBC (`db`), `vectorIndex` y `ollama` (`/api/tags`).
- `InfoContributor` con modelos Ollama, URL y directorio de fuentes.
- Observación `asistente.respuesta` y métricas de normativa.

## Visor y chat (Angular)

- Rutas `/normativa` y `/normativa/ver`.
- Visor del documento original (PDF/imagen).
- Compositor con filtro opcional por ley, citas y estados del stream.

## API principal

| Método | Ruta | Descripción |
| --- | --- | --- |
| `POST` | `/api/v1/chat/stream` | Stream SSE del asistente |
| `GET` | `/api/v1/normativa` | Catálogo de documentos indexados |
| `GET` | `/api/v1/normativa/fragmentos?archivo=` | Fragmentos de una ley |
| `GET` | `/api/v1/normativa/archivo?archivo=` | PDF o imagen original |
| `GET` | `/api/v1/normativa/buscar?q=&archivo=` | Búsqueda semántica |

## Arranque rápido

1. Copia `.env.example` como `.env` y completa `POSTGRES_PASSWORD`, `DB_PASSWORD` y, si quieres, los modelos Ollama.
2. Levanta el stack (Postgres + Ollama + app Spring Boot):

```bash
docker compose up -d --build
```

El `Dockerfile` es multietapa: compila el frontend Angular, lo embebe en el JAR con Maven y ejecuta el resultado sobre una imagen solo JRE. No hace falta compilar nada antes en el equipo. Compose levanta Postgres y Ollama, descarga `llama3.2` + `embeddinggemma` (`ollama-init`) y arranca el backend en `8080` (Actuator en `8081`). La carpeta `./Fuentes` se monta en el contenedor. Si necesitas visión en la ingesta, define `OLLAMA_VISION_MODEL=glm-ocr` y vuelve a ejecutar el init.

3. **Reindexar normativa** (desde cero, por ejemplo al cambiar el modelo de embeddings):

```bash
docker exec -e PGPASSWORD=$POSTGRES_PASSWORD asistente-bi-postgres \
  psql -U bi_admin -d seguridad_social -c "TRUNCATE vector_store;"

docker compose --profile ingest run --rm app-ingest
```

4. Alternativa local (sin contenedor de app):

```bash
docker compose up -d postgres ollama ollama-init
mvn spring-boot:run
```

5. Frontend en desarrollo (proxy a `8080`):

```bash
cd frontend && npm start
```

En Docker la SPA va embebida en el JAR (`http://localhost:8080`). La carpeta `src/main/resources/static` no se versiona; para servir la SPA desde `mvn spring-boot:run`, compílala y cópiala antes:

```bash
cd frontend && npm ci && npm run build && cd ..
mkdir -p src/main/resources/static
cp -r frontend/dist/asistente-ui/browser/. src/main/resources/static/
```

### Memoria de chat

La tabla `SPRING_AI_CHAT_MEMORY` debe existir. En bases nuevas sale de `docker/postgres/init/03-chat-memory.sql`. En una base ya creada:

```bash
docker exec -i -e PGPASSWORD=$POSTGRES_PASSWORD asistente-bi-postgres \
  psql -U bi_admin -d seguridad_social < src/main/resources/db/chat-memory-postgresql.sql
```

## Evaluación del RAG

`src/main/resources/evaluacion/preguntas.json` tiene 26 preguntas con el archivo y el artículo donde está la respuesta. El perfil `evaluacion` las lanza contra el índice (solo embeddings, sin el modelo de chat) y muestra, para cada combinación de `topK` y umbral, el porcentaje de preguntas con al menos un fragmento correcto y cuántos fragmentos llegarían al modelo:

```bash
docker compose --profile evaluacion run --rm app-evaluacion
```

Con el resultado, fija `ASISTENTE_RAG_TOP_K` y `ASISTENTE_RAG_UMBRAL` en `.env`. Añade preguntas al JSON cuando encuentres respuestas malas en el chat.

## Seguridad

- La API (`/api/**`) y la SPA quedan abiertas, pensadas para una red interna.
- En Actuator (puerto `8081`), `health` e `info` son públicos. `metrics`, `prometheus` y el detalle de cada componente de `health` piden autenticación básica con `ACTUATOR_USER` / `ACTUATOR_PASSWORD`:

```bash
curl -u actuator:$ACTUATOR_PASSWORD http://localhost:8081/actuator/prometheus
```

## Pruebas

```bash
mvn test
```

- Integración con Testcontainers (`AplicacionIntegracionTest`): arranca la aplicación contra un Postgres con pgvector real y comprueba la API, la SPA y la seguridad de Actuator. Necesita Docker; sin Docker se omite.
- `StepVerifier` del stream SSE.
- Rutas de normativa seguras.
- Health del índice vectorial.
