"""Pruebas de integración de las recargas idempotentes (la app reenvía las recargas pendientes al volver la red).

Igual que test_autenticacion_api.py: usan una base de PRUEBA y se saltan si no se define PEAJE_TEST_DB=1.
"""
import os
import secrets
import sys
import uuid
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import pytest

if os.getenv("PEAJE_TEST_DB") != "1":
    pytest.skip("Define PEAJE_TEST_DB=1 y las variables DB_* para correr las pruebas con base de datos",
                allow_module_level=True)

os.environ.setdefault("JWT_SECRET", secrets.token_urlsafe(48))
os.environ.setdefault("NFC_TOKEN_SECRET", secrets.token_hex(32))
os.environ["LIMITE_LOGIN"] = "1000/minute"
os.environ["LIMITE_REGISTRO"] = "1000/minute"
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from fastapi.testclient import TestClient  # noqa: E402

from api_peaje import app  # noqa: E402

cliente = TestClient(app)


@pytest.fixture()
def token() -> str:
    sufijo = secrets.token_hex(3)
    r = cliente.post("/registro", json={
        "nombre": "Recarga", "apellido": sufijo, "correo": f"recarga_{sufijo}@test.cl", "password": "Clave#2024",
        "patente": f"RR{secrets.randbelow(10**4):04d}", "tipo_vehiculo": "AUTO",
    })
    assert r.status_code == 201, r.text
    return r.json()["access_token"]


def recargar(token: str, monto: int, id_solicitud=None):
    cuerpo = {"monto": monto}
    if id_solicitud:
        cuerpo["id_solicitud"] = id_solicitud
    return cliente.post("/usuario/recargar", json=cuerpo, headers={"Authorization": f"Bearer {token}"})


def saldo(token: str) -> float:
    return cliente.get("/usuario/saldo", headers={"Authorization": f"Bearer {token}"}).json()["saldo"]


def test_la_misma_solicitud_se_aplica_una_sola_vez(token):
    inicial = saldo(token)
    sid = str(uuid.uuid4())
    primera = recargar(token, 5000, sid)
    assert primera.status_code == 200 and primera.json()["duplicada"] is False
    segunda = recargar(token, 5000, sid)  # la app la reenvía porque no recibió la respuesta
    assert segunda.status_code == 200 and segunda.json()["duplicada"] is True
    assert saldo(token) == inicial + 5000


def test_solicitudes_distintas_se_aplican_las_dos(token):
    inicial = saldo(token)
    assert recargar(token, 2000, str(uuid.uuid4())).status_code == 200
    assert recargar(token, 2000, str(uuid.uuid4())).status_code == 200
    assert saldo(token) == inicial + 4000


def test_misma_solicitud_con_otro_monto_es_rechazada(token):
    sid = str(uuid.uuid4())
    assert recargar(token, 1000, sid).status_code == 200
    r = recargar(token, 9000, sid)
    assert r.status_code == 409


def test_envios_simultaneos_de_la_misma_solicitud(token):
    inicial = saldo(token)
    sid = str(uuid.uuid4())
    with ThreadPoolExecutor(max_workers=4) as pool:
        respuestas = list(pool.map(lambda _: recargar(token, 3000, sid), range(4)))
    assert all(r.status_code == 200 for r in respuestas)
    assert sum(not r.json()["duplicada"] for r in respuestas) == 1
    assert saldo(token) == inicial + 3000


def test_sin_id_de_solicitud_sigue_funcionando(token):
    inicial = saldo(token)
    assert recargar(token, 1500).status_code == 200  # versiones anteriores de la app
    assert saldo(token) == inicial + 1500


def test_id_de_solicitud_invalido(token):
    assert recargar(token, 1000, "no-es-un-uuid").status_code == 422
