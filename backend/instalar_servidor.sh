#!/usr/bin/env bash
# =====================================================================
#  Peaje IoT - Instalación LIMPIA del servidor con un solo comando
#
#    sudo bash backend/instalar_servidor.sh                       # una garita: garita_norte
#    sudo bash backend/instalar_servidor.sh garita_norte,garita_sur
#
#  Cada ejecución deja el sistema como recién instalado:
#   0. Trae la última versión del código (git pull) y, si el instalador cambió, se vuelve a ejecutar
#      con la versión nueva. Para instalar sin actualizar:  sudo PEAJE_SIN_ACTUALIZAR=1 bash ...
#   1. Instala Docker y Docker Compose si faltan (Ubuntu/Debian, Arch/CachyOS, Fedora...)
#   2. Crea un backend/.env NUEVO desde .env.example, con claves aleatorias
#   3. Elimina los contenedores y datos de una instalación anterior (base y MQTT incluidos)
#   4. Construye y levanta todo en Docker: MariaDB, Mosquitto, API, worker y túnel HTTPS de Cloudflare
#   5. Crea dos usuarios de prueba (administrador y usuario) con contraseñas aleatorias
#   6. Muestra todos los datos para configurar la app, el panel y los ESP32
#  Todo lo que se muestra en pantalla queda también en backend/datos_instalacion.txt
# =====================================================================
set -euo pipefail
INSTALADOR="$(readlink -f "$0")"
cd "$(dirname "$INSTALADOR")"

if [[ $EUID -ne 0 ]]; then
  echo "Ejecuta con sudo:  sudo bash $0 [garitas]"; exit 1
fi
GARITAS="${1:-garita_norte}"
if ! [[ "$GARITAS" =~ ^[a-z0-9_]{3,50}(,[a-z0-9_]{3,50})*$ ]]; then
  echo "Garitas inválidas: usa códigos en minúsculas separados por coma (ej. garita_norte,garita_sur)"; exit 1
fi

# ---------------------------------------------------------------------
# 0. Código al día: una instalación limpia debe usar SIEMPRE la última versión del repositorio
#    (esquema de la base, migraciones, API, worker y panel). Sólo si la carpeta es un clon de git.
# git se ejecuta como el dueño del clon: como root, git rechaza un repositorio ajeno ("dubious ownership").
dueno=$(stat -c %U ..)
git_dueno() { if [[ "$dueno" == root ]]; then git -C .. "$@"; else sudo -u "$dueno" git -C .. "$@"; fi; }
if [[ -z "${PEAJE_SIN_ACTUALIZAR:-}" ]] && command -v git >/dev/null \
   && git_dueno rev-parse --is-inside-work-tree >/dev/null 2>&1; then
  echo "== 0/6 Actualizando el código (git pull) =="
  antes=$(git_dueno rev-parse HEAD)
  firma_instalador=$(sha256sum "$INSTALADOR")
  if git_dueno pull --ff-only 2>&1 | sed 's/^/   /'; [[ ${PIPESTATUS[0]} -eq 0 ]]; then
    despues=$(git_dueno rev-parse HEAD)
    if [[ "$antes" == "$despues" ]]; then
      echo "   Ya estaba en la última versión ($(git_dueno log -1 --format='%h %s'))"
    else
      echo "   Actualizado: ${antes:0:7} -> ${despues:0:7} ($(git_dueno log -1 --format='%s'))"
    fi
  else
    echo "   AVISO: no se pudo actualizar (sin internet o con cambios locales en el repositorio)."
    echo "   Se instala la versión que ya está en la carpeta: $(git_dueno log -1 --format='%h %s')"
  fi
  # Si el pull cambió este mismo instalador, se ejecuta la versión nueva desde el principio.
  if [[ "$(sha256sum "$INSTALADOR")" != "$firma_instalador" ]]; then
    echo "   El instalador cambió: se ejecuta la versión nueva"
    exec env PEAJE_SIN_ACTUALIZAR=1 bash "$INSTALADOR" "$@"
  fi
fi

# Todo lo que se muestra en pantalla se guarda también en el txt (sólo legible por su dueño: tiene claves).
SALIDA="$(pwd)/datos_instalacion.txt"
umask 077
: > "$SALIDA"
exec > >(tee -a "$SALIDA") 2>&1
umask 022

