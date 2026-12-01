# Peaje IoT – Backend

## Instalación en un servidor nuevo (plug and play)

Requisitos: un Linux (Ubuntu/Debian, Arch/CachyOS, Fedora…) con acceso a internet y `git`. Nada más:
el instalador pone Docker y todo lo demás corre en contenedores.

```bash
git clone https://github.com/MrEmpathy/peaje-oit.git
cd peaje-oit
sudo bash backend/instalar_servidor.sh                       # una garita (garita_norte)
# sudo bash backend/instalar_servidor.sh garita_norte,garita_sur   # varias garitas
```

**Cada ejecución es una instalación limpia**: primero actualiza el código con `git pull` (si el instalador cambió, se
vuelve a ejecutar con la versión nueva; si no hay internet o hay cambios locales, avisa e instala la versión de la
carpeta; `sudo PEAJE_SIN_ACTUALIZAR=1 bash ...` omite este paso), crea un `.env` nuevo desde `.env.example` con claves aleatorias,
elimina los contenedores y **todos los datos** de una instalación anterior (base de datos y MQTT) y vuelve a
levantar todo. Al terminar muestra, y guarda en **`backend/datos_instalacion.txt`** (sólo legible por tu usuario):

- la **URL HTTPS** para la app y la documentación de la API, y cómo entrar al panel (sólo desde el servidor);
- las **IPs** del servidor;
- **dos usuarios de prueba** con contraseñas aleatorias: `admin@peaje.cl` (administrador) y `usuario@peaje.cl`
  (usuario con saldo de prueba $10.000);
- los datos de **Mosquitto**: IP y puerto del broker, usuario y clave MQTT de cada garita y del worker;
- las constantes para el **firmware del ESP32**;
- los datos de la **base de datos** (puerto, usuario de la API y root).

| Servicio | Contenedor | Función |
|---|---|---|
| `db` | `peaje_db` | MariaDB 11.4, sólo en `127.0.0.1`. Se crea sola desde `db/schema.sql` la primera vez (`db/init/`) |
| `mosquitto` | `peaje_mqtt` | Broker MQTT en el puerto 1883 (red local, para los ESP32), con usuario/clave y ACL |
| `api_fastapi` | `peaje_api` | API REST para la app Android y panel web de administración (sólo `127.0.0.1:8000`) |
| `worker_mqtt` | `peaje_worker` | Procesa las lecturas de los ESP32 y cobra |
| `tunel` | `peaje_tunel` | Cloudflare Quick Tunnel: publica la API de la app por **HTTPS** en `https://<palabras>.trycloudflare.com` (el panel no) |

Todos usan `network_mode: host` y `restart: always`: arrancan solos al encender el servidor.

### Scripts

| Script | Para qué |
|---|---|
| `sudo bash instalar_servidor.sh [garitas]` | Instalación limpia completa (**borra los datos anteriores**). Guarda el resumen en `datos_instalacion.txt` |
| `./url_tunel.sh` | URL HTTPS actual de la API. **Cambia cada vez que se reinicia el túnel o el servidor** |
| `sudo bash hacer_admin.sh correo [--quitar]` | Da o quita el rol de administrador del panel |
| `sudo bash respaldar_bd.sh` | Respaldo comprimido de la base en `respaldos/` (guarda los 14 más recientes) |
| `sudo bash actualizar.sh` | Actualiza el código conservando los datos: respaldo + `git pull` + reconstruir + migraciones |
| `./live_log.sh` | Registros en vivo de todos los servicios |

> `.env` y `datos_instalacion.txt` **no están en el repositorio** (tienen las claves): los crea el instalador.

## Seguridad de la autenticación

| Medida | Cómo funciona |
|---|---|
| Contraseña segura | 8 a 72 caracteres con mayúscula, minúscula, número y símbolo, sin contener el correo (`seguridad.py`, igual en la app). Se guarda sólo el hash **bcrypt** con salt |
| Bloqueo por intentos | 3 contraseñas incorrectas seguidas bloquean la cuenta (`423`). El contador está en la base (`usuarios.intentos_fallidos`, `bloqueado_en`): no se reinicia reinstalando la app. **No vence solo**: lo quita un administrador en el panel |
| Recuperación | El administrador pulsa *Restablecer contraseña*: se genera una contraseña temporal (se muestra una sola vez, no queda en la auditoría), se desbloquea la cuenta y se cierran sus sesiones. Con ella el usuario sólo puede llamar a `PUT /usuario/password` (todo lo demás responde `403`) |
| Cambio de contraseña | `PUT /usuario/password` pide la actual; invalida todas las sesiones anteriores (`token_version`) y devuelve un token nuevo |
| Cierre de sesión real | `POST /logout` guarda el `jti` del JWT en `tokens_revocados`: aunque alguien haya copiado el token, deja de servir |
| JWT | Firmado HS256, expira en `JWT_EXPIRATION_HOURS` (24 h) — 8 h para administradores. Se valida contra la base en cada petición |
| Cifrado en tránsito | La API sólo escucha en `127.0.0.1`; desde fuera se llega por el túnel HTTPS de Cloudflare (TLS). HTTP plano redirige a HTTPS y se envía `Strict-Transport-Security` |
| Datos en el teléfono | El JWT se guarda con `EncryptedSharedPreferences` (AES-256-GCM, clave en el Android Keystore); `allowBackup="false"` |

