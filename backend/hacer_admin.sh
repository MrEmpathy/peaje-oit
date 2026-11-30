#!/usr/bin/env bash
# Da (o quita) el rol de administrador del panel a una cuenta ya registrada desde la app.
#   sudo bash hacer_admin.sh correo@ejemplo.cl
#   sudo bash hacer_admin.sh correo@ejemplo.cl --quitar
set -euo pipefail
cd "$(dirname "$(readlink -f "$0")")"
[[ $# -ge 1 ]] || { echo "Uso: sudo bash $0 correo@ejemplo.cl [--quitar]"; exit 1; }
docker compose exec -T api_fastapi python crear_admin.py "$@"
