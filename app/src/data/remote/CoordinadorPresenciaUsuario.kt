package com.example.data.remote

import android.app.Activity
import android.app.Application
import android.os.Bundle

/**
 * Comunica al WebSocket compartido si la aplicación está visible.
 * El socket envía los cambios de estado inmediatamente y renueva la presencia
 * cada 45 segundos mientras permanece en primer plano.
 */
internal class CoordinadorPresenciaUsuario private constructor(
    application: Application
) : Application.ActivityLifecycleCallbacks {

    private var actividadesIniciadas = 0

    init {
        application.registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityStarted(activity: Activity) {
        actividadesIniciadas += 1
        if (actividadesIniciadas == 1) {
            RealtimeEvents.setAppInForeground(true)
        }
    }

    override fun onActivityStopped(activity: Activity) {
        actividadesIniciadas = (actividadesIniciadas - 1).coerceAtLeast(0)
        if (actividadesIniciadas == 0) {
            RealtimeEvents.setAppInForeground(false)
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    companion object {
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
