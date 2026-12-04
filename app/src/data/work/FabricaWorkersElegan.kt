package com.example.data.work

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.example.data.local.EleganDatabase
import com.example.data.remote.ApiAutenticacionMovil
import com.example.data.remote.EleganAuthApi

/** Fábrica de los workers operativos que conservan colas locales pendientes. */
class FabricaWorkersElegan internal constructor(
    private val apiProvider: () -> EleganAuthApi = { ApiAutenticacionMovil.service },
    private val databaseProvider: (Context) -> EleganDatabase = { ctx ->
        EleganDatabase.getInstance(ctx.applicationContext)
    }
) : WorkerFactory() {

    constructor() : this(
        apiProvider = { ApiAutenticacionMovil.service },
        databaseProvider = { ctx -> EleganDatabase.getInstance(ctx.applicationContext) }
    )

    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters
    ): ListenableWorker? = when (workerClassName) {
        EnviadorEventosAprendizajeWorker::class.java.name -> EnviadorEventosAprendizajeWorker(
            appContext = appContext,
            workerParams = workerParameters,
            apiProvider = apiProvider,
            databaseProvider = { databaseProvider(appContext) }
        )
        else -> null
    }
}
