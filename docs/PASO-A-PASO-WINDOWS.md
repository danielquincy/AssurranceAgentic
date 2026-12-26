# Paso a paso para probar la aplicación en Windows

Recorrido completo, desde cero, para probar el asistente en un PC con Windows usando PowerShell. Cada paso indica qué ejecutar y qué deberías ver. Si un resultado no coincide, para ahí y revisa la sección **Si algo falla** del final. Para el detalle técnico de cada proceso, consulta [PRUEBAS.md](PRUEBAS.md).

Tiempo estimado: 1 a 2 horas la primera vez, sobre todo por la descarga de modelos y la ingesta.

---

## Paso 1. Comprobar los requisitos

| Necesitas | Cómo comprobarlo | Resultado esperado |
| --- | --- | --- |
| Docker Desktop con WSL 2, en ejecución | `docker version` | Aparecen las secciones `Client` y `Server` |
| Docker Compose v2 | `docker compose version` | `Docker Compose version v2.x` |
| Git | `git --version` | `git version 2.x` |
| 16 GB de RAM (mínimo 8) y unos 15 GB libres en disco | Administrador de tareas | Los modelos de Ollama ocupan de 6 a 10 GB |

En Docker Desktop, entra en **Settings > Resources** y asigna al menos 8 GB de memoria. Si usas WSL 2, ajusta el límite en `%UserProfile%\.wslconfig` si hace falta.

Para ejecutar `mvn test` (paso 13) necesitas además JDK 17 o superior y Maven. Es opcional.

## Paso 2. Descargar el código

```powershell
cd C:\Desarrollo
git clone https://github.com/danielquincy/AssurranceAgentic.git
cd AssurranceAgentic
git log --oneline -1
```

**Esperado:** el último commit es el de esta guía o uno posterior. La rama por defecto ya es `claude/project-thread-hyvyyd`.

> Usa una carpeta nueva y no la antigua `SpringActuator`. Esa carpeta no está versionada y tiene un JAR viejo en `target/`.

## Paso 3. Configurar el `.env`

En este paso hay dos partes distintas. **No mezcles su contenido:** el `.env` solo admite líneas `NOMBRE=valor`, sin comandos.

**3.1. En la terminal de PowerShell**, crea el archivo y ábrelo:

```powershell
Copy-Item .env.example .env
notepad .env
```

**3.2. Dentro del Bloc de notas (archivo `.env`)**, completa estas líneas. Ya existen en el archivo; solo cambia el valor después del `=`:

```ini
POSTGRES_PASSWORD=una-clave-admin
DB_PASSWORD=una-clave-lectura
ACTUATOR_PASSWORD=una-clave-monitoreo
OLLAMA_VISION_MODEL=glm-ocr
```

Reglas del `.env`: una variable por línea, sin espacios alrededor del `=` y sin comillas. Las líneas que empiezan con `#` son comentarios. Guarda y cierra el Bloc de notas.

**3.3. De vuelta en PowerShell (no en el `.env`)**, guarda la misma clave de Actuator en una variable de la sesión. La usarás en el paso 10:

```powershell
$clave = "una-clave-monitoreo"
docker compose config --quiet
```

**Esperado:** `docker compose config --quiet` termina sin mostrar nada. Si aparece `failed to read ... .env: line N`, abre el `.env` y corrige o borra esa línea.

> Si cierras PowerShell, vuelve a ejecutar `$clave = "..."` antes del paso 10.

### Usar la tarjeta NVIDIA (opcional, muy recomendable)

Con una tarjeta NVIDIA y el controlador 550 o superior, las respuestas pasan de minutos a segundos. En el `.env`, quita el `#` de esta línea:

```
COMPOSE_FILE=docker-compose.yml;docker-compose.gpu.yml
```

Después de cargar un modelo, `docker exec asistente-bi-ollama ollama ps` debe decir `100% GPU`. La primera consulta tras instalar puede tardar uno o dos minutos, porque CUDA prepara el modelo para la tarjeta.

## Paso 4. (Recomendado) Quitar el PDF duplicado

`Fuentes\Decretos\Ley_organica.pdf` y `Fuentes\Decretos\ley_personas_jubiladas.pdf` son el mismo archivo. Para que las citas no salgan repetidas, mueve uno fuera de `Fuentes`:

```powershell
Get-FileHash Fuentes\Decretos\Ley_organica.pdf, Fuentes\Decretos\ley_personas_jubiladas.pdf
Move-Item Fuentes\Decretos\ley_personas_jubiladas.pdf ..\ley_personas_jubiladas.pdf
```

**Esperado:** los dos hashes son iguales. Si decides mantener los dos archivos, la guía sigue valiendo igual.

## Paso 5. Construir la imagen

```powershell
docker compose build
```

**Esperado:** tarda de 3 a 8 minutos la primera vez (Node, Maven y JRE) y termina con `asistente-bi:local  Built`. No hace falta tener Java ni Node instalados.

