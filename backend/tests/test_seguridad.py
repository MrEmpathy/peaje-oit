"""Pruebas de las reglas de contraseña (seguridad.py). No necesitan base de datos.

    cd backend && python -m pytest tests -v
"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from seguridad import (  # noqa: E402
    MAX_INTENTOS_LOGIN,
    generar_password_temporal,
    mensaje_intentos_restantes,
    validar_password,
)


def test_contrasenas_seguras():
    for password in ("Clave#2024", "Peaje-Seguro9", "ñandú.Rápido7", "Mi Clave#2024"):
        assert validar_password(password) is None, password


def test_largo_minimo_y_maximo():
    assert "al menos 8" in validar_password("Ab#1xyz")
    assert validar_password("Aa1#" + "x" * 68) is None
    assert "72" in validar_password("Aa1#" + "x" * 69)
    assert "72" in validar_password("Aa1#" + "ñ" * 36)  # 'ñ' ocupa 2 bytes


def test_informa_lo_que_falta():
    assert validar_password("solominusculas") == (
        "La contraseña debe tener una mayúscula, un número y un símbolo (ej. ! # $ % * -)"
    )
    assert validar_password("Clave2024").endswith("un símbolo (ej. ! # $ % * -)")
    assert validar_password("CLAVE#2024").endswith("una minúscula")


def test_espacios_en_los_bordes():
    assert validar_password(" Clave#2024") is not None
    assert validar_password("Clave#2024 ") is not None


def test_no_puede_contener_el_correo():
    assert validar_password("Nicolas#2024", "nicolas@correo.cl") == "La contraseña no puede contener tu correo"
    assert validar_password("Clave#2024", "nicolas@correo.cl") is None
    assert validar_password("Ana#20245", "ana@correo.cl") is None  # usuario de menos de 4 letras


def test_password_temporal_cumple_las_reglas_y_es_distinta():
    temporales = {generar_password_temporal() for _ in range(200)}
    assert len(temporales) == 200
    for t in temporales:
        assert len(t) == 12
        assert validar_password(t) is None, t
        assert not set(t) & set("0O1lI"), t  # sin caracteres que se confunden al dictarla


def test_mensaje_de_intentos():
    assert MAX_INTENTOS_LOGIN == 3
    assert "Te quedan 2 intentos" in mensaje_intentos_restantes(2)
    assert "Te queda 1 intento " in mensaje_intentos_restantes(1)
