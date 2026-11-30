package com.peaje.app.ui.login

import android.util.Patterns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.peaje.app.data.ConfigServidor
import com.peaje.app.data.CuentaBloqueadaException
import com.peaje.app.data.PeajeRepository
import kotlinx.coroutines.launch

data class LoginUiState(
    val correo: String = "",
    val password: String = "",
    val correoError: String? = null,
    val passwordError: String? = null,
    val cargando: Boolean = false,
    val error: String? = null,
    /** Mensaje del servidor cuando la cuenta quedó bloqueada por intentos fallidos (null = no bloqueada). */
    val bloqueo: String? = null,
    /** Dirección HTTPS de la API, sin "https://" (ej. abc.trycloudflare.com). */
    val servidor: String = "",
    val servidorConfigurado: Boolean = true,
)

/**
 * El límite de 3 intentos lo aplica el servidor (POST /login), por cuenta y guardado en la base: no se
 * reinicia cerrando la app ni cambiando de teléfono, y sólo un administrador puede desbloquear la cuenta.
 * Al iniciar sesión, el repositorio publica el usuario y MainActivity cambia de pantalla sola.
 */
class LoginViewModel(
    private val repositorio: PeajeRepository,
    private val config: ConfigServidor,
) : ViewModel() {

    var uiState by mutableStateOf(LoginUiState())
        private set

    init {
        actualizarServidor()
    }

    fun onCorreoChange(valor: String) {
        // Otro correo: el aviso de bloqueo era de la cuenta anterior.
        uiState = uiState.copy(correo = valor, correoError = null, error = null, bloqueo = null)
    }

    fun onPasswordChange(valor: String) {
        uiState = uiState.copy(password = valor, passwordError = null, error = null)
    }

    fun iniciarSesion() {
        if (uiState.cargando) return
        if (!uiState.servidorConfigurado) {
            uiState = uiState.copy(error = "Primero configura la dirección del servidor (botón Servidor, abajo).")
            return
        }
        if (!validar()) return

        uiState = uiState.copy(cargando = true, error = null, bloqueo = null)
        viewModelScope.launch {
            repositorio.login(uiState.correo, uiState.password)
                .onSuccess { uiState = uiState.copy(cargando = false, password = "") }
                .onFailure { e ->
                    uiState = if (e is CuentaBloqueadaException) {
                        uiState.copy(cargando = false, password = "", bloqueo = e.message)
                    } else {
                        // Incluye "Te quedan N intentos" cuando el servidor lo informa.
                        uiState.copy(cargando = false, password = "", error = e.message)
                    }
                }
        }
    }

    /** Devuelve null si se guardó, o el error para mostrar en el diálogo. */
    fun guardarServidor(texto: String): String? {
        val error = config.guardar(texto)
        if (error == null) {
            actualizarServidor()
            uiState = uiState.copy(error = null)
        }
        return error
    }

    private fun actualizarServidor() {
        uiState = uiState.copy(servidor = config.url.host, servidorConfigurado = config.configurado)
    }

    private fun validar(): Boolean {
        val correo = uiState.correo.trim()
        val correoError = when {
            correo.isEmpty() -> "Ingresa tu correo"
            !Patterns.EMAIL_ADDRESS.matcher(correo).matches() -> "Correo no válido"
            else -> null
        }
        val passwordError = if (uiState.password.isEmpty()) "Ingresa tu contraseña" else null
        uiState = uiState.copy(correoError = correoError, passwordError = passwordError)
        return correoError == null && passwordError == null
    }
}
