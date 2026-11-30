package com.peaje.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mismos casos que backend/tests/test_seguridad.py: la app y el servidor deben aceptar y rechazar lo mismo. */
class ReglasPasswordTest {

    @Test
    fun `contrasena con las cuatro clases es segura`() {
        assertNull(ReglasPassword.validar("Clave#2024"))
        assertNull(ReglasPassword.validar("Peaje-Seguro9"))
        assertNull(ReglasPassword.validar("ñandú.Rápido7"))  // letras con tilde cuentan como letras
    }

    @Test
    fun `menos de 8 caracteres`() {
        assertEquals("Mínimo 8 caracteres", ReglasPassword.validar("Ab#1xyz"))
    }

    @Test
    fun `informa todo lo que falta`() {
        assertEquals(
            "Debe tener una mayúscula, un número y un símbolo (ej. ! # $ % * -)",
            ReglasPassword.validar("solominusculas"),
        )
        assertEquals("Debe tener un símbolo (ej. ! # $ % * -)", ReglasPassword.validar("Clave2024"))
        assertEquals("Debe tener una minúscula", ReglasPassword.validar("CLAVE#2024"))
    }

    @Test
    fun `mas de 72 bytes`() {
        assertNotNull(ReglasPassword.validar("Aa1#" + "x".repeat(69)))
        assertNull(ReglasPassword.validar("Aa1#" + "x".repeat(68)))
        // 'ñ' ocupa 2 bytes en UTF-8: "Aa1#" + 36 ñ = 76 bytes
        assertNotNull(ReglasPassword.validar("Aa1#" + "ñ".repeat(36)))
    }

    @Test
    fun `espacios al inicio o al final`() {
        assertNotNull(ReglasPassword.validar(" Clave#2024"))
        assertNotNull(ReglasPassword.validar("Clave#2024 "))
        assertNull(ReglasPassword.validar("Mi Clave#2024"))
    }

    @Test
    fun `no puede contener el correo`() {
        assertEquals("No puede contener tu correo", ReglasPassword.validar("Nicolas#2024", "nicolas@correo.cl"))
        assertNull(ReglasPassword.validar("Clave#2024", "nicolas@correo.cl"))
        assertNull(ReglasPassword.validar("Ana#20245", "ana@correo.cl"))  // usuario de menos de 4 letras se ignora
    }

    @Test
    fun `reglas cumplidas para la barra de fuerza`() {
        assertEquals(0, ReglasPassword.reglasCumplidas(""))
        assertEquals(2, ReglasPassword.reglasCumplidas("abcdefgh"))
        assertEquals(5, ReglasPassword.reglasCumplidas("Clave#2024"))
        assertTrue(ReglasPassword.reglasCumplidas("Clave2024") < 5)
    }
}
