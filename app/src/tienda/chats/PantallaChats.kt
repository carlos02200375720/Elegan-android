package com.example.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.model.SupportMessage
import com.example.ui.theme.EleganIvory
import kotlinx.coroutines.launch

val supportQuestionsSuggestions = listOf(
    "¿Cuánto tarda el envío?",
    "¿Cómo elijo mi talla de camisa o blazer?",
    "¿Tienen algún cupón de descuento activo?",
    "¿Cómo gestiono una devolución o cambio?"
)

@Composable
fun ChatsScreen(
    messages: List<SupportMessage>,
    hasOlderMessages: Boolean = false,
    isLoadingOlderMessages: Boolean = false,
    olderMessagesError: String? = null,
    onLoadOlderMessages: () -> Unit = {},
    messagesLoadError: String? = null,
    onRetryMessages: () -> Unit = {},
    sendMessageError: String? = null,
    cartItemCount: Long = 0L,
    isAuthenticated: Boolean = true,
    onRequireAuth: (String, () -> Unit) -> Unit = { _, action -> action() },
    onNavigateToCart: () -> Unit = {},
    onSendMessage: (text: String, mediaUri: String, mediaType: String, onResult: (Boolean) -> Unit) -> Unit,
    onBack: () -> Unit = {}
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var inputText by remember { mutableStateOf("") }
    var pendingMediaUri by remember { mutableStateOf<Uri?>(null) }
    var pendingMediaType by remember { mutableStateOf("") }
    var sendingMessage by remember { mutableStateOf(false) }
    val reversedMessages = remember(messages) { messages.asReversed() }
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val isKeyboardOpen = WindowInsets.ime.getBottom(density) > 0
    var previousLatestMessageId by remember { mutableStateOf(messages.lastOrNull()?.id) }

    val mediaPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val mime = context.contentResolver.getType(uri).orEmpty()
            pendingMediaUri = uri
            pendingMediaType = if (mime.startsWith("video/")) "video" else "image"
        }
    }

    LaunchedEffect(messages.lastOrNull()?.id) {
        val latestId = messages.lastOrNull()?.id
        val hadPrevious = previousLatestMessageId != null
        if (hadPrevious && latestId != null && latestId != previousLatestMessageId) {
            if (listState.firstVisibleItemIndex <= 1) {
                listState.scrollToItem(0)
            }
        }
        previousLatestMessageId = latestId
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            CabeceraChatConcierge(
                cartItemCount = cartItemCount,
                onBack = onBack,
                onNavigateToCart = onNavigateToCart
            )
        },
        bottomBar = {
            BarraEntradaMensajeChat(
                inputText = inputText,
                onInputTextChange = { inputText = it },
                pendingMediaUri = pendingMediaUri,
                pendingMediaType = pendingMediaType,
                isKeyboardOpen = isKeyboardOpen,
                onOpenMediaPicker = {
                    val launchPicker = {
                        mediaPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                        )
                    }
                    if (!isAuthenticated) {
                        onRequireAuth("Regístrate para adjuntar fotos o videos en el chat.") {
                            launchPicker()
                        }
                    } else {
                        launchPicker()
                    }
                },
                onRemoveAttachment = {
                    pendingMediaUri = null
                    pendingMediaType = ""
                },
                onSend = {
                    val media = pendingMediaUri?.toString().orEmpty()
                    if (inputText.isNotBlank() || media.isNotBlank()) {
                        val textToSend = inputText
                        val mediaTypeToSend = pendingMediaType
                        val dispatchMessage = {
                            if (!sendingMessage) {
                                sendingMessage = true
                                onSendMessage(textToSend, media, mediaTypeToSend) { success ->
                                    sendingMessage = false
                                    if (success) {
                                        inputText = ""
                                        pendingMediaUri = null
                                        pendingMediaType = ""
                                        coroutineScope.launch {
                                            if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
                                                listState.animateScrollToItem(0)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (!isAuthenticated) {
                            onRequireAuth("Regístrate para chatear con Elegan Concierge.") {
                                dispatchMessage()
                            }
                        } else {
                            dispatchMessage()
                        }
                    }
                }
            )
        },
        containerColor = EleganIvory
    ) { padding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter
        ) {
            val isCompact = maxWidth < 350.dp
            val isWide = maxWidth >= 600.dp
            val horizontalPad = when {
                isCompact -> 10.dp
                isWide -> 24.dp
                else -> 16.dp
            }
            val maxBubbleWidth = (maxWidth * if (isWide) 0.68f else 0.78f).coerceIn(220.dp, 460.dp)

            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 760.dp)
                    .testTag("chats_screen"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(horizontal = horizontalPad, vertical = 12.dp)
            ) {
                items(reversedMessages, key = { it.id }) { msg ->
                    BurbujaMensajeChat(
                        msg = msg,
                        isCompact = isCompact,
                        maxBubbleWidth = maxBubbleWidth
                    )
                }
                if (isAuthenticated && !sendMessageError.isNullOrBlank()) {
                    item(key = "send_message_error") {
                        androidx.compose.foundation.layout.Column(
                            modifier = Modifier.fillMaxWidth().testTag("send_message_error"),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(sendMessageError)
                        }
                    }
                }
                if (isAuthenticated && !messagesLoadError.isNullOrBlank()) {
                    item(key = "messages_load_error") {
                        androidx.compose.foundation.layout.Column(
                            modifier = Modifier.fillMaxWidth().testTag("messages_load_error"),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(messagesLoadError)
                            TextButton(onClick = onRetryMessages) {
                                Text("Reintentar mensajes")
                            }
                        }
                    }
                }
                if (hasOlderMessages || isLoadingOlderMessages || !olderMessagesError.isNullOrBlank()) {
                    item(key = "load_older_support_messages") {
                        androidx.compose.foundation.layout.Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            if (!olderMessagesError.isNullOrBlank()) {
                                Text(
                                    olderMessagesError,
                                    modifier = Modifier.testTag("older_messages_error")
                                )
                            }
                            TextButton(
                                onClick = onLoadOlderMessages,
                                enabled = !isLoadingOlderMessages,
                                modifier = Modifier.fillMaxWidth().testTag("retry_older_messages")
                            ) {
                                Text(
                                    when {
                                        isLoadingOlderMessages -> "Cargando mensajes anteriores..."
                                        !olderMessagesError.isNullOrBlank() -> "Reintentar mensajes anteriores"
                                        else -> "Cargar mensajes anteriores"
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
