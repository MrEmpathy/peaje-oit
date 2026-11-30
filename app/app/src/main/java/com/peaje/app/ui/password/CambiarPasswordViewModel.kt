package com.peaje.app.ui.password

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.peaje.app.data.PeajeRepository
import com.peaje.app.data.ReglasPassword
import kotlinx.coroutines.launch

enum class CampoPassword { ACTUAL, NUEVA, CONFIRMAR }

data class CambiarPasswordUiState(
    val actual: String = "",
    val nueva: String = "",
    val confirmar: String = "",
    val errores: Map<CampoPassword, String> = emptyMap(),
    val cargando: Boolean = false,
    val error: String? = null,
    /** true cuando el servidor aceptó el cambio. */
    val listo: Boolean = false,
)

/**
 * PUT /usuario/password. Se usa desde Cuenta ("Cambiar contraseña") y también de forma obligatoria
 * cuando el administrador restableció la contraseña y el usuario entró con la temporal.
 */
class CambiarPasswordViewModel(private val repositorio: PeajeRepository) : ViewModel() {

    var uiState by mutableStateOf(CambiarPasswordUiState())
        private set

    fun onCambio(campo: CampoPassword, valor: String) {
        uiState = when (campo) {
            CampoPassword.ACTUAL -> uiState.copy(actual = valor)
            CampoPassword.NUEVA -> uiState.copy(nueva = valor)
            CampoPassword.CONFIRMAR -> uiState.copy(confirmar = valor)
        }.copy(errores = uiState.errores - campo, error = null)
    }

    fun guardar(correo: String) {
        if (uiState.cargando) return
        val errores = validar(uiState, correo)
        uiState = uiState.copy(errores = errores, error = null)
        if (errores.isNotEmpty()) return

        uiState = uiState.copy(cargando = true)
        viewModelScope.launch {
            repositorio.cambiarPassword(uiState.actual, uiState.nueva)
                // Se borran las contraseñas de la memoria apenas se usan.
                .onSuccess { uiState = CambiarPasswordUiState(listo = true) }
                .onFailure { e -> uiState = uiState.copy(cargando = false, error = e.message) }
        }
    }

    /** Vuelve al estado inicial (ej. al salir de la pantalla después de un cambio exitoso). */
    fun reiniciar() {
        uiState = CambiarPasswordUiState()
    }

    companion object {
        fun validar(s: CambiarPasswordUiState, correo: String?): Map<CampoPassword, String> = buildMap {
            if (s.actual.isEmpty()) put(CampoPassword.ACTUAL, "Ingresa tu contraseña actual")
            val reglas = ReglasPassword.validar(s.nueva, correo)
            when {
                reglas != null -> put(CampoPassword.NUEVA, reglas)
                s.nueva == s.actual -> put(CampoPassword.NUEVA, "Debe ser distinta de la actual")
            }
            when {
                s.confirmar.isEmpty() -> put(CampoPassword.CONFIRMAR, "Repite la nueva contraseña")
                s.confirmar != s.nueva -> put(CampoPassword.CONFIRMAR, "Las contraseñas no coinciden")
            }
        }
    }
}