paso()      { echo; echo "== $* =="; }
# Sin "| head" al final: cortar la tubería haría fallar el script por SIGPIPE (set -o pipefail).
aleatorio() { local v; v=$(head -c 4096 /dev/urandom | LC_ALL=C tr -dc 'A-Za-z0-9'); echo "${v:0:${1:-32}}"; }
# Contraseña que cumple las reglas de la app: mayúscula, minúscula, número y símbolo
clave_usuario() { echo "$(aleatorio 4)-$(aleatorio 4)#$(( RANDOM % 90 + 10 ))Ka"; }
ocupado()   { ss -ltnH "( sport = :$1 )" 2>/dev/null | grep -q .; }
fijar() {  # fijar CLAVE VALOR: reemplaza la línea CLAVE=... del .env o la agrega al final
  if grep -qE "^$1=" .env; then sed -i "s|^$1=.*|$1=$2|" .env; else echo "$1=$2" >> .env; fi
}
source ./comun_bd.sh   # valor, sql_bd, migrar_bd, sincronizar_garitas

echo "Instalación del servidor Peaje IoT - $(date '+%Y-%m-%d %H:%M:%S') - $(hostname)"

# ---------------------------------------------------------------------
paso "1/6 Docker"
if ! command -v docker >/dev/null || ! docker compose version >/dev/null 2>&1; then
  if command -v apt-get >/dev/null; then
    export DEBIAN_FRONTEND=noninteractive
    apt-get update -qq
    apt-get install -y -qq ca-certificates curl iproute2 >/dev/null
    apt-get install -y -qq docker.io docker-compose-v2 docker-buildx >/dev/null 2>&1 \
      || apt-get install -y -qq docker.io docker-compose-v2 >/dev/null 2>&1 \
      || apt-get install -y -qq docker.io docker-compose-plugin >/dev/null 2>&1 \
      || curl -fsSL https://get.docker.com | sh
  elif command -v pacman >/dev/null; then
    pacman -S --needed --noconfirm docker docker-compose docker-buildx
  else
    curl -fsSL https://get.docker.com | sh
  fi
fi
# buildx evita el aviso "Compose is configured to build using Bake" (si falta, igual funciona)
if ! docker buildx version >/dev/null 2>&1 && command -v apt-get >/dev/null; then
  apt-get install -y -qq docker-buildx >/dev/null 2>&1 || true
fi
systemctl enable --now docker >/dev/null 2>&1 || service docker start || true
[[ -n "${SUDO_USER:-}" ]] && usermod -aG docker "$SUDO_USER" 2>/dev/null || true
docker compose version

# ---------------------------------------------------------------------
paso "2/6 Configuración nueva (backend/.env desde .env.example)"
cp .env.example .env
chmod 600 .env
DISPOSITIVOS=""
IFS=',' read -ra LISTA <<< "$GARITAS"
for g in "${LISTA[@]}"; do DISPOSITIVOS+="${DISPOSITIVOS:+,}$g:$(aleatorio 24)"; done
fijar DB_PASSWORD "$(aleatorio 32)"
fijar DB_ROOT_PASSWORD "$(aleatorio 32)"
fijar JWT_SECRET "$(aleatorio 64)"
fijar NFC_TOKEN_SECRET "$(aleatorio 64)"
fijar MQTT_WORKER_PASSWORD "$(aleatorio 32)"
fijar MQTT_DISPOSITIVOS "$DISPOSITIVOS"
echo "   .env creado con claves aleatorias nuevas."

# ---------------------------------------------------------------------
paso "3/6 Eliminando la instalación anterior (contenedores, base de datos y datos MQTT)"
docker compose down -v --remove-orphans 2>&1 | sed 's/^/   /' || true
# Por si quedaron contenedores con estos nombres de una instalación en otra carpeta
docker rm -f peaje_db peaje_mqtt peaje_api peaje_worker peaje_tunel >/dev/null 2>&1 || true
echo "   Listo: no quedan contenedores ni datos anteriores."

# Con todo detenido, revisa los puertos. Si el de la base está ocupado (ej. un MariaDB del sistema),
# la base de Docker usa el siguiente libre.
PUERTO_DB=3306
while ocupado "$PUERTO_DB"; do PUERTO_DB=$((PUERTO_DB + 1)); done
fijar DB_PORT "$PUERTO_DB"
[[ "$PUERTO_DB" == 3306 ]] || echo "   El puerto 3306 está en uso: la base de Docker usará el $PUERTO_DB."
for p in 1883 8000; do
  if ocupado "$p"; then
    echo "   ERROR: el puerto $p ya está en uso ($( [[ $p == 1883 ]] && echo MQTT || echo API )) por otro programa."
    echo "   Detenlo (ss -ltnp | grep :$p) y vuelve a ejecutar el instalador."
    exit 1
  fi
