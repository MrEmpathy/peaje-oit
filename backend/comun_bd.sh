#!/usr/bin/env bash
# Funciones compartidas por instalar_servidor.sh y actualizar.sh (se cargan con "source").
# Requieren estar en la carpeta backend/ y que el contenedor "db" esté corriendo.

# Valor de una variable del .env
valor() { grep -E "^$1=" .env | head -1 | cut -d= -f2- || true; }

# Ejecuta SQL (de un archivo o de la entrada estándar) como root dentro del contenedor de la base
sql_bd() { docker compose exec -T db sh -c 'mariadb -uroot -p"$MARIADB_ROOT_PASSWORD" "$DB_NAME"'; }

# Aplica todas las migraciones. Son idempotentes: agregan lo que falte y no borran datos.
migrar_bd() {
  for m in db/migracion_admin.sql db/migracion_seguridad.sql db/migracion_recargas.sql; do
    sql_bd < "$m"
    echo "   OK: $m"
  done
}

# Cada garita con usuario MQTT (MQTT_DISPOSITIVOS del .env) debe existir en la base. Las que faltan se crean
# con las tarifas de garita_norte (se ajustan después en el panel, "Garitas y tarifas").
sincronizar_garitas() {
  local pares par g nombre
  IFS=',' read -ra pares <<< "$(valor MQTT_DISPOSITIVOS)"
  for par in "${pares[@]}"; do
    g=$(echo "${par%%:*}" | tr -d ' ')
    [[ "$g" =~ ^[a-z0-9_]{3,50}$ ]] || continue
    nombre=$(echo "$g" | sed -E 's/_/ /g; s/(^| )([a-z])/\1\u\2/g')
    sql_bd <<SQL
INSERT IGNORE INTO garitas (codigo, nombre) VALUES ('$g', '$nombre');
INSERT IGNORE INTO tarifas (garita_id, tipo_vehiculo_id, monto)
SELECT g.id, t.tipo_vehiculo_id, t.monto
FROM garitas g
JOIN garitas base ON base.codigo = 'garita_norte'
JOIN tarifas t ON t.garita_id = base.id
WHERE g.codigo = '$g';
SQL
    echo "   OK: garita $g"
  done
}
