package com.example.data.repository

import android.content.Context
import com.example.data.error.safeApiCall
import com.example.data.model.SupportMessage
import com.example.data.model.resolveBackendMediaUrl
import com.example.data.remote.ApiAutenticacionMovil
import com.example.data.remote.EleganAuthApi
import com.example.data.remote.MobileSession
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

internal class RepositorioMensajesSoporte(
    private val appContext: Context,
    private val apiProvider: () -> EleganAuthApi = { ApiAutenticacionMovil.service }
) {

    private val messagesList = CopyOnWriteArrayList<SupportMessage>()
    private val messagesFlow = MutableStateFlow<List<SupportMessage>>(emptyList())

    @Volatile
    private var initialized = false

    @Volatile
    private var nextMessagesCursor: String? = null

    @Volatile
    private var hasMoreMessages = false

    fun hasOlderMessages(): Boolean = hasMoreMessages

    private fun activeBackendToken(): String? {
        return MobileSession.token(appContext)?.takeIf {
            it.isNotBlank() && !it.startsWith("local_session_")
        }
    }

    private fun welcomeMessage(): SupportMessage = SupportMessage(
        id = "welcome",
        userId = optionalUserId(appContext).orEmpty(),
        sender = "support",
        senderName = "Concierge Elegan",
        text = "¡Bienvenido a Elegan! Soy tu asesor personal de estilo y compras. ¿En qué podemos ayudarte hoy?"
    )

    private fun ensureInitialized() {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            if (messagesList.isEmpty()) {
                messagesList.add(welcomeMessage())
            }
            messagesFlow.value = messagesList.toList()
            initialized = true
        }
    }

    fun observeMessages(): Flow<List<SupportMessage>> = flow {
        ensureInitialized()
        messagesFlow.collect { emit(it) }
    }

    suspend fun refreshMessages(): List<SupportMessage> {
        ensureInitialized()
        val token = activeBackendToken() ?: run {
            nextMessagesCursor = null
            hasMoreMessages = false
            return messagesList.toList()
        }
        return safeApiCall(
            tag = "EleganMessages",
            operation = "refreshMessages"
        ) {
            val response = apiProvider().getMessages(
                authorization = "Bearer $token",
                limit = 100,
                cursor = null
            )
            val recentMessages = extractMessagesJson(
                response,
                optionalUserId(appContext).orEmpty()
            ).distinctBy { it.id }
            nextMessagesCursor = response["nextCursor"] as? String
            hasMoreMessages = response["hasMore"] as? Boolean ?: false

            synchronized(this) {
                messagesList.clear()
                if (recentMessages.isEmpty()) {
                    messagesList.add(welcomeMessage())
                } else {
                    messagesList.addAll(recentMessages)
                }
                messagesFlow.value = messagesList.toList()
            }
            messagesList.toList()
        }.getOrThrow()
    }

    suspend fun loadOlderMessages(): List<SupportMessage> {
        val token = activeBackendToken() ?: return messagesList.toList()
        val cursor = nextMessagesCursor?.takeIf { it.isNotBlank() }
            ?: return messagesList.toList()
        return safeApiCall(
            tag = "EleganMessages",
            operation = "loadOlderMessages"
        ) {
            val response = apiProvider().getMessages(
                authorization = "Bearer $token",
                limit = 100,
                cursor = cursor
            )
            val olderMessages = extractMessagesJson(
                response,
                optionalUserId(appContext).orEmpty()
            )
            val merged = (olderMessages + messagesList.filter { it.id != "welcome" })
                .distinctBy { it.id }
                .sortedWith(
                    compareBy<SupportMessage> { it.createdAt.orEmpty() }
                        .thenBy { it.id }
                )
            nextMessagesCursor = response["nextCursor"] as? String
            hasMoreMessages = response["hasMore"] as? Boolean ?: false
            synchronized(this) {
                messagesList.clear()
                if (merged.isEmpty()) {
                    messagesList.add(welcomeMessage())
                } else {
                    messagesList.addAll(merged)
                }
                messagesFlow.value = messagesList.toList()
            }
            messagesList.toList()
        }.getOrThrow()
    }

    suspend fun sendSupportMessage(
        text: String,
        mediaUri: String = "",
        mediaType: String = "",
        @Suppress("UNUSED_PARAMETER") scope: CoroutineScope,
        clientMessageId: String = UUID.randomUUID().toString()
    ) = withContext(Dispatchers.IO) {
        ensureInitialized()
        val clean = text.trim()
        val cleanMedia = mediaUri.trim()
        require((clean.isNotEmpty() && clean.length <= 4000) || cleanMedia.isNotEmpty()) {
            "Escribe un mensaje o adjunta una imagen o vídeo."
        }
        val token = activeBackendToken()
            ?: throw IllegalStateException("Debes iniciar sesión para contactar con soporte.")

        val isPrivateSupportPath = cleanMedia.startsWith("/api/movil/messages/media/support/")
        if (cleanMedia.isNotBlank() &&
            !cleanMedia.startsWith("https://", ignoreCase = true) &&
            !isPrivateSupportPath
        ) {
            throw IllegalArgumentException("El adjunto debe ser HTTPS o una ruta privada de soporte válida.")
        }

        val payload = mutableMapOf<String, Any?>(
            "text" to clean,
            "clientMessageId" to clientMessageId
        )
        if (cleanMedia.isNotBlank()) {
            payload["mediaUrl"] = cleanMedia
            payload["mediaType"] = if (mediaType.equals("video", ignoreCase = true)) "video" else "image"
        }

        apiProvider().sendMessage(
            authorization = "Bearer $token",
            request = payload
        )
        // El HTTP 201 confirma la persistencia. La recarga es auxiliar: un fallo
        // posterior de lectura no debe convertir un envío confirmado en un falso error.
        try {
            refreshMessages()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // El envío ya fue confirmado por el servidor; la resincronización se reintentará por WebSocket.
        }
    }

    private fun generarRespuestaSoporte(clean: String, mediaUrl: String): String {
        val normalized = clean.lowercase()
        return when {
            clean.isEmpty() && mediaUrl.isNotEmpty() ->
                "Hemos recibido tu archivo multimedia. Un asesor de Elegan lo revisará enseguida para ayudarte."
            normalized.contains("envio") || normalized.contains("entrega") ->
                "Gracias por tu consulta. Nuestro equipo de Elegan te ayudará con la información de entrega de tu pedido."
            normalized.contains("talla") || normalized.contains("medida") ->
                "Gracias por escribirnos. Nuestro equipo puede orientarte con las tallas y medidas disponibles."
            normalized.contains("devolucion") || normalized.contains("cambio") ->
                "Recibimos tu consulta sobre cambios o devoluciones. Un asesor de Elegan te dará seguimiento."
            normalized.contains("descuento") || normalized.contains("promocion") ->
                "Gracias por consultar nuestras promociones. Revisa los anuncios y ofertas vigentes en la tienda."
            else ->
                "Gracias por comunicarte con Elegan. Hemos recibido tu consulta y nuestro equipo te dará seguimiento."
        }
    }

    fun clearUserData() {
        messagesList.clear()
        messagesFlow.value = emptyList()
        nextMessagesCursor = null
        hasMoreMessages = false
        initialized = false
    }
}

