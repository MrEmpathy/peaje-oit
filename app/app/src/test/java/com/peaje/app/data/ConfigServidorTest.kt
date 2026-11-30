package com.peaje.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConfigServidorTest {

    @Test
    fun `agrega https y la barra final`() {
        assertEquals("https://abc-def.trycloudflare.com/", ConfigServidor.normalizar("abc-def.trycloudflare.com"))
        assertEquals("https://abc-def.trycloudflare.com/", ConfigServidor.normalizar("  https://abc-def.trycloudflare.com  "))
    }

    @Test
    fun `descarta ruta y parametros`() {
        assertEquals("https://abc.trycloudflare.com/", ConfigServidor.normalizar("https://abc.trycloudflare.com/panel/?x=1#a"))
    }

    @Test
    fun `rechaza http sin cifrar`() {
        assertNull(ConfigServidor.normalizar("http://abc.trycloudflare.com"))
        assertNull(ConfigServidor.normalizar("http://192.168.1.180:8000/"))
    }

    @Test
    fun `rechaza direcciones invalidas`() {
        assertNull(ConfigServidor.normalizar(""))
        assertNull(ConfigServidor.normalizar("no es una url"))
        assertNull(ConfigServidor.normalizar("https://localhost"))
        assertNull(ConfigServidor.normalizar("ftp://abc.trycloudflare.com"))
    }
}
