package com.peaje.app.data

import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ColaRecargasTest {

    /** Almacén en memoria que simula el archivo cifrado del teléfono. */
    private class AlmacenMemoria : AlmacenCola {
        var contenido: String? = null
        override fun leer() = contenido
        override fun escribir(json: String?) { contenido = json }
    }

    private fun recarga(id: String, usuario: Int = 1, monto: Long = 2_000, t: Long = 0) =
        RecargaPendiente(id, usuario, monto, t)

    @Test
    fun `lo pendiente sobrevive a cerrar y abrir la app`() {
        val almacen = AlmacenMemoria()
        ColaRecargas(almacen).apply {
            agregar(recarga("a", monto = 2_000, t = 1))
            agregar(recarga("b", monto = 5_000, t = 2))
        }
        val reabierta = ColaRecargas(almacen)  // nueva instancia = la app se volvió a abrir
        assertEquals(listOf("a", "b"), reabierta.pendientes.value.map { it.idSolicitud })
        assertEquals(5_000L, reabierta.pendientes.value[1].monto)
    }

    @Test
    fun `se envian en orden de llegada y se quitan al confirmarse`() {
        val cola = ColaRecargas(AlmacenMemoria())
        cola.agregar(recarga("a"))
        cola.agregar(recarga("b"))
        assertEquals("a", cola.siguienteDe(1)?.idSolicitud)
        cola.quitar("a")
        assertEquals("b", cola.siguienteDe(1)?.idSolicitud)
        cola.quitar("b")
        assertNull(cola.siguienteDe(1))
    }

    @Test
    fun `la misma solicitud no se agrega dos veces`() {
        val cola = ColaRecargas(AlmacenMemoria())
        cola.agregar(recarga("a"))
        cola.agregar(recarga("a"))
        assertEquals(1, cola.pendientes.value.size)
    }

    @Test
    fun `cada usuario sólo ve y envía sus recargas`() {
        val cola = ColaRecargas(AlmacenMemoria())
        cola.agregar(recarga("de-1", usuario = 1))
        cola.agregar(recarga("de-2", usuario = 2))
        assertEquals(listOf("de-1"), cola.de(1).map { it.idSolicitud })
        assertEquals("de-2", cola.siguienteDe(2)?.idSolicitud)
    }

    @Test
    fun `cola vacía no deja datos en el almacén y un archivo dañado no rompe la app`() {
        val almacen = AlmacenMemoria()
        val cola = ColaRecargas(almacen)
        cola.agregar(recarga("a"))
        cola.vaciar()
        assertNull(almacen.contenido)
        almacen.contenido = "{esto no es json"
        assertTrue(ColaRecargas(almacen).pendientes.value.isEmpty())
    }

    @Test
    fun `sin red o servidor caído se reintenta, un rechazo no`() {
        assertTrue(esErrorTransitorio(IOException()))
        assertTrue(esErrorTransitorio(UnknownHostException()))
        assertTrue(esErrorTransitorio(SocketTimeoutException()))
        assertTrue(esErrorTransitorio(http(503)))
        assertTrue(esErrorTransitorio(http(500)))
        assertTrue(esErrorTransitorio(http(429)))
        assertFalse(esErrorTransitorio(http(400)))
        assertFalse(esErrorTransitorio(http(403)))
        assertFalse(esErrorTransitorio(http(409)))
        assertFalse(esErrorTransitorio(http(422)))
    }

    private fun http(codigo: Int) = HttpException(Response.error<Any>(codigo, "{}".toResponseBody(null)))
}
