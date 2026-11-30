#!/usr/bin/env bash
# Actualiza el servidor a la última versión del repositorio sin perder datos ni claves.
#   sudo bash actualizar.sh
set -euo pipefail
cd "$(dirname "$(readlink -f "$0")")"
source ./comun_bd.sh
[[ $EUID -eq 0 ]] || { echo "Ejecuta con sudo:  sudo bash $0"; exit 1; }

echo "== Respaldo previo =="
bash ./respaldar_bd.sh

echo "== Descargando cambios =="
DUENO=$(stat -c %U ..)
sudo -u "$DUENO" git -C .. pull --ff-only

echo "== Reconstruyendo contenedores =="
docker compose up -d --build --remove-orphans
for i in $(seq 1 60); do curl -sf -m 2 http://127.0.0.1:8000/salud >/dev/null && break; sleep 2; done

echo "== Migraciones y garitas =="
migrar_bd
sincronizar_garitas
./url_tunel.sh
