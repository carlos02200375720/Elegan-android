package com.example.data.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.data.local.EleganDatabase
import com.example.data.remote.ApiAutenticacionMovil
import com.example.data.remote.EleganAuthApi
import com.example.data.remote.MobileSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import retrofit2.HttpException

private fun formatOccurredAt(epochMs: Long): String =
    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }.format(Date(epochMs))

/**
 * Drena la cola Room en lotes. Los eventId no se regeneran al reintentar:
 * si el servidor recibió el lote pero se perdió la respuesta, su clave idempotente
 * permite repetir la petición sin crear eventos duplicados.
 */
class EnviadorEventosAprendizajeWorker internal constructor(
    appContext: Context,
    workerParams: WorkerParameters,
    private val apiProvider: () -> EleganAuthApi,
    private val databaseProvider: () -> EleganDatabase
) : CoroutineWorker(appContext, workerParams) {

    constructor(appContext: Context, workerParams: WorkerParameters) : this(
        appContext,
        workerParams,
        { ApiAutenticacionMovil.service },
        { EleganDatabase.getInstance(appContext.applicationContext) }
    )

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val dao = databaseProvider().pendingLearningEventDao()
        var activeBatch: List<com.example.data.local.PendingLearningEventEntity> = emptyList()
        try {
            var sentBatches = 0
            while (sentBatches < MAX_BATCHES_PER_RUN) {
                val first = dao.oldestEvent() ?: return@withContext Result.success()
                val batch = dao.getBatch(first.visitorId, first.userId, BATCH_SIZE)
                if (batch.isEmpty()) continue
                activeBatch = batch

                val currentUserId = MobileSession.userId(applicationContext)
                val token = if (first.userId != null && first.userId == currentUserId) {
                    MobileSession.token(applicationContext)
                        ?.takeIf { it.isNotBlank() && !it.startsWith("local_session_") }
                } else null

                val events = batch.map { event ->
                    buildMap<String, Any?> {
                        put("eventId", event.eventId)
                        put("eventType", event.eventType)
                        event.productId?.let { put("productId", it) }
                        event.categoryId?.let { put("categoryId", it) }
                        event.placement?.let { put("placement", it) }
                        event.source?.let { put("source", it) }
                        event.position?.let { put("position", it) }
                        event.queryLength?.let { put("queryLength", it) }
                        put("sessionId", event.sessionId)
                        put("occurredAt", formatOccurredAt(event.createdAt))
                        event.modelVersion?.let { put("modelVersion", it) }
                        event.recommendationRequestId?.let { put("recommendationRequestId", it) }
                        event.impressionId?.let { put("impressionId", it) }
                    }
                }

                val pendingCount = dao.countPending()
                val oldestAgeSeconds = ((System.currentTimeMillis() - first.createdAt) / 1000L)
                    .coerceAtLeast(0L)
                apiProvider().recordLearningEvents(
                    authorization = token?.let { "Bearer $it" },
                    request = mapOf(
                        "visitorId" to first.visitorId,
                        "events" to events,
                        "queueDiagnostics" to mapOf(
                            "pendingCount" to pendingCount,
                            "oldestPendingAgeSeconds" to oldestAgeSeconds.coerceAtMost(2_592_000L),
                            "workerAttempt" to runAttemptCount.coerceAtMost(20),
                            "batchSize" to batch.size
                        )
                    )
                )
                dao.deleteByIds(batch.map { it.eventId })
                sentBatches += 1
            }

            if (dao.countPending() > 0) {
                ProgramadorColaEventosAprendizaje.solicitarEnvio(applicationContext)
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (http: HttpException) {
            reportQueueFailure(
                dao,
                if (http.code() >= 500) "http_server" else "http_client",
                http.code()
            )
            when {
                http.code() in RETRYABLE_HTTP_CODES || http.code() >= 500 ||
                    http.code() in AUTH_HTTP_CODES -> Result.retry()
                http.code() in PERMANENT_HTTP_CODES && activeBatch.isNotEmpty() -> {
                    val failedAt = System.currentTimeMillis()
                    val archived = activeBatch.map { event ->
                        com.example.data.local.FailedLearningEventEntity(
                            eventId = event.eventId,
                            eventType = event.eventType,
                            productId = event.productId,
                            categoryId = event.categoryId,
                            placement = event.placement,
                            source = event.source,
                            position = event.position,
                            queryLength = event.queryLength,
                            sessionId = event.sessionId,
                            visitorId = event.visitorId,
                            userId = event.userId,
                            modelVersion = event.modelVersion,
                            recommendationRequestId = event.recommendationRequestId,
                            impressionId = event.impressionId,
                            createdAt = event.createdAt,
                            failureType = "http_client",
                            httpStatus = http.code(),
                            failedAt = failedAt
                        )
                    }
                    try {
                        // Primero archiva; solo después elimina de la cola activa.
                        dao.archiveRejected(archived)
                        dao.deleteByIds(activeBatch.map { it.eventId })
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        return@withContext Result.retry()
                    }
                    if (dao.countPending() > 0) {
                        ProgramadorColaEventosAprendizaje.solicitarEnvio(applicationContext)
                    }
                    Result.success()
                }
                else -> Result.failure()
            }
        } catch (_: Throwable) {
            reportQueueFailure(dao, "network", null)
            Result.retry()
        }
    }

    private suspend fun reportQueueFailure(
        dao: com.example.data.local.PendingLearningEventDao,
        failureType: String,
        httpStatus: Int?
    ) {
        val oldest = dao.oldestEvent() ?: return
        val pendingCount = dao.countPending()
        val oldestAgeSeconds = ((System.currentTimeMillis() - oldest.createdAt) / 1000L)
            .coerceAtLeast(0L).coerceAtMost(2_592_000L)
        val request = mapOf(
            "failureType" to failureType,
            "httpStatus" to httpStatus,
            "queueDiagnostics" to mapOf(
                "pendingCount" to pendingCount,
                "oldestPendingAgeSeconds" to oldestAgeSeconds,
                "workerAttempt" to runAttemptCount.coerceAtMost(20),
                "batchSize" to 0
            )
        )
        try {
            apiProvider().recordLearningQueueDiagnostic(request)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // La telemetría nunca debe sustituir el resultado del envío original.
        }
    }

    companion object {
        const val BATCH_SIZE = 50
        private const val MAX_BATCHES_PER_RUN = 10
        private val RETRYABLE_HTTP_CODES = setOf(408, 425, 429)
        private val AUTH_HTTP_CODES = setOf(401, 403)
        private val PERMANENT_HTTP_CODES =
            (400..499).filterNot { it in RETRYABLE_HTTP_CODES || it in AUTH_HTTP_CODES }.toSet()
    }
}
