package com.example.data.repository

import android.content.Context
import com.example.data.error.ApiParsingException
import com.example.data.error.ErrorApi
import com.example.data.error.safeApiCall
import com.example.data.model.PublicationComment
import com.example.data.remote.ApiAutenticacionMovil
import com.example.data.remote.MobileSession
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

internal class RepositorioComentarios(
    private val appContext: Context,
    private val statsRepo: RepositorioEstadisticasPublicaciones,
    private val apiProvider: () -> com.example.data.remote.EleganAuthApi = { ApiAutenticacionMovil.service },
    private val tokenProvider: (() -> String?)? = null
) {
    private val commentsCache = ConcurrentHashMap<String, MutableList<PublicationComment>>()
    private val commentsUpdated = MutableSharedFlow<String>(extraBufferCapacity = 32)

    private fun activeBackendToken(): String? {
        val raw = if (tokenProvider != null) {
            tokenProvider.invoke()
        } else {
            MobileSession.token(appContext)
        }
        return raw?.takeIf {
            it.isNotBlank() && !it.startsWith("local_session_")
        }
    }

    fun observePublicationComments(productId: String): Flow<List<PublicationComment>> = flow {
        require(productId.isNotBlank())
        val list = commentsCache.computeIfAbsent(productId) { mutableListOf() }
        val initialCached = synchronized(list) { list.toList() }
        if (initialCached.isNotEmpty()) {
            emit(initialCached)
        }
        refreshPublicationComments(productId)
        while (true) {
            emit(synchronized(list) { list.toList() })
            commentsUpdated.first { it == productId }
        }
    }

    suspend fun refreshPublicationComments(productId: String): List<PublicationComment> {
        require(productId.isNotBlank())
        val authHeader = activeBackendToken()?.let { "Bearer $it" }
        return safeApiCall(
            tag = "EleganComments",
            operation = "refreshPublicationComments",
            extras = mapOf("productId" to productId)
        ) {
            val response = apiProvider().getPublicationComments(
                authorization = authHeader,
                productId = productId
            )
            val remoteComments = extractPublicationComments(response)
            val list = commentsCache.computeIfAbsent(productId) { mutableListOf() }
            synchronized(list) {
                list.clear()
                list.addAll(remoteComments)
            }
            val count = parseCommentCount(response["commentsCount"])
                ?: parseCommentCount(response["comments_count"])
                ?: remoteComments.size.toLong()
            statsRepo.updateCommentsCount(productId, count)
            commentsUpdated.tryEmit(productId)
            remoteComments
        }.getOrElse { cachedComments(productId) }
    }

    suspend fun addPublicationComment(productId: String, displayName: String, text: String) =
        withContext(Dispatchers.IO) {
            val clean = text.trim()
            require(productId.isNotBlank() && clean.isNotEmpty() && clean.length <= 1000)

            val token = activeBackendToken()
                ?: throw ErrorApi.UnauthorizedError(userMessage = "Debes iniciar sesión para comentar.").toException()

            safeApiCall(
                tag = "EleganComments",
                operation = "addPublicationComment",
                extras = mapOf("productId" to productId)
            ) {
                val response = apiProvider().addPublicationComment(
                    authorization = "Bearer $token",
                    productId = productId,
                    request = mapOf("text" to clean)
                )
                val rawItem = response["item"] as? Map<*, *>
                    ?: throw ApiParsingException(
                        message = "El servidor no devolvió el comentario guardado.",
                        fieldOrContext = "comment.item"
                    )
                val savedComment = rawItem.toPublicationComment()
                    ?: throw ApiParsingException(
                        message = "La respuesta del comentario no es válida.",
                        fieldOrContext = "comment.payload"
                    )

                appendComment(savedComment)
                val count = parseCommentCount(response["commentsCount"])
                    ?: parseCommentCount(response["comments_count"])
                if (count != null) statsRepo.updateCommentsCount(productId, count)
                else statsRepo.incrementComments(productId)
            }.getOrThrow()
        }

    suspend fun reportComment(
        commentId: String,
        reason: String = "Contenido inapropiado"
    ) = withContext(Dispatchers.IO) {
        val cleanCommentId = commentId.trim()
        require(cleanCommentId.isNotBlank()) { "El comentario no es válido." }
        val token = activeBackendToken()
            ?: throw ErrorApi.UnauthorizedError(userMessage = "Inicia sesión para reportar.").toException()
        safeApiCall(
            tag = "EleganComments",
            operation = "reportComment",
            extras = mapOf("commentId" to cleanCommentId)
        ) {
            apiProvider().reportComment(
                authorization = "Bearer $token",
                commentId = cleanCommentId,
                request = mapOf("reason" to reason.trim().ifBlank { "Contenido inapropiado" })
            )
        }.getOrThrow()
    }

    suspend fun blockUser(userId: String) = withContext(Dispatchers.IO) {
        val cleanUserId = userId.trim()
        require(cleanUserId.isNotBlank()) { "El usuario no es válido." }
        val token = activeBackendToken()
            ?: throw ErrorApi.UnauthorizedError(userMessage = "Inicia sesión para bloquear.").toException()
        safeApiCall(
            tag = "EleganComments",
            operation = "blockUser",
            extras = mapOf("targetUserId" to cleanUserId)
        ) {
            apiProvider().blockUser(
                authorization = "Bearer $token",
                userId = cleanUserId
            )
        }.getOrThrow()
        commentsCache.forEach { (productId, list) ->
            val removed = synchronized(list) { list.removeAll { it.userId == cleanUserId } }
            if (removed) {
                commentsUpdated.tryEmit(productId)
            }
        }
    }

    private fun appendComment(comment: PublicationComment) {
        val list = commentsCache.computeIfAbsent(comment.productId) { mutableListOf() }
        synchronized(list) {
            list.removeAll { it.id == comment.id }
            list.add(comment)
        }
        commentsUpdated.tryEmit(comment.productId)
    }

    private fun cachedComments(productId: String): List<PublicationComment> {
        val list = commentsCache[productId] ?: return emptyList()
        return synchronized(list) { list.toList() }
    }
}

private fun parseCommentCount(raw: Any?): Long? = when (raw) {
    is Number -> raw.toLong().coerceAtLeast(0L)
    is String -> raw.trim().toLongOrNull()?.coerceAtLeast(0L)
    else -> null
}

internal fun extractPublicationComments(response: Map<String, Any?>): List<PublicationComment> {
    val items = response["items"] as? List<*> ?: return emptyList()
    return items.mapNotNull { (it as? Map<*, *>)?.toPublicationComment() }
}

private fun Map<*, *>.toPublicationComment(): PublicationComment? {
    fun string(vararg keys: String): String {
        keys.forEach { key ->
            val value = this[key]?.toString()?.trim()
            if (!value.isNullOrBlank()) return value
        }
        return ""
    }

    val id = string("id", "_id")
    val productId = string("productId", "product_id")
    val text = string("text", "content")
    if (id.isBlank() || productId.isBlank() || text.isBlank()) return null

    return PublicationComment(
        id = id,
        productId = productId,
        userId = string("userId", "user_id"),
        displayName = string("displayName", "display_name").ifBlank { "Cliente" },
        text = text,
        createdAt = string("createdAt", "created_at").ifBlank { null }
    )
}
