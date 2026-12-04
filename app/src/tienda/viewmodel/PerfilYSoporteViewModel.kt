package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.SupportMessage
import com.example.data.model.UserProfile
import com.example.data.observability.MonitorErrores
import com.example.data.remote.AuthUser
import com.example.data.repository.EleganRepository
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * ViewModel dedicado a los flujos de Perfil, Sesión/Cuenta y Chat de Soporte Concierge.
 * Completamente libre de dependencias de `Context` o `AndroidViewModel`.
 */
class PerfilYSoporteViewModel(
    private val repository: EleganRepository,
    autoLoad: Boolean = true
) : ViewModel() {

    private val _sessionUser = MutableStateFlow<AuthUser?>(repository.currentSessionUser())
    private val _hasOlderMessages = MutableStateFlow(false)
    private val _loadingOlderMessages = MutableStateFlow(false)
    private val _messagesLoadError = MutableStateFlow<String?>(null)
    private val _olderMessagesError = MutableStateFlow<String?>(null)
    private val _sendMessageError = MutableStateFlow<String?>(null)
    val hasOlderMessages: StateFlow<Boolean> = _hasOlderMessages.asStateFlow()
    val isLoadingOlderMessages: StateFlow<Boolean> = _loadingOlderMessages.asStateFlow()
    val messagesLoadError: StateFlow<String?> = _messagesLoadError.asStateFlow()
    val olderMessagesError: StateFlow<String?> = _olderMessagesError.asStateFlow()
    val sendMessageError: StateFlow<String?> = _sendMessageError.asStateFlow()
    private var pendingSupportMessageFingerprint: String? = null
    private var pendingSupportMessageId: String? = null
    private var pendingSupportUploadedMediaUrl: String? = null
    val sessionUser: StateFlow<AuthUser?> = _sessionUser.asStateFlow()

    val messages: StateFlow<List<SupportMessage>> = repository.observeMessages()
        .catch { emit(emptyList()) }
        .stateIn(scope = viewModelScope, started = SharingStarted.Eagerly, initialValue = emptyList())

    val userProfile: StateFlow<UserProfile?> = repository.observeUserProfile()
        .catch { emit(null) }
        .stateIn(scope = viewModelScope, started = SharingStarted.Eagerly, initialValue = null)

    val profileLoadError: StateFlow<String?> = repository.observeProfileApiError()
        .map { error -> error?.userMessage }
        .stateIn(scope = viewModelScope, started = SharingStarted.Eagerly, initialValue = null)

    init {
        if (autoLoad) {
            refreshUserProfile()
            refreshMessages()
        }
    }

    fun refreshSessionUserSnapshot() {
        _sessionUser.value = repository.currentSessionUser()
    }

    fun clearSessionSnapshot() {
        _sessionUser.value = null
        _hasOlderMessages.value = false
        _loadingOlderMessages.value = false
        _messagesLoadError.value = null
        _olderMessagesError.value = null
        _sendMessageError.value = null
        pendingSupportMessageFingerprint = null
        pendingSupportMessageId = null
        pendingSupportUploadedMediaUrl = null
    }

    fun refreshUserProfile() {
        refreshSessionUserSnapshot()
        viewModelScope.launch {
            try {
                repository.refreshUserProfile()
                refreshSessionUserSnapshot()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MonitorErrores.registrarError(
                    "EleganPerfil",
                    "Error al sincronizar el perfil del usuario: ${e.message}",
                    e
                )
            }
        }
    }

    fun refreshMessages() {
        viewModelScope.launch {
            _messagesLoadError.value = null
            try {
                repository.refreshMessages()
                _hasOlderMessages.value = repository.hasOlderMessages()
                _messagesLoadError.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _messagesLoadError.value =
                    "No se pudieron cargar tus mensajes. Comprueba tu conexión e inténtalo de nuevo."
                MonitorErrores.registrarError(
                    "EleganSoporte",
                    "Error al sincronizar mensajes: ${e.message}",
                    e
                )
            }
        }
    }

    fun loadOlderMessages() {
        if (_loadingOlderMessages.value || !_hasOlderMessages.value) return
        viewModelScope.launch {
            _loadingOlderMessages.value = true
            _olderMessagesError.value = null
            try {
                repository.loadOlderMessages()
                _hasOlderMessages.value = repository.hasOlderMessages()
                _olderMessagesError.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _olderMessagesError.value =
                    "No se pudieron cargar los mensajes anteriores. Comprueba tu conexión e inténtalo de nuevo."
                MonitorErrores.registrarError(
                    "EleganSoporte",
                    "No se pudieron cargar mensajes anteriores: ${e.message}",
                    e
                )
            } finally {
                _loadingOlderMessages.value = false
            }
        }
    }

    fun sendSupportMessage(
        text: String,
        mediaUri: String = "",
        mediaType: String = "",
        onResult: (Boolean) -> Unit = {}
    ) {
        if (text.isBlank() && mediaUri.isBlank()) {
            onResult(false)
            return
        }
        val fingerprint = listOf(text.trim(), mediaUri.trim(), mediaType.trim()).joinToString("|")
        if (pendingSupportMessageFingerprint != fingerprint || pendingSupportMessageId == null) {
            pendingSupportMessageFingerprint = fingerprint
            pendingSupportMessageId = UUID.randomUUID().toString()
            pendingSupportUploadedMediaUrl = null
        }
        val clientMessageId = pendingSupportMessageId.orEmpty()
        viewModelScope.launch {
            var sent = false
            _sendMessageError.value = null
            try {
                var resolvedMediaUrl = mediaUri.trim()
                if (resolvedMediaUrl.startsWith("http://", ignoreCase = true)) {
                    _sendMessageError.value = "No se puede enviar un adjunto mediante una conexión HTTP no segura."
                    MonitorErrores.registrarError(
                        "EleganSoporte",
                        "Se bloqueó un adjunto de soporte con URL en texto plano (HTTP)."
                    )
                    return@launch
                }
                val isRemoteHttpsUrl = resolvedMediaUrl.startsWith("https://", ignoreCase = true)
                val isPrivateSupportPath = resolvedMediaUrl.startsWith("/api/movil/messages/media/support/")
                if (resolvedMediaUrl.isNotBlank() && !isRemoteHttpsUrl && !isPrivateSupportPath) {
                    resolvedMediaUrl = pendingSupportUploadedMediaUrl
                        ?: repository.uploadSupportAttachment(Uri.parse(resolvedMediaUrl)).also {
                            pendingSupportUploadedMediaUrl = it
                        }
                }
                if (resolvedMediaUrl.isNotBlank() &&
                    !resolvedMediaUrl.startsWith("https://", ignoreCase = true) &&
                    !resolvedMediaUrl.startsWith("/api/movil/messages/media/support/")
                ) {
                    _sendMessageError.value = "El adjunto no tiene una dirección segura válida. Vuelve a seleccionarlo."
                    MonitorErrores.registrarError(
                        "EleganSoporte",
                        "Se bloqueó el envío de un adjunto de soporte sin URL HTTPS válida."
                    )
                    return@launch
                }
                repository.sendSupportMessage(
                    text, resolvedMediaUrl, mediaType, viewModelScope, clientMessageId
                )
                sent = true
                _sendMessageError.value = null
                pendingSupportMessageFingerprint = null
                pendingSupportMessageId = null
                pendingSupportUploadedMediaUrl = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _sendMessageError.value =
                    e.message?.takeIf { it.isNotBlank() }
                        ?: "No se pudo enviar el mensaje. Inténtalo de nuevo."
                MonitorErrores.registrarError("EleganSoporte", "Error al enviar mensaje: ${e.message}", e)
            } finally {
                onResult(sent)
            }
        }
    }

    fun saveProfile(
        name: String,
        email: String,
        phone: String,
        address: String,
        city: String,
        onResult: (Result<Unit>) -> Unit
    ) {
        viewModelScope.launch {
            try {
                repository.saveUserProfile(name, email, phone, address, city)
                refreshSessionUserSnapshot()
                onResult(Result.success(Unit))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MonitorErrores.registrarError("EleganPerfil", "Error al guardar perfil en el backend.", e)
                onResult(Result.failure(e))
            }
        }
    }

    fun clearUserSessionData(
        onCleared: () -> Unit = {},
        onComplete: () -> Unit = {}
    ) {
        viewModelScope.launch {
            try {
                repository.clearUserSessionData()
                clearSessionSnapshot()
                onCleared()
                onComplete()
            } catch (e: CancellationException) {
                throw e
            } catch (error: Exception) {
                MonitorErrores.registrarError(
                    "EleganPerfil",
                    "No se pudieron limpiar los datos de la sesión.",
                    error
                )
                onComplete()
            }
        }
    }

    fun deleteAccount(
        onCleared: () -> Unit = {},
        onComplete: () -> Unit,
        onFailure: (String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                repository.deleteUserAccountData()
                clearSessionSnapshot()
                onCleared()
                onComplete()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MonitorErrores.registrarError("EleganPerfil", "Error al eliminar la cuenta.", e)
                onFailure(e.localizedMessage ?: "No se pudo eliminar la cuenta. Inténtalo de nuevo.")
            }
        }
    }
}
