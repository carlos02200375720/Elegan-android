package com.example.data.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.data.observability.MonitorErrores
import java.util.concurrent.TimeUnit

/** Programa el drenaje durable de eventos analíticos guardados en Room. */
object ProgramadorColaEventosAprendizaje {
    const val UNIQUE_WORK_NAME = "elegan_learning_events_upload"
    const val TAG = "elegan_learning_events"

    fun solicitarEnvio(context: Context?): Boolean {
        if (context == null) return false
        return runCatching {
            val request = OneTimeWorkRequestBuilder<EnviadorEventosAprendizajeWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag(TAG)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                request
            )
            true
        }.onFailure { error ->
            MonitorErrores.registrarAdvertencia(
                tag = "ColaEventosAprendizaje",
                mensaje = "No se pudo programar el envío de eventos pendientes; permanecen guardados en Room.",
                error = error
            )
        }.getOrDefault(false)
    }
}
