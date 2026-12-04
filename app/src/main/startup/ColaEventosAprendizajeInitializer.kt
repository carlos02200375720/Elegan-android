package com.example.startup

import android.content.Context
import androidx.startup.Initializer
import com.example.data.work.ProgramadorColaEventosAprendizaje

data class EstadoColaEventosAprendizaje(
    val eventosPendientesEncolados: Boolean
)

/** Encola únicamente la transmisión de eventos de aprendizaje ya pendientes. */
class ColaEventosAprendizajeInitializer : Initializer<EstadoColaEventosAprendizaje> {
    override fun create(context: Context): EstadoColaEventosAprendizaje {
        val queued = ProgramadorColaEventosAprendizaje.solicitarEnvio(context.applicationContext)
        return EstadoColaEventosAprendizaje(eventosPendientesEncolados = queued)
    }

    override fun dependencies(): List<Class<out Initializer<*>>> =
        listOf(BaseDatosLocalInitializer::class.java)
}