## Paso 6. Levantar Postgres y Ollama, y descargar los modelos

```powershell
docker compose up -d postgres ollama
docker compose up ollama-init
docker exec asistente-bi-ollama ollama list
```

**Esperado:**
- `ollama-init` termina con `Modelos Ollama preparados.`
- `ollama list` muestra `llama3.2`, `embeddinggemma` y `glm-ocr`.

La descarga puede tardar de 10 a 30 minutos según tu conexión.

## Paso 7. Cargar la normativa (ingesta)

```powershell
docker compose --profile ingest run --rm app-ingest
```

**Esperado en el log, en este orden:**
1. `Modelo de vision para transcripciones: glm-ocr`
2. Varios `...: troceado por articulos` y `Indexado ... en N fragmentos`
3. `Transcribiendo Decretos/decreto_pension_reducida.pdf pagina 1/N`, hasta la última página
4. `Transcribiendo imagen Decretos/Relativo_a_la_Pensión-de_Vejez_Reducida.jpg`
5. `Ingesta terminada`

Con CPU, las páginas escaneadas pueden tardar de 30 a 90 segundos cada una. Es normal.

**Comprobar el índice:**

```powershell
@"
SELECT metadata->>'archivo' AS archivo, COUNT(*) AS fragmentos,
       COUNT(metadata->>'articulo') AS con_articulo,
       BOOL_OR((metadata->>'transcripcion')::boolean) AS transcrito
FROM vector_store GROUP BY 1 ORDER BY 1;
"@ | docker exec -i asistente-bi-postgres psql -U bi_admin -d seguridad_social
```

**Esperado:** 13 o 14 archivos. `Ley_No_733_General_de_Seguros.pdf` tiene unos 214 fragmentos, casi todos con artículo, y los escaneados aparecen con `transcrito = t`.

## Paso 8. Comprobar el reindexado incremental

```powershell
docker compose --profile ingest run --rm app-ingest
```

**Esperado:** todos los archivos aparecen como `Ya indexado y sin cambios` y termina en segundos. Si en el paso 4 moviste el duplicado, también verás `... ya no esta en las fuentes: N fragmentos borrados`.

## Paso 9. Evaluar la búsqueda (RAG)

```powershell
docker compose --profile evaluacion run --rm app-evaluacion
```

**Esperado:**
- Una lista de 26 preguntas marcadas `OK` o `NO`, con su posición.
- Una tabla de acierto por `topK` y umbral.

Elige la celda con más acierto y menos fragmentos. Lo ideal es un acierto del 80 % o más con un `topK` entre 4 y 8. Ponla en `.env`, por ejemplo:

```
ASISTENTE_RAG_TOP_K=6
ASISTENTE_RAG_UMBRAL=0.4
```

## Paso 10. Arrancar la aplicación y revisar Actuator

```powershell
docker compose up -d app
docker compose ps
```

Espera hasta que `asistente-bi-app` aparezca como `healthy` (de 1 a 2 minutos). Después ejecuta cada línea:

```powershell
curl.exe -s http://localhost:8081/actuator/health/liveness
curl.exe -s http://localhost:8081/actuator/health/readiness
curl.exe -s -u "actuator:$clave" http://localhost:8081/actuator/health
curl.exe -s -o NUL -w "%{http_code}`n" http://localhost:8081/actuator/prometheus
curl.exe -s -u "actuator:$clave" http://localhost:8081/actuator/prometheus | Select-String "asistente_normativa"
curl.exe -s http://localhost:8081/actuator/info
curl.exe -s http://localhost:8080/api/v1/normativa
```

**Esperado, línea por línea:**
1. `{"status":"UP"}`
2. `{"status":"UP"}`. Si sale `DOWN`, el índice está vacío o Ollama no responde.
3. El detalle con `vectorIndex` (documentos y fragmentos) y `ollama` (modelos), todo en `UP`.
4. `401`, porque las métricas sin usuario están protegidas.
5. `asistente_normativa_documentos` y `asistente_normativa_fragmentos`, con valores mayores que 0.
6. El modelo, el embedding y la carpeta de fuentes.
7. La lista de leyes indexadas.

> En PowerShell escribe siempre `curl.exe`, no `curl`, porque `curl` es un alias de `Invoke-WebRequest`.

## Paso 11. Probar el chat en el navegador

Abre **http://localhost:8080** y haz estas preguntas, cada una en una conversación nueva:

| # | Pregunta | Qué debes ver |
| --- | --- | --- |
| 1 | ¿Cuál es la edad mínima de retiro para la pensión de vejez? | Respuesta basada en el Arto. 48 de la Ley Orgánica. Debajo, citas del tipo `Ley_organica.pdf · pág. N · art. 48` |
| 2 | Pulsa una cita | Se abre el visor con el PDF original |
| 3 | ¿Qué beneficios tienen los jubilados en la tarifa eléctrica? | Cita a `Beneficios_personas_jubiladas.pdf`, art. 6 |
| 4 | ¿Qué es la pensión de vejez reducida? | Usa el texto transcrito del decreto escaneado o de la imagen |
| 5 | ¿Cómo se prepara un pastel de chocolate? | Dice que no encontró normativa suficiente, sin inventar nada |

**Memoria:** en la conversación de la pregunta 1 escribe «¿y qué requisitos de cotización hay?». Debe entender que sigues hablando de la pensión de vejez (Arto. 49).

**Filtro por ley:** en el compositor, elige `Reglamento_General.pdf` y pregunta por la edad de retiro. Las citas solo deben venir del Reglamento.

**Por consola (opcional):**

```powershell
'{"pregunta":"¿Qué grados de invalidez existen?","conversacionId":"11111111-1111-1111-1111-111111111111"}' |
  Set-Content -Encoding utf8NoBOM pregunta.json
