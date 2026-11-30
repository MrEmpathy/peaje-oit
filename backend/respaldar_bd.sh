#!/usr/bin/env bash
# Respaldo completo de la base (estructura + datos) en backend/respaldos/peaje_AAAAMMDD_HHMMSS.sql.gz
#   sudo bash respaldar_bd.sh
# Para respaldos diarios automáticos (03:00), agrega con "sudo crontab -e":
#   0 3 * * * bash /ruta/al/proyecto/backend/respaldar_bd.sh >/dev/null 2>&1
set -euo pipefail
cd "$(dirname "$(readlink -f "$0")")"
mkdir -p respaldos
chmod 700 respaldos
ARCHIVO="respaldos/peaje_$(date +%Y%m%d_%H%M%S).sql.gz"
docker compose exec -T db sh -c \
  'mariadb-dump -uroot -p"$MARIADB_ROOT_PASSWORD" --single-transaction --routines --triggers "$DB_NAME"' \
  | gzip > "$ARCHIVO"
chmod 600 "$ARCHIVO"
echo "Respaldo creado: $(pwd)/$ARCHIVO ($(du -h "$ARCHIVO" | cut -f1))"
# Conserva los 14 respaldos más recientes
ls -1t respaldos/peaje_*.sql.gz 2>/dev/null | tail -n +15 | xargs -r rm -f
