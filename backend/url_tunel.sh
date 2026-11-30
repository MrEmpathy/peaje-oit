#!/usr/bin/env bash
# Muestra la URL HTTPS pública de la API (Cloudflare Quick Tunnel).
# Cópiala en la app (login -> Servidor) o compila con:  ./gradlew assembleDebug -Ppeaje.apiUrl=<URL>/
# La URL cambia cada vez que se reinicia el contenedor "tunel".
set -euo pipefail
cd "$(dirname "$0")"

for i in $(seq 1 90); do
  URL=$(docker compose logs tunel 2>/dev/null | grep -oE 'https://[a-z0-9-]+\.trycloudflare\.com' | tail -1 || true)
  if [[ -n "$URL" ]]; then
    echo "API:   $URL/"
    echo "(El panel no se publica por el túnel: http://localhost:8000/panel/ desde el servidor)"
    exit 0
  fi
  sleep 1
done
echo "El túnel todavía no entrega una URL. Revisa: docker compose logs tunel" >&2
exit 1
