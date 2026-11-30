"""Pruebas de integración de la autenticación contra una base MariaDB/MySQL real.

Usan la API completa (FastAPI TestClient) y una base de PRUEBA creada con db/schema.sql.
Se saltan si no se define PEAJE_TEST_DB=1. Ejemplo:

    mysql -u root -p < db/schema.sql            # en una base de pruebas, NUNCA la de producción
    PEAJE_TEST_DB=1 DB_USER=... DB_PASSWORD=... DB_NAME=peaje_iot python -m pytest tests -v
"""
import os
import secrets
import sys
from pathlib import Path

import pytest

if os.getenv("PEAJE_TEST_DB") != "1":
    pytest.skip("Define PEAJE_TEST_DB=1 y las variables DB_* para correr las pruebas con base de datos",
                allow_module_level=True)

os.environ.setdefault("JWT_SECRET", secrets.token_urlsafe(48))
os.environ.setdefault("NFC_TOKEN_SECRET", secrets.token_hex(32))
os.environ["LIMITE_LOGIN"] = "1000/minute"     # el límite por IP no es lo que se prueba aquí
os.environ["LIMITE_REGISTRO"] = "1000/minute"
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from fastapi.testclient import TestClient  # noqa: E402

from api_peaje import app  # noqa: E402
from common import db_cursor  # noqa: E402

cliente = TestClient(app)
PASSWORD = "Clave#2024"


def bearer(token: str) -> dict:
    return {"Authorization": f"Bearer {token}"}


def nuevo_usuario(rol: str = "USUARIO") -> dict:
    sufijo = secrets.token_hex(3)
    correo = f"prueba_{sufijo}@test.cl"
    r = cliente.post("/registro", json={
        "nombre": "Prueba", "apellido": sufijo, "correo": correo, "password": PASSWORD,
        "patente": f"ZZ{secrets.randbelow(10**4):04d}", "tipo_vehiculo": "AUTO",
    })
    assert r.status_code == 201, r.text
    datos = r.json()
    if rol == "ADMIN":
        with db_cursor() as (conn, cursor):
            cursor.execute("UPDATE usuarios SET rol = 'ADMIN' WHERE id = %s", (datos["usuario"]["id"],))
            conn.commit()
        datos["access_token"] = login(correo, PASSWORD).json()["access_token"]
    return {"id": datos["usuario"]["id"], "correo": correo, "token": datos["access_token"]}


def login(correo: str, password: str):
    return cliente.post("/login", json={"correo": correo, "password": password})


@pytest.fixture(scope="module")
def admin():
    return nuevo_usuario("ADMIN")


def test_registro_rechaza_contrasena_debil():
    r = cliente.post("/registro", json={
        "nombre": "A", "apellido": "B", "correo": f"debil_{secrets.token_hex(3)}@test.cl", "password": "clave1234",
        "patente": "ZY9999", "tipo_vehiculo": "AUTO",
    })
    assert r.status_code == 400
    assert "mayúscula" in r.json()["detail"]


def test_tres_intentos_fallidos_bloquean_la_cuenta():
    u = nuevo_usuario()
    r1 = login(u["correo"], "Incorrecta#1")
    assert r1.status_code == 401 and "Te quedan 2 intentos" in r1.json()["detail"]
    r2 = login(u["correo"], "Incorrecta#2")
    assert r2.status_code == 401 and "Te queda 1 intento" in r2.json()["detail"]
    r3 = login(u["correo"], "Incorrecta#3")
    assert r3.status_code == 423
    # Bloqueada: ni siquiera la contraseña correcta sirve, y el bloqueo no vence solo.
    assert login(u["correo"], PASSWORD).status_code == 423


def test_login_correcto_reinicia_el_contador():
    u = nuevo_usuario()
    assert login(u["correo"], "Incorrecta#1").status_code == 401
    assert login(u["correo"], "Incorrecta#2").status_code == 401
    assert login(u["correo"], PASSWORD).status_code == 200
    assert "Te quedan 2 intentos" in login(u["correo"], "Incorrecta#3").json()["detail"]


def test_correo_inexistente_no_revela_nada():
    r = login(f"noexiste_{secrets.token_hex(3)}@test.cl", PASSWORD)
    assert r.status_code == 401
    assert r.json()["detail"] == "Correo o contraseña incorrectos"


def test_admin_desbloquea_la_cuenta(admin):
    u = nuevo_usuario()
    for i in range(3):
        login(u["correo"], f"Incorrecta#{i}")
    detalle = cliente.get(f"/admin/usuarios/{u['id']}", headers=bearer(admin["token"])).json()["usuario"]
    assert detalle["bloqueado_en"] is not None and detalle["intentos_fallidos"] == 3

    r = cliente.put(f"/admin/usuarios/{u['id']}/desbloquear", headers=bearer(admin["token"]))
    assert r.status_code == 200, r.text
    assert login(u["correo"], PASSWORD).status_code == 200


def test_usuario_normal_no_puede_desbloquear():
    u = nuevo_usuario()
    otro = nuevo_usuario()
    r = cliente.put(f"/admin/usuarios/{otro['id']}/desbloquear", headers=bearer(u["token"]))
    assert r.status_code == 403


