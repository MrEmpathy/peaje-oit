package com.peaje.app.data

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Recarga que el usuario pidió pero que todavía no se confirma en el servidor. */
data class RecargaPendiente(
    /** UUID que viaja al servidor: si la recarga se envía dos veces, se aplica una sola. */
    val idSolicitud: String,
    /** Dueño de la recarga: sólo se envía con la sesión de ese mismo usuario. */
    val usuarioId: Int,
    val monto: Long,
    /** Momento en que se pidió (epoch en milisegundos). */
    val creadaEn: Long,
)

/** Dónde se guarda la cola. En la app es el archivo cifrado de la sesión; en las pruebas, memoria. */
interface AlmacenCola {
    fun leer(): String?
    fun escribir(json: String?)
}

/**
 * Cola persistente de recargas pendientes (almacenamiento temporal mientras no hay conexión).
 *
 * Cada recarga se guarda ANTES de enviarla y sólo se quita cuando el servidor responde, así no se pierde
 * si se corta la red o se cierra la app a mitad del envío. Como cada una tiene un [RecargaPendiente.idSolicitud]
 * único, reenviarla es seguro aunque el servidor ya la hubiera aplicado.
 */
class ColaRecargas(private val almacen: AlmacenCola, private val gson: Gson = Gson()) {

    private val _pendientes = MutableStateFlow(cargar())
    /** Pendientes de todos los usuarios, de la más antigua a la más nueva. */
    val pendientes: StateFlow<List<RecargaPendiente>> = _pendientes.asStateFlow()

    @Synchronized
    fun agregar(recarga: RecargaPendiente) {
        if (_pendientes.value.any { it.idSolicitud == recarga.idSolicitud }) return
        guardar(_pendientes.value + recarga)
    }

    @Synchronized
    fun quitar(idSolicitud: String) {
        guardar(_pendientes.value.filterNot { it.idSolicitud == idSolicitud })
    }

    /** La más antigua que falta enviar de este usuario, o null si no hay. */
    fun siguienteDe(usuarioId: Int): RecargaPendiente? = _pendientes.value.firstOrNull { it.usuarioId == usuarioId }

    fun de(usuarioId: Int): List<RecargaPendiente> = _pendientes.value.filter { it.usuarioId == usuarioId }

    @Synchronized
    fun vaciar() = guardar(emptyList())

    /** Vuelve a leer el almacén (por ejemplo, después de que se borró la sesión completa). */
    @Synchronized
    fun recargarDesdeAlmacen() {
        _pendientes.value = cargar()
    }

    private fun guardar(lista: List<RecargaPendiente>) {
        almacen.escribir(if (lista.isEmpty()) null else gson.toJson(lista))
        _pendientes.value = lista
    }

    private fun cargar(): List<RecargaPendiente> {
        val json = almacen.leer() ?: return emptyList()
        return runCatching {
            gson.fromJson<List<RecargaPendiente>>(json, object : TypeToken<List<RecargaPendiente>>() {}.type)
                ?.filter { it.idSolicitud.isNotBlank() && it.monto > 0 }
        }.getOrNull() ?: emptyList()
    }
}
