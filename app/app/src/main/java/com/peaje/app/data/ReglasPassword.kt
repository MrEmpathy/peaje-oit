package com.peaje.app.data

/**
 * Reglas de contraseña segura: las mismas que validar_password() del servidor (seguridad.py),
 * para avisar en el formulario antes de enviar. Kotlin puro, se prueba con JUnit.
 */
object ReglasPassword {
    const val MIN = 8
    const val MAX_BYTES = 72  // bcrypt sólo usa los primeros 72 bytes

    /** Texto de ayuda para mostrar bajo el campo de contraseña. */
    const val AYUDA = "Mínimo $MIN caracteres, con mayúscula, minúscula, número y símbolo"

    /** null si la contraseña es segura; si no, qué le falta. */
    fun validar(password: String, correo: String? = null): String? {
        if (password.isEmpty()) return "Ingresa una contraseña"
        if (password.length < MIN) return "Mínimo $MIN caracteres"
        if (password.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return "Máximo $MAX_BYTES caracteres"
        if (password != password.trim()) return "No puede empezar ni terminar con espacios"

        val faltan = buildList {
            if (password.none { it.isLowerCase() }) add("una minúscula")
            if (password.none { it.isUpperCase() }) add("una mayúscula")
            if (password.none { it.isDigit() }) add("un número")
            if (password.none { !it.isLetterOrDigit() && !it.isWhitespace() }) add("un símbolo (ej. ! # $ % * -)")
        }
        if (faltan.isNotEmpty()) return "Debe tener " + unir(faltan)

        val usuario = correo?.substringBefore('@')?.trim()?.lowercase()
        if (usuario != null && usuario.length >= 4 && password.lowercase().contains(usuario)) {
            return "No puede contener tu correo"
        }
        return null
    }

    /** Cuántas de las 5 reglas cumple (largo, minúscula, mayúscula, número, símbolo), para la barra de fuerza. */
    fun reglasCumplidas(password: String): Int = listOf(
        password.length >= MIN,
        password.any { it.isLowerCase() },
        password.any { it.isUpperCase() },
        password.any { it.isDigit() },
        password.any { !it.isLetterOrDigit() && !it.isWhitespace() },
    ).count { it }

    private fun unir(partes: List<String>): String =
        if (partes.size == 1) partes[0] else partes.dropLast(1).joinToString(", ") + " y " + partes.last()
}