done

# ---------------------------------------------------------------------
paso "4/6 Construyendo y levantando los contenedores"
docker compose build -q
docker compose up -d --quiet-pull --remove-orphans 2>&1 | grep -vE "Pulling|Pulled|Waiting|Downloading|Extracting" \
  | sed 's/^/   /' || true
echo -n "   Esperando la base y la API"
for i in $(seq 1 90); do
  curl -sf -m 2 http://127.0.0.1:8000/salud >/dev/null 2>&1 && break
  echo -n "."; sleep 2
done
echo
curl -sf -m 3 http://127.0.0.1:8000/salud >/dev/null \
  || { echo "   ERROR: la API no responde. Revisa: docker compose logs db api_fastapi"; exit 1; }
echo "   OK: API respondiendo en 127.0.0.1:8000"
migrar_bd >/dev/null
sincronizar_garitas | sed 's/OK: garita/OK: garita creada en la base:/'

# ---------------------------------------------------------------------
paso "5/6 Usuarios de prueba"
ADMIN_CORREO="admin@peaje.cl";   ADMIN_CLAVE="$(clave_usuario)"
USER_CORREO="usuario@peaje.cl";  USER_CLAVE="$(clave_usuario)"
SALDO_PRUEBA=10000
registrar() {  # registrar nombre apellido correo clave patente
  local r
  r=$(curl -s -m 15 -o /dev/null -w '%{http_code}' -X POST http://127.0.0.1:8000/registro \
      -H 'Content-Type: application/json' \
      -d "{\"nombre\":\"$1\",\"apellido\":\"$2\",\"correo\":\"$3\",\"password\":\"$4\",\"patente\":\"$5\",\"tipo_vehiculo\":\"AUTO\"}")
  [[ "$r" == 201 ]] || { echo "   ERROR: no se pudo crear $3 (HTTP $r)"; exit 1; }
}
registrar "Admin" "Peaje" "$ADMIN_CORREO" "$ADMIN_CLAVE" "ADM001"
registrar "Usuario" "Prueba" "$USER_CORREO" "$USER_CLAVE" "USR001"
sql_bd <<SQL
UPDATE usuarios SET rol = 'ADMIN' WHERE correo = '$ADMIN_CORREO';
INSERT INTO recargas (usuario_id, monto, saldo_anterior, saldo_nuevo)
  SELECT id, $SALDO_PRUEBA, saldo, saldo + $SALDO_PRUEBA FROM usuarios WHERE correo = '$USER_CORREO';
UPDATE usuarios SET saldo = saldo + $SALDO_PRUEBA WHERE correo = '$USER_CORREO';
SQL
echo "   OK: $ADMIN_CORREO (administrador) y $USER_CORREO (usuario, saldo \$$SALDO_PRUEBA)"

# ---------------------------------------------------------------------
paso "6/6 Firewall y túnel HTTPS"
if command -v ufw >/dev/null && ufw status 2>/dev/null | grep -q "Status: active"; then
  ufw allow 1883/tcp >/dev/null && echo "   ufw: puerto 1883/tcp (MQTT) abierto"
elif command -v firewall-cmd >/dev/null && firewall-cmd --state >/dev/null 2>&1; then
  firewall-cmd --permanent --add-port=1883/tcp >/dev/null && firewall-cmd --reload >/dev/null \
    && echo "   firewalld: puerto 1883/tcp (MQTT) abierto"
else
  echo "   Sin firewall activo: nada que abrir."
fi
echo "   Esperando la URL del túnel de Cloudflare..."
URL=$(./url_tunel.sh 2>/dev/null | awk '/^API:/ {print $2}' || true)

# Interfaces reales (sin las redes internas de Docker ni de máquinas virtuales)
IPS=$(ip -4 -o addr show scope global 2>/dev/null | awk '{print $2 " " $4}' | cut -d/ -f1 \
      | grep -vE '^(docker|br-|veth|virbr|cni|flannel)' || true)
IP=$(echo "$IPS" | awk 'NR==1 {print $2}')
GARITA1=$(valor MQTT_DISPOSITIVOS | cut -d, -f1 | cut -d: -f1)

