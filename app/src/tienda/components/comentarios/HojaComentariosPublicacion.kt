package com.example.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.model.Product
import com.example.data.model.PublicationComment
import com.example.data.model.productId
import com.example.data.model.productName
import com.example.ui.components.EleganBottomPanel
import com.example.ui.components.EleganNotificationHost
import com.example.ui.components.EleganNotificationState

@Composable
fun PublicationCommentsBottomSheet(
    product: Product,
    displayName: String,
    comments: List<PublicationComment>,
    currentUserId: String = "",
    isAuthenticated: Boolean = true,
    onRequireAuth: (String, () -> Unit) -> Unit = { _, action -> action() },
    onDismiss: () -> Unit,
    onSubmitComment: (String, String, String, (Result<Unit>) -> Unit) -> Unit,
    onReportComment: (String, (Result<Unit>) -> Unit) -> Unit = { _, onResult -> onResult(Result.success(Unit)) },
    onBlockUser: (String, (Result<Unit>) -> Unit) -> Unit = { _, onResult -> onResult(Result.success(Unit)) }
) {
    val commentsNotifier = remember { EleganNotificationState() }
    var newCommentText by remember { mutableStateOf("") }
    var isSubmitting by remember { mutableStateOf(false) }
    var blockedUserIds by remember { mutableStateOf(setOf<String>()) }
    var pendingBlock by remember { mutableStateOf<PublicationComment?>(null) }

    fun dispatchComment(trimmed: String, authorName: String) {
        isSubmitting = true
        newCommentText = ""
        onSubmitComment(product.productId(), authorName, trimmed) { result ->
            isSubmitting = false
            if (result.isSuccess) {
                commentsNotifier.show("Comentario publicado")
            } else {
                commentsNotifier.show("No se pudo publicar el comentario")
            }
        }
    }

    val submitCurrentComment = {
        val trimmed = newCommentText.trim()
        if (trimmed.isNotEmpty() && !isSubmitting) {
            if (!isAuthenticated) {
                onRequireAuth("Regístrate para comentar en las publicaciones.") {
                    dispatchComment(trimmed, displayName)
                }
            } else {
                dispatchComment(trimmed, displayName)
            }
        }
    }

    EleganBottomPanel(
        onDismiss = onDismiss,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = Color.White,
        scrimTestTag = "publication_comments_scrim",
        applyImePadding = true
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.55f)
                .testTag("publication_comments_bottom_sheet")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp)
            ) {
                CabeceraHojaComentarios(
                    productName = product.productName(),
                    onDismiss = onDismiss
                )
                ListaComentariosPublicacion(
                    comments = comments.filterNot { it.userId in blockedUserIds },
                    modifier = Modifier.weight(1f),
                    currentUserId = currentUserId,
                    onReport = { comment ->
                        if (!isAuthenticated) {
                            onRequireAuth("Inicia sesión para reportar comentarios.") {}
                        } else {
                            onReportComment(comment.id) { result ->
                                result.onSuccess {
                                    commentsNotifier.show("Reporte enviado para revisión")
                                }.onFailure { error ->
                                    commentsNotifier.show(error.message ?: "No se pudo enviar el reporte")
                                }
                            }
                        }
                    },
                    onBlock = { comment ->
                        if (!isAuthenticated) {
                            onRequireAuth("Inicia sesión para bloquear usuarios.") {}
                        } else {
                            pendingBlock = comment
                        }
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
                BarraEntradaComentario(
                    commentText = newCommentText,
                    onCommentTextChange = { newCommentText = it },
                    onSubmit = submitCurrentComment
                )
            }

            pendingBlock?.let { target ->
                AlertDialog(
                    onDismissRequest = { pendingBlock = null },
                    title = { Text("Bloquear usuario") },
                    text = { Text("Dejarás de ver los comentarios de este usuario en las publicaciones.") },
                    confirmButton = {
                        TextButton(onClick = {
                            pendingBlock = null
                            onBlockUser(target.userId) { result ->
                                result.onSuccess {
                                    blockedUserIds = blockedUserIds + target.userId
                                    commentsNotifier.show("Usuario bloqueado")
                                }.onFailure { error ->
                                    commentsNotifier.show(error.message ?: "No se pudo bloquear al usuario")
                                }
                            }
                        }) { Text("Bloquear") }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingBlock = null }) { Text("Cancelar") }
                    }
                )
            }

            EleganNotificationHost(
                state = commentsNotifier,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 76.dp)
            )
        }
    }
}
