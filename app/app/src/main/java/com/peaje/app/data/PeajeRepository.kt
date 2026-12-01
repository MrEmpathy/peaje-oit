package com.peaje.app.data

import com.google.gson.JsonParser
import com.peaje.app.data.model.CambioPasswordRequest
import com.peaje.app.data.model.LoginRequest
import com.peaje.app.data.model.RecargaRequest
import com.peaje.app.data.model.RecargaResponse
import com.peaje.app.data.model.RegistroRequest
import com.peaje.app.data.model.TipoVehiculo
import com.peaje.app.data.model.TokenNfcResponse
import com.peaje.app.data.model.Transaccion
import com.peaje.app.data.model.Usuario
import com.peaje.app.data.remote.PeajeApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException
import java.io.IOException
import java.util.UUID

class SesionExpiradaException : Exception("Tu sesión expiró. Inicia sesión nuevamente.")

/** El servidor rechazó el correo o la contraseña (401 en /login). El mensaje dice cuántos intentos quedan. */
class CredencialesIncorrectasException(mensaje: String) : Exception(mensaje)

/** La cuenta quedó bloqueada por intentos fallidos (423). Sólo un administrador puede desbloquearla. */
class CuentaBloqueadaException(mensaje: String) : Exception(mensaje)

/** Resultado de pedir una recarga. */
sealed interface ResultadoRecarga {
    /** El servidor la confirmó. */
    data class Aplicada(val respuesta: RecargaResponse) : ResultadoRecarga
    /** No hubo conexión: quedó guardada y se enviará sola cuando vuelva la red. */
    data class Pendiente(val recarga: RecargaPendiente) : ResultadoRecarga
}

/** Avisos de la sincronización en segundo plano, para mostrarlos en pantalla. */
sealed interface EventoSincronizacion {
    data class Enviada(val recarga: RecargaPendiente, val respuesta: RecargaResponse) : EventoSincronizacion
    data class Rechazada(val recarga: RecargaPendiente, val motivo: String) : EventoSincronizacion
}

/**
 * true si conviene reintentar más tarde: sin conexión, servidor caído o saturado.
 * Un rechazo de validación (4xx) no se reintenta: volvería a fallar igual.
 */
fun esErrorTransitorio(e: Throwable): Boolean = when (e) {
    is IOException -> true
    is HttpException -> e.code() == 408 || e.code() == 429 || e.code() >= 500
    else -> false
}

/**
 * Única fuente de verdad de la sesión. [usuario] es null cuando no hay sesión;
 * las pantallas lo observan y se actualizan solas tras login, recargas o logout.
 */