### Pruebas

```bash
pip install -r requirements.txt -r requirements-dev.txt
python -m pytest tests -v                                   # reglas de contraseña (sin base de datos)
PEAJE_TEST_DB=1 DB_USER=... DB_PASSWORD=... python -m pytest tests -v   # + 10 pruebas de la API con una base de PRUEBA
```

## Tarifas por tipo de vehículo

Cada usuario registra **una patente y un tipo de vehículo** (`MOTO`, `AUTO`, `CAMIONETA`, `BUS`, `CAMION`).
El monto se toma de la tabla `tarifas` según **garita + tipo de vehículo**. Si falta esa combinación,
el paso se deniega con estado `TARIFA_NO_DEFINIDA`.

```sql
-- Cambiar un monto
UPDATE tarifas t JOIN garitas g ON g.id = t.garita_id JOIN tipos_vehiculo tv ON tv.id = t.tipo_vehiculo_id
SET t.monto = 1000 WHERE g.codigo = 'garita_norte' AND tv.codigo = 'AUTO';

-- Nueva garita con sus tarifas
INSERT INTO garitas (codigo, nombre) VALUES ('garita_sur', 'Garita Sur');
INSERT INTO tarifas (garita_id, tipo_vehiculo_id, monto)
SELECT g.id, tv.id, 900 FROM garitas g CROSS JOIN tipos_vehiculo tv WHERE g.codigo = 'garita_sur';
```

## Métodos de cobro

| | Opción 1: Token HCE | Opción 2: UID |
|---|---|---|
| Lector | PN532 (ISO 14443-4 / APDU) | RC522 o PN532 |
| Qué se lee | Token firmado de un solo uso entregado por la app | UID de tarjeta física o UID virtual |
| Topic | `peaje/<garita>/<carril>/token` | `peaje/<garita>/<carril>/lectura` |
| Seguridad | Alta (firma HMAC, expira, no reutilizable) | Baja (un UID se puede copiar) |

La opción 2 se puede desactivar con `PERMITIR_COBRO_UID=false`.

> Un teléfono Android en modo HCE **no** expone un UID fijo (cambia en cada acercamiento),
> por eso con el RC522 el teléfono no sirve como credencial: usa tarjetas físicas vinculadas.

## Protocolo MQTT (ESP32)

Usuario MQTT del ESP32 = **código de la garita** (ver `MQTT_DISPOSITIVOS` en `.env`).
Cada ESP32 sólo puede publicar y leer los topics de su propia garita.

**Publica** en `peaje/<garita>/<carril>/lectura` (o `/token`), QoS 1:

```text
A1B2C3D4                                   <- texto plano (compatible con el firmware actual)
{"id":"17","uid":"A1B2C3D4"}               <- JSON (recomendado)
{"id":"18","token":"01000000..."}          <- JSON, token HCE (66 caracteres hex)
```

**Se suscribe** a `peaje/<garita>/<carril>/orden`. La respuesta usa el mismo formato que la petición:

```text
ABRIR | DENEGAR
{"id":"17","orden":"ABRIR","estado":"APROBADO","saldo":4100.0,"tarifa":900.0,"patente":"BCDF12","tipo_vehiculo":"AUTO"}
```

`estado` puede ser: `APROBADO`, `LECTURA_DUPLICADA` (abre sin cobrar), `SALDO_INSUFICIENTE`,
`USUARIO_NO_ENCONTRADO`, `CREDENCIAL_INACTIVA`, `TRANSACCION_INVALIDA`, `METODO_DESHABILITADO`,
`TARIFA_NO_DEFINIDA`, `TOKEN_INVALIDO`, `TOKEN_EXPIRADO`, `TOKEN_REUTILIZADO`, `ERROR_SISTEMA`.

