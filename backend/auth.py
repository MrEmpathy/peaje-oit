"""Autenticación JWT compartida por la API de la app y la del panel de administración.

Cada token lleva:
  - jti: identificador único. Al cerrar sesión se guarda en tokens_revocados y deja de servir.
  - ver: la token_version del usuario al emitirlo. Cambiar o restablecer la contraseña incrementa
    token_version, así que todas las sesiones anteriores quedan invalidadas a la vez.
Ambas cosas se revisan en la base en cada petición.
"""
import os
import secrets
from datetime import datetime, timedelta, timezone

import jwt
from fastapi import Depends, HTTPException
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from common import db_cursor, requerido

JWT_SECRET = requerido("JWT_SECRET")
if len(JWT_SECRET) < 32:
    raise RuntimeError("JWT_SECRET debe tener al menos 32 caracteres")
JWT_ALGORITHM = "HS256"
JWT_EXPIRATION_HOURS = int(os.getenv("JWT_EXPIRATION_HOURS", 24))
# Las sesiones de administrador duran menos: un token de admin robado sirve por menos tiempo.
ADMIN_JWT_HORAS = int(os.getenv("ADMIN_JWT_HORAS", 8))

security = HTTPBearer()

SESION_INVALIDA = "Tu sesión ya no es válida, inicia sesión nuevamente"


def crear_token_jwt(usuario_id: int, correo: str, rol: str = "USUARIO", version: int = 0) -> str:
    horas = min(JWT_EXPIRATION_HOURS, ADMIN_JWT_HORAS) if rol == "ADMIN" else JWT_EXPIRATION_HOURS
    ahora = datetime.now(timezone.utc)
    payload = {
        "sub": str(usuario_id),
        "correo": correo,
        "rol": rol,
        "ver": version,
        "jti": secrets.token_hex(16),
        "iat": ahora,
        "exp": ahora + timedelta(hours=horas),
    }
    return jwt.encode(payload, JWT_SECRET, algorithm=JWT_ALGORITHM)


def _decodificar(token: str) -> dict:
    try:
        payload = jwt.decode(
            token, JWT_SECRET, algorithms=[JWT_ALGORITHM], options={"require": ["sub", "exp", "jti", "ver"]}
        )
        return {"usuario_id": int(payload["sub"]), "jti": str(payload["jti"]),
                "ver": int(payload["ver"]), "exp": int(payload["exp"])}
    except jwt.ExpiredSignatureError:
        raise HTTPException(status_code=401, detail="El token ha expirado, inicia sesión nuevamente")
    except (jwt.InvalidTokenError, TypeError, ValueError, KeyError):
        raise HTTPException(status_code=401, detail="Token de autorización inválido")


def _sesion_valida(token: str, permitir_cambio_pendiente: bool) -> dict:
    sesion = _decodificar(token)
    with db_cursor() as (_, cursor):
        cursor.execute(
            """
            SELECT u.token_version, u.debe_cambiar_password,
                   EXISTS(SELECT 1 FROM tokens_revocados r WHERE r.jti = %s) AS revocado
            FROM usuarios u WHERE u.id = %s
            """,
            (sesion["jti"], sesion["usuario_id"]),
        )
        fila = cursor.fetchone()
    if not fila or fila["revocado"] or fila["token_version"] != sesion["ver"]:
        raise HTTPException(status_code=401, detail=SESION_INVALIDA)
    if fila["debe_cambiar_password"] and not permitir_cambio_pendiente:
        raise HTTPException(status_code=403, detail="Debes cambiar tu contraseña temporal antes de continuar")
    return sesion


def obtener_usuario_actual(credentials: HTTPAuthorizationCredentials = Depends(security)) -> int:
    """Dependencia que valida el token Bearer y devuelve el ID del usuario autenticado."""
    return _sesion_valida(credentials.credentials, permitir_cambio_pendiente=False)["usuario_id"]


def obtener_sesion_actual(credentials: HTTPAuthorizationCredentials = Depends(security)) -> dict:
    """Como obtener_usuario_actual, pero devuelve todo el token y acepta una cuenta con contraseña temporal.
    Sólo para cerrar sesión y cambiar la contraseña."""
    return _sesion_valida(credentials.credentials, permitir_cambio_pendiente=True)
