package com.peaje.app.ui.password

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CambiarPasswordValidacionTest {

    private val valido = CambiarPasswordUiState(actual = "Temporal#123", nueva = "Nueva#2024x", confirmar = "Nueva#2024x")

    @Test
    fun `cambio valido no tiene errores`() {
        assertTrue(CambiarPasswordViewModel.validar(valido, "ana@correo.cl").isEmpty())
    }

    @Test
    fun `formulario vacio marca los tres campos`() {
        assertEquals(CampoPassword.entries.toSet(), CambiarPasswordViewModel.validar(CambiarPasswordUiState(), null).keys)
    }

    @Test
    fun `la nueva debe ser distinta de la actual`() {
        val e = CambiarPasswordViewModel.validar(valido.copy(nueva = "Temporal#123", confirmar = "Temporal#123"), null)
        assertEquals("Debe ser distinta de la actual", e[CampoPassword.NUEVA])
    }

    @Test
    fun `la nueva debe ser segura y coincidir`() {
        val e = CambiarPasswordViewModel.validar(valido.copy(nueva = "debil", confirmar = "otra"), null)
        assertEquals(setOf(CampoPassword.NUEVA, CampoPassword.CONFIRMAR), e.keys)
    }
}