Recomendaciones para el firmware:
- Enviar el UID **con todos los bytes a 2 dígitos** (`0A`, no `A`); si no, no coincidirá con el registrado.
- Si no llega `orden` en ~3 s, no abrir (falla segura).
- No volver a enviar la misma tarjeta durante unos segundos.

## Token HCE (opción 1)

1. En la app el usuario toca la tarjeta de saldo ("Toca para pagar con NFC"). La app pide
   `POST /usuario/token-nfc` → `{"token": "<66 hex>", "valido_por_segundos": 300, ...}` y lo renueva sola antes de expirar.
2. Mientras esa pantalla está abierta, el `HostApduService` de la app responde al lector:

   | Lector → app | App → lector |
   |---|---|
   | `00 A4 04 00 07 F0 50 45 41 4A 45 01 00` (SELECT AID `F05045414A4501`) | 33 bytes del token + `90 00` |
   | mismo SELECT, pero el usuario no activó el pago | `69 85` |
   | otro AID | `6A 82` |

3. El ESP32 (firmware `peaje_pn532`) publica el token en hex en `.../token`. El worker valida firma, vigencia y que no se haya usado.
4. La app consulta `GET /usuario/historial` hasta ver la transacción nueva y muestra el resultado.
   Tras un cobro aprobado el token queda consumido: el siguiente pago usa uno nuevo.

Formato (33 bytes): `versión(1) | usuario_id(4) | expira_unix(4) | nonce(8) | HMAC-SHA256[:16]`.

## API REST

| Método | Ruta | Descripción |
|---|---|---|
| GET | `/tipos-vehiculo` | Lista de tipos para el selector del registro |
| GET | `/tarifas?garita=garita_norte` | Tarifas por garita y tipo (parámetro opcional) |
| POST | `/registro` | Crea usuario + UID virtual (límite 3/min por IP). Ver ejemplo abajo |
| POST | `/login` | Devuelve JWT (límite 5/min por IP). `401` dice cuántos intentos quedan; `423` = cuenta bloqueada |
| POST | `/logout` | Revoca el JWT actual |
| PUT | `/usuario/password` | `{"password_actual": "...", "password_nueva": "..."}` → token nuevo |
| GET | `/usuario/saldo` | Datos, vehículo y saldo |
| PUT | `/usuario/vehiculo` | Cambia patente / tipo `{"patente": "BCDF12", "tipo_vehiculo": "AUTO"}` |
| POST | `/usuario/recargar` | `{"monto": 5000}` (máx. `RECARGA_MAXIMA`) |
| GET | `/usuario/historial?limite=50&offset=0` | Pasos por peaje |
| GET | `/usuario/recargas` | Historial de recargas |
| POST | `/usuario/token-nfc` | Token HCE de un solo uso |
| GET | `/usuario/tarjetas` | Credenciales del usuario |
| POST | `/usuario/tarjetas` | Vincula tarjeta física `{"uid": "04A1B2C3D4E580", "alias": "Llavero"}` |
| DELETE | `/usuario/tarjetas/{id}` | Desvincula una tarjeta física |
| GET | `/salud` | Estado de la API y la BD |

Registro:

```json
POST /registro
{"nombre": "Ana", "apellido": "Paz", "correo": "ana@mail.cl", "password": "Clave#2024",
 "patente": "BC-DF-12", "tipo_vehiculo": "AUTO"}
```

La patente se guarda normalizada (`BCDF12`): 5 a 8 letras y números, con al menos una letra y un número,
y no puede repetirse entre cuentas. Las respuestas de usuario incluyen `patente`, `tipo_vehiculo`
y `tipo_vehiculo_nombre`.

Para vincular una tarjeta física, la app puede leer su UID con el propio NFC del teléfono
(`Tag.getId()` en modo lector) y enviarlo a `POST /usuario/tarjetas`.

## Panel web de administración

Página web servida por la misma API, **sólo accesible desde el propio servidor**:

- en el servidor: **`http://localhost:8000/panel/`**
- desde otro equipo, con un túnel SSH: `ssh -L 8000:127.0.0.1:8000 usuario@<ip-del-servidor>` y abrir
  `http://localhost:8000/panel/` en ese equipo

Por el túnel de Cloudflare, `/panel` y `/admin` responden `404` (se reconoce por las cabeceras `CF-Ray` /
`CF-Connecting-IP` que Cloudflare agrega siempre). Para publicarlo igual: `PANEL_SOLO_LOCAL=false` en el `.env`. Solo entran
cuentas con rol `ADMIN`.