internal fun extractMessagesJson(response: Map<String, Any?>, fallbackUserId: String): List<SupportMessage> {
    val rawList = (response["items"] as? List<*>)
        ?: (response["messages"] as? List<*>)
        ?: (response["data"] as? List<*>)
        ?: (response["item"] as? Map<*, *>)?.let { listOf(it) }
        ?: return emptyList()

    return rawList.mapIndexedNotNull { index, entry ->
        val map = entry as? Map<*, *> ?: return@mapIndexedNotNull null
        val id = firstMsgString(map, "id", "_id").ifBlank { "msg_$index" }
        val text = firstMsgString(map, "text", "message", "body", "content")
        val mediaUrl = firstMsgString(map, "mediaUrl", "media_url", "attachmentUrl", "attachment_url")
            .let(::resolveBackendMediaUrl)
        if (text.isBlank() && mediaUrl.isBlank()) return@mapIndexedNotNull null

        val rawSender = firstMsgString(map, "sender", "role", "from").lowercase()
        val sender = if (rawSender == "support" || rawSender == "admin" || rawSender == "superadmin") {
            "support"
        } else {
            "user"
        }
        SupportMessage(
            id = id,
            userId = firstMsgString(map, "userId", "user_id").ifBlank { fallbackUserId },
            sender = sender,
            senderName = firstMsgString(map, "senderName", "sender_name").ifBlank {
                if (sender == "support") "Elegan Concierge" else "Cliente"
            },
            text = text,
            mediaUrl = mediaUrl,
            mediaType = firstMsgString(map, "mediaType", "media_type"),
            createdAt = firstMsgString(map, "createdAt", "created_at").ifBlank { null }
        )
    }
}

private fun firstMsgString(map: Map<*, *>, vararg keys: String): String {
    for (key in keys) {
        val v = (map[key] as? String)?.trim()
        if (!v.isNullOrBlank()) return v
    }
    return ""
}
