package com.example.data.remote

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Registra la presencia del usuario autenticado mientras la aplicación está en primer plano.
 *
 * El backend considera activa una presencia durante 120 segundos desde el último heartbeat.
 * Se renueva cada 45 segundos; al pasar a segundo plano deja de enviarse y el backend la
 * considera inactiva al vencer esa ventana. No depende de que Android permita ejecutar trabajo
 * en segundo plano ni interfiere con el WebSocket de eventos.
 */
internal class CoordinadorPresenciaUsuario private constructor(
    private val application: Application
) : Application.ActivityLifecycleCallbacks {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val actividadesEnPrimerPlano = MutableStateFlow(0)

    init {
        application.registerActivityLifecycleCallbacks(this)
        scope.launch {
            combine(
                MobileSession.observeSession(application),
                actividadesEnPrimerPlano
            ) { session, activities -> session.isAuthenticated && activities > 0 }
                .collectLatest { debeEnviar ->
                    if (debeEnviar) {
                        while (true) {
                            try {
                                ApiAutenticacionMovil.service.presenceHeartbeat()
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                Log.w(TAG, "No se pudo renovar la presencia del usuario.", error)
                            }
                            delay(INTERVALO_HEARTBEAT_MS)
                        }
                    }
                }
        }
    }

    override fun onActivityStarted(activity: Activity) {
        actividadesEnPrimerPlano.value += 1
    }

    override fun onActivityStopped(activity: Activity) {
        actividadesEnPrimerPlano.value =
            (actividadesEnPrimerPlano.value - 1).coerceAtLeast(0)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    companion object {
        private const val TAG = "EleganPresence"
        private const val INTERVALO_HEARTBEAT_MS = 45_000L

        @Volatile
        private var instancia: CoordinadorPresenciaUsuario? = null

        fun iniciar(application: Application) {
            if (instancia == null) {
                synchronized(this) {
                    if (instancia == null) {
                        instancia = CoordinadorPresenciaUsuario(application)
                    }
                }
            }
        }
    }
}
