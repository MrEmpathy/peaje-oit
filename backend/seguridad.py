"""Reglas de contraseñas y de bloqueo de cuentas, sin dependencias de la base (se prueban con pytest)."""
import secrets
from typing import Optional

# Intentos fallidos seguidos que bloquean la cuenta. El bloqueo no vence solo: lo quita un administrador
# desde el panel (Desbloquear cuenta o Restablecer contraseña).
MAX_INTENTOS_LOGIN = 3

PASSWORD_MIN = 8
PASSWORD_MAX_BYTES = 72  # bcrypt sólo usa los primeros 72 bytes

MENSAJE_CUENTA_BLOQUEADA = (
    f"Cuenta bloqueada por {MAX_INTENTOS_LOGIN} intentos fallidos. "
    "Pide al administrador que la desbloquee o que restablezca tu contraseña."
)


def validar_password(password: str, correo: Optional[str] = None) -> Optional[str]:
    """Devuelve None si la contraseña es segura, o un mensaje que explica qué le falta.

    Reglas: 8 a 72 bytes, al menos una minúscula, una mayúscula, un número y un símbolo, sin espacios
    al inicio o al final, y sin contener la parte del correo antes de la @.
    """
    if len(password) < PASSWORD_MIN:
        return f"La contraseña debe tener al menos {PASSWORD_MIN} caracteres"
    if len(password.encode("utf-8")) > PASSWORD_MAX_BYTES:
        return f"La contraseña no puede superar los {PASSWORD_MAX_BYTES} caracteres"
    if password != password.strip():
        return "La contraseña no puede empezar ni terminar con espacios"

    faltan = []
    if not any(c.islower() for c in password):
        faltan.append("una minúscula")
    if not any(c.isupper() for c in password):
        faltan.append("una mayúscula")
    if not any(c.isdigit() for c in password):
        faltan.append("un número")
    if not any(not c.isalnum() and not c.isspace() for c in password):
        faltan.append("un símbolo (ej. ! # $ % * -)")
    if faltan:
        return "La contraseña debe tener " + _unir(faltan)

    if correo:
        usuario = correo.split("@", 1)[0].strip().lower()
        if len(usuario) >= 4 and usuario in password.lower():
            return "La contraseña no puede contener tu correo"
    return None


def generar_password_temporal(largo: int = 12) -> str:
    """Contraseña aleatoria que cumple validar_password(). Sin caracteres que se confunden (0/O, 1/l/I)."""
    minusculas = "abcdefghijkmnopqrstuvwxyz"
    mayusculas = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    numeros = "23456789"
    simbolos = "!#$%*-+?"
    todos = minusculas + mayusculas + numeros + simbolos
    caracteres = [secrets.choice(grupo) for grupo in (minusculas, mayusculas, numeros, simbolos)]
    caracteres += [secrets.choice(todos) for _ in range(largo - len(caracteres))]
    secrets.SystemRandom().shuffle(caracteres)
    return "".join(caracteres)


def mensaje_intentos_restantes(restantes: int) -> str:
    if restantes == 1:
        return "Correo o contraseña incorrectos. Te queda 1 intento antes de que se bloquee la cuenta."
    return f"Correo o contraseña incorrectos. Te quedan {restantes} intentos antes de que se bloquee la cuenta."


def _unir(partes: list) -> str:
    if len(partes) == 1:
        return partes[0]
    return ", ".join(partes[:-1]) + " y " + partes[-1]
