package com.example

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.local.AlmacenBloqueoTransferencia
import com.example.data.local.AlmacenPreferenciasUsuario
import com.example.data.observability.MonitorErrores
import com.example.data.remote.AuthUser
import com.example.data.remote.ClienteHttpElegan
import com.example.data.remote.MobileSession
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.attemptAutoSignIn
import com.example.ui.auth.signOutUser
import com.example.ui.viewmodel.CatalogoViewModel
import com.example.ui.viewmodel.rememberEleganViewModelFactory
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val MAX_SPLASH_CONTENT_WAIT_MS = 12_000L

@Composable
fun MainApp(
    onAppReady: () -> Unit = {}
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val viewModelFactory = rememberEleganViewModelFactory()
    // Se instancia al nivel de MainApp para precargar categorías y anuncios en paralelo
    // mientras se valida la sesión detrás del splash screen.
    val catalogoViewModel: CatalogoViewModel = viewModel(factory = viewModelFactory)

    var hasPendingTransferLock by remember { mutableStateOf(false) }
    var currentUser by remember { mutableStateOf<AuthUser?>(null) }
    var isSessionReady by remember { mutableStateOf(false) }
    var isGuest by remember { mutableStateOf(false) }
    var isAppContentReady by remember { mutableStateOf(false) }
    var hasNotifiedNativeSplash by remember { mutableStateOf(false) }
    var cameFromAuthScreen by remember { mutableStateOf(false) }

    fun notifyNativeSplashReady() {
        if (!hasNotifiedNativeSplash) {
            hasNotifiedNativeSplash = true
            onAppReady()
        }
    }

    LaunchedEffect(Unit) {
        val cachedUser = MobileSession.userAsync(context)
        val preferenciasUsuario = AlmacenPreferenciasUsuario.leerPreferencias(context)
        val pendingLock = AlmacenBloqueoTransferencia.tieneBloqueoActivoAsync(context)
        val userHasTransferLock = if (cachedUser != null) {
            AlmacenBloqueoTransferencia.cargarAsync(context, cachedUser.id) != null
        } else {
            false
        }

        hasPendingTransferLock = pendingLock
        if (cachedUser == null) {
            // El modo invitado también es una sesión de navegación persistente:
            // restaurarlo evita enviar al login a quien ya había elegido continuar como invitado.
            isGuest = preferenciasUsuario.isGuestMode
            isSessionReady = true
        } else {
            if (userHasTransferLock) {
                currentUser = cachedUser
                isSessionReady = true
            }
            attemptAutoSignIn(
                context = context,
                onAuthSuccess = {
                    coroutineScope.launch {
                        currentUser = MobileSession.userAsync(context) ?: cachedUser
                        isSessionReady = true
                    }
                },
                onUnauthenticated = {
                    currentUser = null
                    isSessionReady = true
                },
                scope = coroutineScope
            )
        }
    }

    LaunchedEffect(Unit) {
        ClienteHttpElegan.eventosSesionExpirada.collect {
            if (currentUser != null) {
                currentUser = null
                isGuest = false
                isAppContentReady = false
                catalogoViewModel.clearPersonalizationCaches(resetInitialResolution = true)
                AlmacenPreferenciasUsuario.guardarModoInvitado(context, false)
            }
        }
    }

    val activity = context as? Activity
    val isAppContentVisible = isSessionReady && (currentUser != null || isGuest)
    val isAuthScreenVisible = isSessionReady && currentUser == null && !isGuest

    LaunchedEffect(isAuthScreenVisible) {
        if (isAuthScreenVisible) {
            isAppContentReady = false
            cameFromAuthScreen = true
            notifyNativeSplashReady()
        }
    }

    LaunchedEffect(isAppContentVisible) {
        if (isAppContentVisible && !isAppContentReady) {
            delay(MAX_SPLASH_CONTENT_WAIT_MS)
            if (!isAppContentReady) {
                isAppContentReady = true
                notifyNativeSplashReady()
            }
        }
    }

    LaunchedEffect(currentUser, isAppContentVisible) {
        MonitorErrores.actualizarUsuario(currentUser?.id, currentUser?.role)
        if (!isAppContentVisible) {
            activity?.window?.let { window ->
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                if (!controller.isAppearanceLightStatusBars) {
                    controller.isAppearanceLightStatusBars = true
                }
                if (!controller.isAppearanceLightNavigationBars) {
                    controller.isAppearanceLightNavigationBars = true
                }
            }
        }
    }

    when {
        !isSessionReady -> {
            if (hasPendingTransferLock) {
                BackHandler(enabled = true) { }
            }
            PantallaSplashElegan(mostrarIndicadorCarga = false)
        }
        currentUser == null && !isGuest -> {
            AuthScreen(
                onAuthSuccess = {
                    isGuest = false
                    isAppContentReady = false
                    catalogoViewModel.clearPersonalizationCaches(resetInitialResolution = true)
                    catalogoViewModel.loadHomeRecommendations(forceRefresh = true)
                    catalogoViewModel.loadCatalogRecommendations(category = null, forceRefresh = true)
                    coroutineScope.launch {
                        AlmacenPreferenciasUsuario.guardarModoInvitado(context, false)
                        currentUser = MobileSession.userAsync(context)
                    }
                },
                onGuestContinue = {
                    isAppContentReady = false
                    isGuest = true
                    catalogoViewModel.clearPersonalizationCaches(resetInitialResolution = true)
                    catalogoViewModel.loadHomeRecommendations(forceRefresh = true)
                    catalogoViewModel.loadCatalogRecommendations(category = null, forceRefresh = true)
                    coroutineScope.launch {
                        AlmacenPreferenciasUsuario.guardarModoInvitado(context, true)
                    }
                }
            )
        }
        else -> {
            Box(modifier = Modifier.fillMaxSize()) {
                AppContent(
                    viewModelFactory = viewModelFactory,
                    catalogoViewModel = catalogoViewModel,
                    isAuthenticated = currentUser != null,
                    onInitialContentReady = {
                        isAppContentReady = true
                        notifyNativeSplashReady()
                    },
                    onAuthenticated = {
                        isGuest = false
                        coroutineScope.launch {
                            AlmacenPreferenciasUsuario.guardarModoInvitado(context, false)
                            currentUser = MobileSession.userAsync(context)
                        }
                    },
                    onSignOut = {
                        catalogoViewModel.clearPersonalizationCaches(resetInitialResolution = true)
                        if (isGuest) {
                            isGuest = false
                            isAppContentReady = false
                            coroutineScope.launch {
                                AlmacenPreferenciasUsuario.guardarModoInvitado(context, false)
                            }
                        } else {
                            signOutUser(
                                context = context,
                                onSignOutComplete = {
                                    currentUser = null
                                    isAppContentReady = false
                                },
                                scope = coroutineScope
                            )
                        }
                    },
                    onAccountDeleted = {
                        catalogoViewModel.clearPersonalizationCaches(resetInitialResolution = true)
                        currentUser = null
                        isGuest = false
                        isAppContentReady = false
                        coroutineScope.launch {
                            AlmacenBloqueoTransferencia.limpiarAsync(context)
                            AlmacenPreferenciasUsuario.limpiarPreferencias(context, conservarVisitorId = false)
                        }
                    }
                )

                val mostrarSplashSobreContenido = !isAppContentReady
                if (mostrarSplashSobreContenido && hasPendingTransferLock) {
                    BackHandler(enabled = true) { }
                }

                AnimatedVisibility(
                    visible = mostrarSplashSobreContenido,
                    enter = EnterTransition.None,
                    exit = if (cameFromAuthScreen) {
                        fadeOut(animationSpec = tween(durationMillis = 240))
                    } else {
                        ExitTransition.None
                    }
                ) {
                    PantallaSplashElegan(mostrarIndicadorCarga = cameFromAuthScreen)
                }
            }
        }
    }
}