cat <<EOF

=====================================================================
 SERVIDOR PEAJE IoT INSTALADO - $(date '+%Y-%m-%d %H:%M:%S')
=====================================================================

 SERVIDOR
   Nombre:        $(hostname)
   IPs (red local):
$(echo "$IPS" | awk '{printf "     %-12s %s\n", $1, $2}')

 APP ANDROID (HTTPS, Cloudflare Quick Tunnel)
EOF
if [[ -n "$URL" ]]; then
cat <<EOF
   App -> login -> "Servidor":  $URL
   Documentación de la API:     ${URL}docs
EOF
else
  echo "   El túnel aún no entrega URL (Cloudflare puede limitar un momento). Consúltala con: ./url_tunel.sh"
fi
cat <<EOF
   La URL cambia cada vez que se reinicia el servidor o el contenedor del túnel: ./url_tunel.sh

 PANEL DE ADMINISTRACIÓN (no se publica por el túnel: sólo desde el servidor)
   En el servidor:         http://localhost:8000/panel/
   Desde otro equipo:      ssh -L 8000:127.0.0.1:8000 ${SUDO_USER:-usuario}@${IP:-<ip-del-servidor>}
                           y luego abrir http://localhost:8000/panel/ en ese equipo

 USUARIOS DE PRUEBA (contraseñas nuevas en cada instalación)
   Administrador (app y panel):  $ADMIN_CORREO  /  $ADMIN_CLAVE
   Usuario (saldo \$$SALDO_PRUEBA):        $USER_CORREO  /  $USER_CLAVE

 MQTT / MOSQUITTO (broker para los ESP32)
   Servidor (MQTT_SERVER):  ${IP:-<ip-del-servidor>}
   Puerto:                  1883 (sin TLS, sólo red local)
   Sin usuario anónimo: cada ESP32 entra con el usuario de su garita.
EOF
IFS=',' read -ra PARES <<< "$(valor MQTT_DISPOSITIVOS)"
for par in "${PARES[@]}"; do
  echo "   ESP32 garita:  GARITA_ID = ${par%%:*}   usuario MQTT = ${par%%:*}   clave MQTT = ${par#*:}"
done
cat <<EOF
   Worker (servidor):  usuario = $(valor MQTT_WORKER_USER)   clave = $(valor MQTT_WORKER_PASSWORD)
   Topics del ESP32:   publica peaje/<garita>/<carril>/lectura|token   se suscribe a peaje/<garita>/<carril>/orden

 FIRMWARE ESP32 (firmware/CONFIGURACION.md) - constantes del .ino
   WIFI_SSID / WIFI_PASSWORD:   la red Wi-Fi donde está el servidor
   MQTT_SERVER (mqtt_server):   ${IP:-<ip-del-servidor>}
   GARITA_ID:                   $GARITA1
   CARRIL_ID:                   carril1
   MQTT_PASSWORD:               $(valor MQTT_DISPOSITIVOS | cut -d, -f1 | cut -d: -f2-)

 BASE DE DATOS (MariaDB en Docker, sólo accesible desde el servidor)
   Host / puerto:   127.0.0.1 : $(valor DB_PORT)
   Base:            $(valor DB_NAME)
   Usuario API:     $(valor DB_USER)  /  $(valor DB_PASSWORD)
   root:            root  /  $(valor DB_ROOT_PASSWORD)
   Consola:         docker compose exec db mariadb -uroot -p $(valor DB_NAME)

 ARCHIVOS
   Configuración:   $(pwd)/.env  (JWT_SECRET y NFC_TOKEN_SECRET están ahí)
   Este resumen:    $SALIDA

 OPERACIÓN (desde $(pwd))
   ./url_tunel.sh                     URL HTTPS actual
   ./live_log.sh                      registros en vivo
   sudo bash hacer_admin.sh <correo>  dar rol de administrador
   sudo bash respaldar_bd.sh          respaldo de la base
   sudo bash instalar_servidor.sh     reinstalar desde cero (BORRA todos los datos)
=====================================================================
EOF

# El txt y el .env quedan a nombre de quien ejecutó sudo, y sólo él puede leerlos
if [[ -n "${SUDO_USER:-}" ]]; then chown "$SUDO_USER" "$SALIDA" .env 2>/dev/null || true; fi
chmod 600 "$SALIDA" .env
