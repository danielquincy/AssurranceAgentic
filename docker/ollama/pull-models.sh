#!/bin/sh
set -eu

export OLLAMA_HOST="${OLLAMA_HOST:-http://localhost:11434}"
CHAT_MODEL="${OLLAMA_CHAT_MODEL:-llama3.2}"
EMBED_MODEL="${OLLAMA_EMBED_MODEL:-nomic-embed-text}"
VISION_MODEL="${OLLAMA_VISION_MODEL:-}"

echo "Esperando a Ollama en ${OLLAMA_HOST}..."
i=0
while [ "$i" -lt 90 ]; do
  if ollama list >/dev/null 2>&1; then
    break
  fi
  i=$((i + 1))
  sleep 2
done

if ! ollama list >/dev/null 2>&1; then
  echo "Ollama no respondio a tiempo en ${OLLAMA_HOST}"
  exit 1
fi

pull_si_falta() {
  modelo="$1"
  if ollama list 2>/dev/null | awk 'NR>1 {print $1}' | grep -Eq "^${modelo}(:|$)"; then
    echo "Ya esta disponible: ${modelo}"
    return 0
  fi
  echo "Descargando ${modelo}"
  ollama pull "${modelo}"
}

pull_si_falta "${CHAT_MODEL}"
pull_si_falta "${EMBED_MODEL}"
if [ -n "${VISION_MODEL}" ]; then
  echo "Modelo de vision solicitado para ingest: ${VISION_MODEL}"
  pull_si_falta "${VISION_MODEL}"
fi
echo "Modelos Ollama preparados."
