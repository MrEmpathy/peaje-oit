package com.peaje.app

import android.app.Application
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.peaje.app.data.ColaRecargas
import com.peaje.app.data.ConfigServidor
import com.peaje.app.data.PeajeRepository
import com.peaje.app.data.SincronizarRecargasWorker
import com.peaje.app.data.SessionManager
import com.peaje.app.data.remote.ApiClient
import com.peaje.app.nfc.EstadoNfc
import com.peaje.app.ui.login.LoginViewModel
import com.peaje.app.ui.pago.PagoNfcViewModel
import com.peaje.app.ui.password.CambiarPasswordViewModel
import com.peaje.app.ui.principal.PrincipalViewModel
import com.peaje.app.ui.recarga.RecargaViewModel
import com.peaje.app.ui.registro.RegistroViewModel

/** Punto único donde se crean las dependencias compartidas de la app. */
class PeajeApplication : Application() {

    lateinit var repositorio: PeajeRepository
        private set

    lateinit var configServidor: ConfigServidor
        private set

    /** Fábrica para crear cualquier ViewModel de la app con viewModel(factory = ...). */
    val viewModelFactory by lazy {
        viewModelFactory {
            initializer { LoginViewModel(repositorio, configServidor) }
            initializer { RegistroViewModel(repositorio) }
            initializer { PrincipalViewModel(repositorio) }
            initializer { RecargaViewModel(repositorio) }
            initializer { CambiarPasswordViewModel(repositorio) }
            initializer { PagoNfcViewModel(repositorio) { EstadoNfc.de(this@PeajeApplication) } }
        }
    }

    override fun onCreate() {
        super.onCreate()
        // El límite de intentos ahora lo lleva el servidor; se borra el contador local de versiones anteriores.
        deleteSharedPreferences("intentos_login")
        configServidor = ConfigServidor(this, BuildConfig.API_BASE_URL)
        val session = SessionManager(this)
        val cola = ColaRecargas(session.almacenRecargas)
        repositorio = PeajeRepository(
            ApiClient.crear(servidor = { configServidor.url }, token = { session.token }),
            session,
            cola,
            programarSincronizacion = { SincronizarRecargasWorker.programar(this) },
        )
        // Recargas que quedaron sin enviar en una ejecución anterior (se cerró la app sin conexión).
        if (cola.pendientes.value.isNotEmpty()) SincronizarRecargasWorker.programar(this)
    }
}
