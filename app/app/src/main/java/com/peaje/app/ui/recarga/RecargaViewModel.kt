package com.peaje.app.ui.recarga

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.peaje.app.data.PeajeRepository
import com.peaje.app.data.RecargaPendiente
import com.peaje.app.data.ResultadoRecarga
import com.peaje.app.data.model.RecargaResponse
import com.peaje.app.ui.formatearPesos
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class RecargaUiState(
    /** Sólo dígitos, en pesos enteros. */
    val montoTexto: String = "",
    val cargando: Boolean = false,
    val error: String? = null,
    val ultimaRecarga: RecargaResponse? = null,
    /** La última recarga no se pudo enviar por falta de conexión y quedó guardada para reenviarse sola. */
    val guardadaSinConexion: RecargaPendiente? = null,
    val sincronizando: Boolean = false,
) {
    val monto: Long get() = montoTexto.toLongOrNull() ?: 0L
}

class RecargaViewModel(private val repositorio: PeajeRepository) : ViewModel() {

    var uiState by mutableStateOf(RecargaUiState())
        private set

    /** Recargas guardadas en el teléfono que esperan conexión. */
    val pendientes: StateFlow<List<RecargaPendiente>> = repositorio.recargasPendientes
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun onMontoChange(texto: String) {
        val digitos = texto.filter(Char::isDigit).trimStart('0').take(6)
        uiState = uiState.copy(montoTexto = digitos, error = null, ultimaRecarga = null, guardadaSinConexion = null)
    }

    fun seleccionarMonto(monto: Long) = onMontoChange(monto.toString())

    fun recargar() {
        if (uiState.cargando) return
        val monto = uiState.monto
        val error = when {
            monto <= 0 -> "Ingresa el monto a recargar"
            monto > MAXIMO -> "El máximo por recarga es ${formatearPesos(MAXIMO.toDouble())}"
            else -> null
        }
        if (error != null) {
            uiState = uiState.copy(error = error)
            return
        }

        uiState = uiState.copy(cargando = true, error = null, ultimaRecarga = null, guardadaSinConexion = null)
        viewModelScope.launch {
            repositorio.recargar(monto)
                .onSuccess { r ->
                    uiState = when (r) {
                        is ResultadoRecarga.Aplicada -> RecargaUiState(ultimaRecarga = r.respuesta)
                        is ResultadoRecarga.Pendiente -> RecargaUiState(guardadaSinConexion = r.recarga)
                    }
                }
                .onFailure { e -> uiState = uiState.copy(cargando = false, error = e.message) }
        }
    }

    /** Botón «Reintentar ahora»: envía las pendientes sin esperar al reenvío automático. */
    fun reintentarPendientes() {
        if (uiState.sincronizando) return
        uiState = uiState.copy(sincronizando = true, error = null)
        viewModelScope.launch {
            val todoEnviado = repositorio.sincronizarPendientes()
            uiState = uiState.copy(
                sincronizando = false,
                guardadaSinConexion = if (todoEnviado) null else uiState.guardadaSinConexion,
                error = if (todoEnviado) null else "Todavía no hay conexión con el servidor. Se reintentará sola.",
            )
        }
    }

    companion object {
        /** Igual a RECARGA_MAXIMA del backend (.env); el servidor también lo valida. */
        const val MAXIMO = 100_000L
        val MONTOS_RAPIDOS = listOf(2_000L, 5_000L, 10_000L, 20_000L)
    }
}