def test_restablecer_password_obliga_a_cambiarla(admin):
    u = nuevo_usuario()
    token_anterior = u["token"]
    for i in range(3):
        login(u["correo"], f"Incorrecta#{i}")

    r = cliente.post(f"/admin/usuarios/{u['id']}/restablecer-password", headers=bearer(admin["token"]))
    assert r.status_code == 200, r.text
    temporal = r.json()["password_temporal"]

    # Las sesiones anteriores quedaron cerradas y la cuenta desbloqueada.
    assert cliente.get("/usuario/saldo", headers=bearer(token_anterior)).status_code == 401
    r = login(u["correo"], temporal)
    assert r.status_code == 200
    assert r.json()["usuario"]["debe_cambiar_password"] is True
    token_temporal = r.json()["access_token"]

    # Con la contraseña temporal sólo se puede cambiar la contraseña.
    assert cliente.get("/usuario/saldo", headers=bearer(token_temporal)).status_code == 403
    r = cliente.put("/usuario/password", headers=bearer(token_temporal),
                    json={"password_actual": temporal, "password_nueva": "Nueva#Clave77"})
    assert r.status_code == 200, r.text
    assert r.json()["usuario"]["debe_cambiar_password"] is False
    token_nuevo = r.json()["access_token"]

    assert cliente.get("/usuario/saldo", headers=bearer(token_nuevo)).status_code == 200
    assert cliente.get("/usuario/saldo", headers=bearer(token_temporal)).status_code == 401
    assert login(u["correo"], temporal).status_code == 401
    assert login(u["correo"], "Nueva#Clave77").status_code == 200

    # La auditoría registra quién lo hizo, pero nunca la contraseña temporal.
    auditoria = cliente.get("/admin/auditoria?limite=20", headers=bearer(admin["token"])).json()["auditoria"]
    acciones = [a for a in auditoria if f"#{u['id']} " in (a["detalle"] or "")]
    assert any(a["accion"] == "RESTABLECER_PASSWORD" for a in acciones)
    assert all(temporal not in (a["detalle"] or "") for a in auditoria)


def test_cambiar_password_valida_la_actual_y_las_reglas():
    u = nuevo_usuario()
    h = bearer(u["token"])
    r = cliente.put("/usuario/password", headers=h, json={"password_actual": "Otra#2024", "password_nueva": "Nueva#Clave77"})
    assert r.status_code == 400 and "actual no es correcta" in r.json()["detail"]
    r = cliente.put("/usuario/password", headers=h, json={"password_actual": PASSWORD, "password_nueva": "debil"})
    assert r.status_code == 400
    r = cliente.put("/usuario/password", headers=h, json={"password_actual": PASSWORD, "password_nueva": PASSWORD})
    assert r.status_code == 400 and "distinta" in r.json()["detail"]
    # Ninguno de esos errores cerró la sesión.
    assert cliente.get("/usuario/saldo", headers=h).status_code == 200


def test_logout_revoca_el_token():
    u = nuevo_usuario()
    otra_sesion = login(u["correo"], PASSWORD).json()["access_token"]
    assert cliente.post("/logout", headers=bearer(u["token"])).status_code == 200
    assert cliente.get("/usuario/saldo", headers=bearer(u["token"])).status_code == 401
    # Cerrar sesión en un teléfono no cierra las demás sesiones.
    assert cliente.get("/usuario/saldo", headers=bearer(otra_sesion)).status_code == 200


def test_token_sin_jti_es_rechazado():
    import jwt
    from auth import JWT_ALGORITHM, JWT_SECRET
    u = nuevo_usuario()
    viejo = jwt.encode({"sub": str(u["id"]), "exp": 9999999999}, JWT_SECRET, algorithm=JWT_ALGORITHM)
    assert cliente.get("/usuario/saldo", headers=bearer(viejo)).status_code == 401


TUNEL = {"cf-ray": "8f0000000000abcd-SCL", "cf-connecting-ip": "203.0.113.7"}


def test_panel_no_se_sirve_por_el_tunel(admin):
    # Desde el servidor (sin cabeceras de Cloudflare) el panel funciona
    assert cliente.get("/panel/").status_code == 200
    assert cliente.get("/admin/sesion", headers=bearer(admin["token"])).status_code == 200
    # Por el túnel de Cloudflare el panel y su API no existen, aunque el token sea de administrador
    assert cliente.get("/panel/", headers=TUNEL).status_code == 404
    assert cliente.get("/panel/app.js", headers=TUNEL).status_code == 404
    assert cliente.get("/admin/sesion", headers={**bearer(admin["token"]), **TUNEL}).status_code == 404
    assert cliente.get("/", headers=TUNEL, follow_redirects=False).status_code == 200
    # La API de la app sigue disponible por el túnel
    assert cliente.get("/salud", headers=TUNEL).status_code == 200
    assert cliente.post("/login", headers=TUNEL, json={"correo": admin["correo"], "password": PASSWORD}).status_code == 200
