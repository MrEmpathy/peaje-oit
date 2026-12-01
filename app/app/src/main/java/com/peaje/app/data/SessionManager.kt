package com.peaje.app.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.Gson
import com.peaje.app.data.model.Usuario

/**
 * Guarda la sesión (token JWT + datos del usuario) cifrada con EncryptedSharedPreferences.
 *
 * - La clave maestra AES-256-GCM vive en el Android Keystore: no se puede extraer del teléfono.
 * - Los nombres de las claves se cifran con AES-256-SIV y los valores con AES-256-GCM, así que el
 *   archivo XML en /data/data/com.peaje.app/shared_prefs no deja leer ni el token ni el correo.
 * - allowBackup="false" (AndroidManifest) evita que el archivo salga del teléfono en un respaldo.
 */
@Suppress("DEPRECATION")  // security-crypto 1.1.0 marca la API como obsoleta, pero sigue siendo la recomendada aquí
class SessionManager(context: Context) {

    private val prefs: SharedPreferences = abrirCifradas(context.applicationContext)
    private val gson = Gson()

    init {
        migrarSesionSinCifrar(context.applicationContext)
    }

    val token: String?
        get() = prefs.getString(KEY_TOKEN, null)

    fun guardar(token: String, usuario: Usuario) {
        prefs.edit {
            putString(KEY_TOKEN, token)
            putString(KEY_USUARIO, gson.toJson(usuario))
        }
    }

    /** Actualiza sólo los datos del usuario (ej. saldo nuevo), manteniendo el token. */
    fun actualizarUsuario(usuario: Usuario) {
        prefs.edit { putString(KEY_USUARIO, gson.toJson(usuario)) }
    }

    fun usuarioGuardado(): Usuario? {
        if (token == null) return null
        val json = prefs.getString(KEY_USUARIO, null) ?: return null
        return runCatching { gson.fromJson(json, Usuario::class.java) }.getOrNull()
    }

    /** Borra token, usuario y recargas pendientes: lo pendiente pertenece a la sesión que se cierra. */
    fun cerrarSesion() {
        prefs.edit { clear() }
    }

    /**
     * Cola de recargas pendientes en el mismo archivo cifrado. Se escribe con commit (sincrónico) para que la
     * recarga quede guardada en disco antes de intentar enviarla.
     */
    val almacenRecargas = object : AlmacenCola {
        override fun leer(): String? = prefs.getString(KEY_RECARGAS, null)
        override fun escribir(json: String?) {
            prefs.edit(commit = true) { if (json == null) remove(KEY_RECARGAS) else putString(KEY_RECARGAS, json) }
        }
    }

    /** Versiones anteriores guardaban el JWT en texto plano en "sesion_peaje": se mueve aquí y se borra. */
    private fun migrarSesionSinCifrar(context: Context) {
        val antiguas = context.getSharedPreferences(ARCHIVO_SIN_CIFRAR, Context.MODE_PRIVATE)
        if (antiguas.all.isEmpty()) return
        val tokenAntiguo = antiguas.getString(KEY_TOKEN, null)
        val usuarioAntiguo = antiguas.getString(KEY_USUARIO, null)
        if (tokenAntiguo != null && usuarioAntiguo != null && token == null) {
            prefs.edit {
                putString(KEY_TOKEN, tokenAntiguo)
                putString(KEY_USUARIO, usuarioAntiguo)
            }
        }
        antiguas.edit(commit = true) { clear() }
        context.deleteSharedPreferences(ARCHIVO_SIN_CIFRAR)
    }

    private companion object {
        const val ARCHIVO = "sesion_peaje_cifrada"
        const val ARCHIVO_SIN_CIFRAR = "sesion_peaje"
        const val KEY_TOKEN = "access_token"
        const val KEY_USUARIO = "usuario"
        const val KEY_RECARGAS = "recargas_pendientes"

        fun abrirCifradas(context: Context): SharedPreferences {
            fun crear(): SharedPreferences {
                val claveMaestra = MasterKey.Builder(context)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                return EncryptedSharedPreferences.create(
                    context,
                    ARCHIVO,
                    claveMaestra,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                )
            }
            return try {
                crear()
            } catch (e: Exception) {
                // La clave del Keystore se perdió (ej. se borraron credenciales del teléfono): el archivo
                // ya no se puede descifrar. Se descarta y el usuario vuelve a iniciar sesión.
                Log.w("SessionManager", "No se pudo abrir la sesión cifrada; se descarta", e)
                context.deleteSharedPreferences(ARCHIVO)
                crear()
            }
        }
    }
}