class PeajeRepository(
    private val api: PeajeApi,
    private val session: SessionManager,
    private val cola: ColaRecargas,
    /** Agenda el reenvío automático para cuando vuelva la conexión (WorkManager en la app). */
    private val programarSincronizacion: () -> Unit = {},
) {
    private val _usuario = MutableStateFlow(session.usuarioGuardado())
    val usuario: StateFlow<Usuario?> = _usuario.asStateFlow()

    /** Un solo envío de recargas a la vez (la pantalla y el reenvío automático no se pisan). */
    private val envioRecargas = Mutex()

    private val _eventos = MutableSharedFlow<EventoSincronizacion>(extraBufferCapacity = 16)
    val eventosSincronizacion: SharedFlow<EventoSincronizacion> = _eventos.asSharedFlow()

    /** Recargas del usuario con sesión que esperan conexión para enviarse. */
    val recargasPendientes: Flow<List<RecargaPendiente>> =
        combine(cola.pendientes, _usuario) { lista, u -> if (u == null) emptyList() else lista.filter { it.usuarioId == u.id } }

    suspend fun login(correo: String, password: String): Result<Usuario> = llamar(sinSesion = true) {
        val respuesta = api.login(LoginRequest(correo.trim().lowercase(), password))
        session.guardar(respuesta.accessToken, respuesta.usuario)
        _usuario.value = respuesta.usuario
        respuesta.usuario
    }

    /** Crea la cuenta y deja la sesión iniciada (el servidor responde con el token, igual que /login). */
    suspend fun registrar(datos: RegistroRequest): Result<Usuario> = llamar(sinSesion = true, esRegistro = true) {
        val respuesta = api.registro(datos.copy(correo = datos.correo.trim().lowercase()))
        session.guardar(respuesta.accessToken, respuesta.usuario)
        _usuario.value = respuesta.usuario
        respuesta.usuario
    }

    /** Tipos de vehículo para el selector del registro. */
    suspend fun tiposVehiculo(): Result<List<TipoVehiculo>> = llamar(sinSesion = true) {
        api.tiposVehiculo().tiposVehiculo
    }

    /** Vuelve a pedir saldo y datos del usuario al servidor. */
    suspend fun refrescarUsuario(): Result<Usuario> = llamar {
        val usuario = api.saldo().aUsuario()
        guardarUsuario(usuario)
        usuario
    }

    /**
     * Pide una recarga. Primero la guarda en la cola cifrada del teléfono y después la envía: si no hay
     * conexión queda [ResultadoRecarga.Pendiente] y se reenvía sola al volver la red (con el mismo UUID,
     * así el servidor no la aplica dos veces aunque la primera sí hubiera llegado).
     */
    suspend fun recargar(monto: Long): Result<ResultadoRecarga> {
        val usuario = _usuario.value ?: return Result.failure(SesionExpiradaException())
        val recarga = RecargaPendiente(UUID.randomUUID().toString(), usuario.id, monto, System.currentTimeMillis())
        cola.agregar(recarga)
        return envioRecargas.withLock {
            when (val envio = enviar(recarga)) {
                is Envio.Ok -> Result.success(ResultadoRecarga.Aplicada(envio.respuesta))
                Envio.SinConexion -> {
                    programarSincronizacion()
                    Result.success(ResultadoRecarga.Pendiente(recarga))
                }
                is Envio.Rechazada -> Result.failure(Exception(envio.motivo))
                Envio.SesionExpirada -> Result.failure(SesionExpiradaException())
            }
        }
    }

    /**
     * Envía las recargas pendientes del usuario, de la más antigua a la más nueva.
     * @return true si no queda nada por enviar; false si se cortó otra vez la conexión (hay que reintentar).
     */
    suspend fun sincronizarPendientes(): Boolean = envioRecargas.withLock {
        val usuario = _usuario.value ?: return true  // sin sesión: la cola se borró al cerrarla
        var recarga = cola.siguienteDe(usuario.id)
        while (recarga != null) {
            // Ok y Rechazada la quitan de la cola, así el ciclo siempre avanza.
            when (val envio = enviar(recarga)) {
                is Envio.Ok -> _eventos.tryEmit(EventoSincronizacion.Enviada(recarga, envio.respuesta))
                is Envio.Rechazada -> _eventos.tryEmit(EventoSincronizacion.Rechazada(recarga, envio.motivo))
                Envio.SinConexion -> return false
                Envio.SesionExpirada -> return true
            }
            recarga = cola.siguienteDe(usuario.id)
        }
        true
    }

    private sealed interface Envio {
        data class Ok(val respuesta: RecargaResponse) : Envio
        data object SinConexion : Envio
        data class Rechazada(val motivo: String) : Envio
        data object SesionExpirada : Envio
    }

    /** Un intento de envío. Sólo se quita de la cola si el servidor contestó (aceptada o rechazada). */
    private suspend fun enviar(recarga: RecargaPendiente): Envio = try {
        val respuesta = api.recargar(RecargaRequest(recarga.monto, recarga.idSolicitud))
        cola.quitar(recarga.idSolicitud)
        _usuario.value?.let { guardarUsuario(it.copy(saldo = respuesta.saldoActual)) }
        Envio.Ok(respuesta)
    } catch (e: CancellationException) {
        throw e
    } catch (e: HttpException) {
        when {
            e.code() == 401 -> { cerrarSesion(); Envio.SesionExpirada }
            esErrorTransitorio(e) -> Envio.SinConexion
            else -> { cola.quitar(recarga.idSolicitud); Envio.Rechazada(mensajeDeError(e, false, false)) }
        }
    } catch (e: Exception) {
        // Sin red, o una respuesta que no se pudo leer: reenviar es seguro gracias al id de solicitud.
        Envio.SinConexion
    }

    /** Token de un solo uso para pagar por NFC (HCE). */
    suspend fun emitirTokenNfc(): Result<TokenNfcResponse> = llamar { api.tokenNfc() }

    /** Últimos pasos por el peaje, del más reciente al más antiguo. */
    suspend fun transaccionesRecientes(limite: Int = 5): Result<List<Transaccion>> = llamar {
        api.historial(limite).historial
    }

    /**
     * Cambia la contraseña. El servidor invalida todas las sesiones anteriores y responde con un token
     * nuevo, que reemplaza al actual para seguir conectado en este teléfono.
     */
    suspend fun cambiarPassword(actual: String, nueva: String): Result<Usuario> = llamar {
        val respuesta = api.cambiarPassword(CambioPasswordRequest(actual, nueva))
        session.guardar(respuesta.accessToken, respuesta.usuario)
        _usuario.value = respuesta.usuario
        respuesta.usuario
    }

    /** Revoca el token en el servidor y borra la sesión del teléfono (aunque no haya conexión). */
    suspend fun cerrarSesionEnServidor() {
        if (session.token != null) {
            try {
                api.logout()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Sin red o token ya vencido: igual se cierra la sesión local; el token expira solo.
            }
        }
        cerrarSesion()
    }

    /** Borra la sesión local (sin avisar al servidor). */
    fun cerrarSesion() {
        session.cerrarSesion()
        cola.recargarDesdeAlmacen()  // las recargas pendientes eran de esta sesión y se borraron con ella
        _usuario.value = null
    }

    private fun guardarUsuario(usuario: Usuario) {
        if (session.token == null) return  // se cerró la sesión mientras llegaba la respuesta
        session.actualizarUsuario(usuario)
        _usuario.value = usuario
    }

    /** Ejecuta una llamada a la API y traduce los errores a mensajes listos para mostrar. */
    private suspend fun <T> llamar(
        sinSesion: Boolean = false,
        esRegistro: Boolean = false,
        bloque: suspend () -> T,
    ): Result<T> {
        return try {
            Result.success(bloque())
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpException) {
            when {
                sinSesion && e.code() == 401 ->
                    Result.failure(CredencialesIncorrectasException(leerDetalle(e) ?: "Correo o contraseña incorrectos"))
                e.code() == 423 ->
                    Result.failure(CuentaBloqueadaException(leerDetalle(e) ?: "Cuenta bloqueada por intentos fallidos"))
                e.code() == 401 -> {
                    cerrarSesion()
                    Result.failure(SesionExpiradaException())
                }
                else -> Result.failure(Exception(mensajeDeError(e, sinSesion, esRegistro)))
            }
        } catch (e: IOException) {
            Result.failure(Exception("No se pudo conectar con el servidor. Revisa tu conexión a internet y la dirección del servidor."))
        } catch (e: Exception) {
            Result.failure(Exception("Respuesta inesperada del servidor."))
        }
    }

    private fun mensajeDeError(e: HttpException, sinSesion: Boolean, esRegistro: Boolean): String {
        val detalle = leerDetalle(e)
        return when (e.code()) {
            401 -> detalle ?: "Correo o contraseña incorrectos"
            403 -> detalle ?: "No tienes permiso para esta acción"
            400 -> detalle ?: "Solicitud inválida"
            422 -> when {
                esRegistro -> "Revisa los datos: correo válido y contraseña de 8 a 72 caracteres"
                sinSesion -> "Revisa el formato del correo y la contraseña"
                else -> "Los datos enviados no son válidos"
            }
            429 -> "Demasiados intentos. Espera un minuto e inténtalo de nuevo."
            in 500..599 -> "El servidor tuvo un problema (${e.code()}). Inténtalo más tarde."
            else -> detalle ?: "Error inesperado (${e.code()})"
        }
    }

    /** FastAPI responde {"detail": "mensaje"}; en errores de validación "detail" es una lista. */
    private fun leerDetalle(e: HttpException): String? = runCatching {
        val cuerpo = e.response()?.errorBody()?.string() ?: return null
        val detail = JsonParser.parseString(cuerpo).asJsonObject.get("detail")
        if (detail != null && detail.isJsonPrimitive) detail.asString else null
    }.getOrNull()
}
