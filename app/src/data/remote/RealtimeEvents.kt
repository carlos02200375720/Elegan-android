package com.example.data.remote

import android.os.Build
import com.example.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

data class RealtimeEvent(val collection: String, val operation: String)

object RealtimeEvents {
    private val client get() = ClienteHttpElegan.realtimeClient
    private val mutableEvents = MutableSharedFlow<RealtimeEvent>(replay = 1, extraBufferCapacity = 64)
    val events = mutableEvents.asSharedFlow()

    @Volatile private var connectionJob: Job? = null
    @Volatile private var activeSocket: WebSocket? = null
    @Volatile private var authenticatedConnection = false
    @Volatile private var appInForeground = false
    @Volatile private var hasConnectedBefore = false

    @Synchronized
    fun start(token: String?) {
        if ("robolectric".equals(Build.FINGERPRINT, ignoreCase = true)) return
        connectionJob?.cancel()
        authenticatedConnection = false
        activeSocket = null
        hasConnectedBefore = false
        connectionJob = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val retryDelayMs = AtomicLong(1000L)
            val base = BuildConfig.ELEGAN_API_BASE_URL.trimEnd('/')
                .replaceFirst(Regex("^https:", RegexOption.IGNORE_CASE), "wss:")
                .replaceFirst(Regex("^http:", RegexOption.IGNORE_CASE), "ws:")
            while (isActive) {
                val closed = CompletableDeferred<Unit>()
                val request = Request.Builder().url("$base/api/movil/events/ws").build()
                var socket: WebSocket? = null
                var presenceJob: Job? = null
                var heartbeatWatchdogJob: Job? = null
                val lastHeartbeatAt = AtomicLong(System.currentTimeMillis())
                try {
                    socket = client.newWebSocket(request, object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send(JSONObject().put("token", token.orEmpty()).toString())
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            runCatching {
                                val json = JSONObject(text)
                                when (json.optString("type")) {
                                    "connected" -> {
                                        // El servidor confirmó la autenticación del socket.
                                        activeSocket = webSocket
                                        authenticatedConnection = true
                                        lastHeartbeatAt.set(System.currentTimeMillis())
                                        retryDelayMs.set(1000L)
                                        enviarEstadoPresencia()
                                        if (hasConnectedBefore) emitirResincronizacionCompleta()
                                        hasConnectedBefore = true
                                    }
                                    "resync_required" -> {
                                        lastHeartbeatAt.set(System.currentTimeMillis())
                                        emitirResincronizacionCompleta()
                                    }
                                    "heartbeat" -> lastHeartbeatAt.set(System.currentTimeMillis())
                                    "data_changed" -> {
                                        lastHeartbeatAt.set(System.currentTimeMillis())
                                        mutableEvents.tryEmit(
                                            RealtimeEvent(
                                                collection = json.optString("collection"),
                                                operation = json.optString("operation")
                                            )
                                        )
                                    }
                                }
                            }
                        }

                        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                            if (activeSocket === webSocket) {
                                activeSocket = null
                                authenticatedConnection = false
                            }
                            if (!closed.isCompleted) closed.complete(Unit)
                        }

                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            if (activeSocket === webSocket) {
                                activeSocket = null
                                authenticatedConnection = false
                            }
                            if (!closed.isCompleted) closed.complete(Unit)
                        }
                    })
                    heartbeatWatchdogJob = launch {
                        while (isActive) {
                            delay(INTERVALO_WATCHDOG_MS)
                            if (System.currentTimeMillis() - lastHeartbeatAt.get() > TIMEOUT_HEARTBEAT_MS) {
                                socket?.cancel()
                                if (!closed.isCompleted) closed.complete(Unit)
                                break
                            }
                        }
                    }
                    presenceJob = launch {
                        while (isActive) {
                            delay(INTERVALO_PRESENCIA_MS)
                            if (appInForeground) enviarEstadoPresencia()
                        }
                    }
                    closed.await()
                } catch (_: Exception) {
                    // La conexión se reintenta sin bloquear el hilo principal.
                } finally {
                    presenceJob?.cancel()
                    heartbeatWatchdogJob?.cancel()
                    if (activeSocket === socket) {
                        activeSocket = null
                        authenticatedConnection = false
                    }
                    socket?.cancel()
                }
                if (isActive) {
                    delay(retryDelayMs.get())
                    retryDelayMs.updateAndGet { current -> (current * 2L).coerceAtMost(30000L) }
                }
            }
        }
    }

    private fun emitirResincronizacionCompleta() {
        listOf(
            "products",
            "store_categories",
            "announcements",
            "legal_documents",
            "orders",
            "cart",
            "supportMessages",
            "comments",
            "likes",
            "guardadas",
            "publication_shares",
            "coupons",
            "bank_accounts",
            "cash_on_delivery",
            "blocked_users",
            "usuarios"
        ).forEach { collection ->
            mutableEvents.tryEmit(RealtimeEvent(collection, "resync"))
        }
    }

    fun setAppInForeground(inForeground: Boolean) {
        if (appInForeground == inForeground) return
        appInForeground = inForeground
        enviarEstadoPresencia()
    }

    private fun enviarEstadoPresencia() {
        if (!authenticatedConnection) return
        val state = if (appInForeground) "foreground" else "background"
        activeSocket?.send(
            JSONObject()
                .put("type", "presence")
                .put("state", state)
                .toString()
        )
    }

    @Synchronized
    fun stop() {
        setAppInForeground(false)
        activeSocket?.close(1000, "CLIENT_STOPPED")
        connectionJob?.cancel()
        connectionJob = null
        activeSocket = null
        authenticatedConnection = false
    }

    private const val INTERVALO_PRESENCIA_MS = 45_000L
    private const val INTERVALO_WATCHDOG_MS = 30_000L
    private const val TIMEOUT_HEARTBEAT_MS = 65_000L
}