| Sección | Qué permite |
|---|---|
| Resumen | Recaudación y pasos del día, recaudación de los últimos 7 días, rechazos por motivo, actividad por garita (se actualiza cada 20 s) |
| Pasos por la barrera | Todas las lecturas, con filtros por garita, resultado, fechas y búsqueda por patente, correo o nombre |
| Usuarios | Buscar usuarios, ver su detalle, **ajustar saldo** (con motivo), activar o desactivar la cuenta, **bloquear tarjetas** perdidas, **desbloquear** cuentas bloqueadas por intentos fallidos y **restablecer la contraseña** (contraseña temporal) |
| Garitas y tarifas | Crear, renombrar y desactivar garitas; definir o quitar la tarifa de cada tipo de vehículo |
| Abrir barrera | Apertura manual (falla del lector, emergencia). Envía `ABRIR` por MQTT; no cobra |
| Auditoría | Quién hizo cada cambio, cuándo y desde qué IP |

### Dar acceso al panel

El instalador ya crea `admin@peaje.cl` como administrador. Para dar el rol a otra cuenta registrada desde la app: `sudo bash hacer_admin.sh tu_correo@ejemplo.cl`
(`--quitar` para revocarlo; tiene efecto inmediato, incluso sobre sesiones abiertas).
No existe ningún endpoint para hacerse administrador.

### Seguridad

- El rol se verifica en la base en **cada** petición a `/admin/*`; una cuenta desactivada o sin rol recibe 403.
- La sesión de administrador dura `ADMIN_JWT_HORAS` (8 h por defecto) y el token se guarda en `sessionStorage`
  (se borra al cerrar la pestaña).
- El panel se sirve con `Content-Security-Policy` que solo permite archivos propios, `X-Frame-Options: DENY`
  y `no-store` en las respuestas de `/admin`. Todo el contenido se inserta como texto (sin `innerHTML`).
- Los ajustes de saldo son transacciones atómicas (`FOR UPDATE`) y quedan en `ajustes_saldo`; el saldo
  nunca queda negativo. Saldo = recargas + ajustes − cobros aprobados.
- Cada cambio queda en `auditoria_admin` dentro de la misma transacción.
- El panel no es accesible desde internet (sólo localhost o túnel SSH). Además, las cuentas de administrador
  tienen bloqueo tras 3 intentos y contraseña segura obligatoria.

### Endpoints `/admin` (requieren JWT de una cuenta ADMIN)

| Método | Ruta | Descripción |
|---|---|---|
| GET | `/admin/sesion` | Datos del administrador |
| GET | `/admin/resumen` | Indicadores del día, serie de 7 días, rechazos, garitas, últimos pasos |
| GET | `/admin/transacciones?garita=&estado=&q=&desde=&hasta=&limite=&offset=` | Pasos con filtros (`estado=RECHAZADO` agrupa todos los rechazos) |
| GET | `/admin/usuarios?q=&limite=&offset=` | Lista de usuarios |
| GET | `/admin/usuarios/{id}` | Detalle, credenciales, pasos, recargas y ajustes |
| PUT | `/admin/usuarios/{id}/estado` | `{"activo": false}` |
| PUT | `/admin/usuarios/{id}/desbloquear` | Quita el bloqueo por intentos fallidos |
| POST | `/admin/usuarios/{id}/restablecer-password` | Devuelve `password_temporal` (una sola vez) |
| POST | `/admin/usuarios/{id}/ajuste-saldo` | `{"monto": -1500, "motivo": "Cobro duplicado"}` |
| PUT | `/admin/credenciales/{id}/estado` | `{"activa": false}` (bloquear tarjeta) |
| GET | `/admin/garitas` | Garitas con tarifas por tipo y carriles vistos |
| POST | `/admin/garitas` | `{"codigo": "garita_sur", "nombre": "Garita Sur"}` |
| PUT | `/admin/garitas/{id}` | `{"nombre": "...", "activa": true}` |
| PUT | `/admin/tarifas` | `{"garita_id": 1, "tipo_vehiculo": "AUTO", "monto": 900}` (crea o actualiza) |
| DELETE | `/admin/tarifas/{garita_id}/{tipo}` | Quita la tarifa (ese tipo será rechazado) |
| POST | `/admin/barrera/abrir` | `{"garita_id": 1, "carril": "carril1", "motivo": "Lector sin conexión"}` |
| GET | `/admin/auditoria?limite=&offset=` | Registro de acciones |

Una garita nueva necesita además su usuario MQTT en `MQTT_DISPOSITIVOS` del `.env` (mismo código) y
reiniciar `mosquitto`.

