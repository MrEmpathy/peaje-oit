package com.peaje.app.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.peaje.app.PeajeApplication
import java.util.concurrent.TimeUnit

/**
 * Reenvía las recargas pendientes cuando el teléfono vuelve a tener conexión.
 *
 * WorkManager espera a que haya red (restricción CONNECTED) y ejecuta el trabajo aunque la app esté cerrada
 * o el teléfono se haya reiniciado. Si el servidor todavía no responde, se reintenta con espera exponencial.
 */
class SincronizarRecargasWorker(contexto: Context, parametros: WorkerParameters) :
    CoroutineWorker(contexto, parametros) {

    override suspend fun doWork(): Result {
        val repositorio = (applicationContext as PeajeApplication).repositorio
        val todoEnviado = repositorio.sincronizarPendientes()
        if (todoEnviado) repositorio.refrescarUsuario()
        return if (todoEnviado) Result.success() else Result.retry()
    }

    companion object {
        private const val NOMBRE = "sincronizar_recargas"

        fun programar(contexto: Context) {
            val trabajo = OneTimeWorkRequestBuilder<SincronizarRecargasWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .build()
            // KEEP: si ya hay uno esperando, ese mismo enviará también las recargas nuevas.
            WorkManager.getInstance(contexto).enqueueUniqueWork(NOMBRE, ExistingWorkPolicy.KEEP, trabajo)
        }
    }
}
