package com.example.startup

import android.content.Context
import com.example.data.work.ProgramadorColaEventosAprendizaje

data class EstadoColaEventosAprendizaje(
    val eventosPendientesEncolados: Boolean
)

/**
 * Ejecuta manualmente la programación de la cola después de inicializar Room.
 *
 * No implementa androidx.startup.Initializer porque esta tarea se invoca explícitamente
 * desde CoordinadorInicioDiferido y no debe formar parte del descubrimiento del manifest.
 */
object ColaEventosAprendizajeInitializer {
    fun inicializar(context: Context): EstadoColaEventosAprendizaje {
        val queued = ProgramadorColaEventosAprendizaje.solicitarEnvio(context.applicationContext)
        return EstadoColaEventosAprendizaje(eventosPendientesEncolados = queued)
    }
}