curl.exe -N -X POST http://localhost:8080/api/v1/chat/stream -H "Content-Type: application/json" --data-binary "@pregunta.json"
```

**Esperado:** primero `event:estado`, luego varios `event:cita` y después muchos `event:token`. En Windows PowerShell 5.1, usa `-Encoding utf8` en lugar de `utf8NoBOM`.

## Paso 12. Probar el agente (herramientas)

En otra ventana de PowerShell, deja abierto el log:

```powershell
docker logs -f asistente-bi-app | Select-String "Herramienta"
```

En el chat, pregunta:

| Pregunta | Línea esperada en el log |
| --- | --- |
| ¿Qué leyes tienes disponibles? | `Herramienta listar_normativas` |
| Dame el texto completo del artículo 57 de la Ley Orgánica | `Herramienta obtener_articulo: archivo='Ley_organica' numero='57'` |
| Busca en el Reglamento General qué pasa con los asegurados cesantes | `Herramienta buscar_en_normativa: ... archivo='Reglamento_General'` |

Si no aparece ninguna línea, o el chat responde «No pude generar una respuesta válida...», el modelo no está usando bien las herramientas. Prueba con `OLLAMA_CHAT_MODEL=qwen2.5:7b` en `.env`, después ejecuta `docker compose up ollama-init` y `docker compose up -d app`.

## Paso 13. Errores controlados

| Prueba | Comando o acción | Esperado |
| --- | --- | --- |
| Ollama caído | `docker stop asistente-bi-ollama` y pregunta algo en el chat | «No pude conectar con el modelo de lenguaje (Ollama)...». Readiness pasa a `DOWN` |
| Volver a la normalidad | `docker start asistente-bi-ollama` | En 1 minuto, readiness vuelve a `UP` |
| Ruta maliciosa | `curl.exe -s -o NUL -w "%{http_code}" "http://localhost:8080/api/v1/normativa/archivo?archivo=../../etc/passwd"` | `404` |

## Paso 14. (Opcional) Pruebas automáticas

Con JDK 17 o superior y Maven instalados, y con Docker Desktop en marcha:

```powershell
mvn test
```

**Esperado:** `BUILD SUCCESS`, 42 pruebas, incluidas las 8 de integración (`AplicacionIntegracionTest`), que levantan su propio Postgres con Testcontainers.

## Paso 15. Apagar

```powershell
docker compose down
```

Los datos (índice y modelos) se conservan en los volúmenes. Para borrarlo todo y empezar de cero: `docker compose down -v`.

---

## Si algo falla

| Síntoma | Causa probable | Solución |
| --- | --- | --- |
| `ollama-init` o `postgres` fallan con `\r: not found` o `bad interpreter` | Los `.sh` se descargaron con finales de línea de Windows | Vuelve a clonar. El repositorio ya fuerza LF en los `.sh` con `.gitattributes`. También puedes ejecutar `git rm --cached -r . ; git reset --hard` |
| `failed to read ... .env: line N: unexpected character` | Hay un comando o un texto que no es `NOMBRE=valor` en esa línea del `.env` | Borra o corrige esa línea. Los comandos como `$clave = ...` van en PowerShell, no en el `.env` |
| `password authentication failed` | Cambiaste las claves del `.env` después de crear el volumen | `docker compose down -v` y repite desde el paso 6 (se pierde el índice) |
| La ingesta dice `Se omite ... requiere modelo de vision` | `OLLAMA_VISION_MODEL` está vacío | Revisa el `.env` y repite los pasos 6 y 7 |
| El chat tarda mucho o da timeout | CPU lenta o poca RAM para el modelo | Dale más memoria a Docker o usa un modelo más pequeño |
| Readiness en `DOWN` | Índice vacío u Ollama apagado | Mira el detalle con usuario (paso 10, línea 3) |
| No aparecen citas | Índice viejo o vacío | Repite el paso 7 y revisa que haya fragmentos |
| Al arrancar sale `Clave temporal para 'actuator'` | Falta `ACTUATOR_PASSWORD` | Defínela en `.env` y ejecuta `docker compose up -d app` |
