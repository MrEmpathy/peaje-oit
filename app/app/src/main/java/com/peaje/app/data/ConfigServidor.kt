package com.peaje.app.data

import android.content.Context
import androidx.core.content.edit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Dirección HTTPS de la API. El Cloudflare Quick Tunnel entrega una URL nueva
 * (https://<palabras>.trycloudflare.com) cada vez que se reinicia, por eso se puede cambiar
 * desde la pantalla de login sin recompilar la app.
 */
class ConfigServidor(context: Context, private val porDefecto: String) {

    private val prefs = context.getSharedPreferences("config_servidor", Context.MODE_PRIVATE)

    /** URL actual, siempre válida y HTTPS. */
    val url: HttpUrl
        get() = prefs.getString(KEY_URL, null)?.toHttpUrlOrNull()
            ?: normalizar(porDefecto)?.toHttpUrlOrNull()
            ?: NO_CONFIGURADO.toHttpUrlOrNull()!!

    val configurado: Boolean
        get() = url.host != NO_CONFIGURADO.toHttpUrlOrNull()!!.host

    /** Guarda la URL si es válida. Devuelve null si se guardó, o el motivo por el que no. */
    fun guardar(texto: String): String? {
        val normalizada = normalizar(texto) ?: return MENSAJE_INVALIDA
        prefs.edit { putString(KEY_URL, normalizada) }
        return null
    }

    companion object {
        private const val KEY_URL = "url"
        const val NO_CONFIGURADO = "https://servidor-no-configurado.invalid/"
        const val MENSAJE_INVALIDA = "Ingresa una dirección HTTPS válida (ej. https://ejemplo.trycloudflare.com)"

        /**
         * "abc.trycloudflare.com" -> "https://abc.trycloudflare.com/". Sólo acepta HTTPS: una dirección
         * http:// se rechaza, para que el token y las contraseñas nunca viajen sin cifrar.
         */
        fun normalizar(texto: String): String? {
            var limpio = texto.trim()
            if (limpio.isEmpty() || limpio.any { it.isWhitespace() }) return null
            if (!limpio.contains("://")) limpio = "https://$limpio"
            val url = limpio.toHttpUrlOrNull() ?: return null
            if (!url.isHttps || !url.host.contains('.')) return null
            return url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString()
        }
    }
}
