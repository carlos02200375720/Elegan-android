package com.example.ui.components

import android.app.Activity
import android.content.ContextWrapper
import android.graphics.Color as AndroidColor
import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Panel inferior fijo sin gestos de arrastre para cerrar.
 * La única forma de cerrarlo es tocando el botón de cierre (X) dentro del contenido
 * o haciendo clic en el fondo oscurecido fuera del panel.
 *
 * Respeta automáticamente los insets reales de la barra de navegación nativa y el teclado (IME)
 * tomándolos tanto del Dialog como de la Activity anfitriona para evitar solapamientos.
 */
@Composable
fun EleganBottomPanel(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    containerColor: Color = Color.White,
    scrimColor: Color = Color.Black.copy(alpha = 0.36f),
    scrimTestTag: String = "elegan_bottom_panel_scrim",
    applyImePadding: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val density = LocalDensity.current
    val hostView = LocalView.current
    val hostRootInsets = ViewCompat.getRootWindowInsets(hostView)
    val hostNavBottomPx = maxOf(
        WindowInsets.navigationBars.getBottom(density),
        hostRootInsets?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
    )
    val hostStatusTopPx = maxOf(
        WindowInsets.statusBars.getTop(density),
        hostRootInsets?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
    )
    val hostImeBottomPx = maxOf(
        WindowInsets.ime.getBottom(density),
        hostRootInsets?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
    )

    val hostActivityWindow = remember(hostView) {
        var ctx = hostView.context
        while (ctx is ContextWrapper && ctx !is Activity) {
            ctx = ctx.baseContext
        }
        (ctx as? Activity)?.window
    }
    val hostLightStatusBars = remember(hostActivityWindow) {
        hostActivityWindow?.let { w ->
            WindowCompat.getInsetsController(w, w.decorView).isAppearanceLightStatusBars
        } ?: true
    }

    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        visible = true
    }

    val scrimAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "elegan_panel_scrim_alpha"
    )

    Dialog(
        onDismissRequest = {
            // Bloqueado intencionalmente: no se cierra con botón atrás ni gestos del sistema;
            // solo al tocar la X o al hacer clic fuera del panel.
        },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val dialogView = LocalView.current
        val dialogWindow = (dialogView.parent as? DialogWindowProvider)?.window
        DisposableEffect(dialogWindow, hostLightStatusBars) {
            dialogWindow?.let { window ->
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
                window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                window.setDimAmount(0f)
                @Suppress("DEPRECATION")
                window.statusBarColor = AndroidColor.TRANSPARENT
                @Suppress("DEPRECATION")
                window.navigationBarColor = AndroidColor.TRANSPARENT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced = false
                }
                window.setLayout(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT
                )
                @Suppress("DEPRECATION")
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val attrs = window.attributes
                    attrs.layoutInDisplayCutoutMode =
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                        } else {
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                        }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        attrs.fitInsetsTypes = 0
                    }
                    window.attributes = attrs
                }
                WindowCompat.setDecorFitsSystemWindows(window, false)
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = hostLightStatusBars
                controller.isAppearanceLightNavigationBars = true
                ViewCompat.requestApplyInsets(window.decorView)
            }
            onDispose { }
        }

        val dialogRootInsets = ViewCompat.getRootWindowInsets(dialogView)
        val dialogNavBottomPx = maxOf(
            WindowInsets.navigationBars.getBottom(density),
            dialogRootInsets?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
        )
        val dialogStatusTopPx = maxOf(
            WindowInsets.statusBars.getTop(density),
            dialogRootInsets?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
        )
        val dialogImeBottomPx = maxOf(
            WindowInsets.ime.getBottom(density),
            dialogRootInsets?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
        )

        val effectiveStatusTopDp = with(density) {
            maxOf(hostStatusTopPx, dialogStatusTopPx).toDp()
        }
        val effectiveBottomPx = if (applyImePadding) {
            maxOf(hostNavBottomPx, dialogNavBottomPx, hostImeBottomPx, dialogImeBottomPx)
        } else {
            maxOf(hostNavBottomPx, dialogNavBottomPx)
        }
        val effectiveBottomDp = with(density) { effectiveBottomPx.toDp() }

        Box(modifier = Modifier.fillMaxSize()) {
            // Fondo oscurecido: un clic afuera del panel lo cierra.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scrimColor.copy(alpha = scrimColor.alpha * scrimAlpha))
                    .pointerInput(onDismiss) {
                        detectTapGestures(onTap = { onDismiss() })
                    }
                    .testTag(scrimTestTag)
            )

            // Panel inferior fijo sin ningún gesto de arrastre/swipe para cerrar.
            AnimatedVisibility(
                visible = visible,
                enter = slideInVertically(
                    animationSpec = tween(durationMillis = 220),
                    initialOffsetY = { fullHeight -> fullHeight }
                ),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(top = effectiveStatusTopDp)
            ) {
                Surface(
                    modifier = modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                        .pointerInput(Unit) {
                            detectTapGestures { /* Consume toques sobre áreas vacías del panel */ }
                        },
                    shape = shape,
                    color = containerColor,
                    tonalElevation = 0.dp,
                    shadowElevation = 8.dp
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = effectiveBottomDp),
                        content = content
                    )
                }
            }
        }
    }
}
