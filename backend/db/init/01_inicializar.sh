#!/bin/bash
# Lo ejecuta la imagen oficial de MariaDB UNA sola vez: al crear el contenedor "db" con el volumen vacío.
# Crea la base desde schema.sql y el usuario de la API/worker con permisos mínimos (sin DROP ni ALTER).
# Las variables llegan desde el .env a través de docker-compose.yml.
set -euo pipefail

: "${DB_NAME:?}" "${DB_USER:?}" "${DB_PASSWORD:?}" "${MARIADB_ROOT_PASSWORD:?}"
sql() { mariadb --protocol=socket -uroot -p"$MARIADB_ROOT_PASSWORD" "$@"; }

echo "[peaje] Creando la base ${DB_NAME} desde schema.sql"
# Se quitan las líneas CREATE USER/GRANT de ejemplo del final de schema.sql: el usuario se crea abajo.
sed -e '/^CREATE USER/d' -e '/^GRANT/d' -e '/^FLUSH/d' -e "s/peaje_iot/${DB_NAME}/g" /schema/schema.sql | sql

echo "[peaje] Creando el usuario ${DB_USER} (SELECT, INSERT, UPDATE, DELETE)"
for host in localhost 127.0.0.1 ::1; do
  sql -e "CREATE USER IF NOT EXISTS '${DB_USER}'@'${host}' IDENTIFIED BY '${DB_PASSWORD}';
          GRANT SELECT, INSERT, UPDATE, DELETE ON \`${DB_NAME}\`.* TO '${DB_USER}'@'${host}';"
done
sql -e "FLUSH PRIVILEGES;"
echo "[peaje] Base lista"
