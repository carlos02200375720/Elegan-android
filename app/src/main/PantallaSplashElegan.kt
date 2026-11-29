package com.example

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import com.example.ui.theme.EleganBurgundy
import kotlinx.coroutines.delay

/**
 * Pantalla de splash visualmente idéntica al splash nativo (`Theme.Elegan.Splash`),
 * usada para evitar pantallas en blanco durante la validación de sesión o la carga inicial
 * del catálogo al entrar desde autenticación / modo invitado.
 */
@Composable
internal fun PantallaSplashElegan(
    mostrarIndicadorCarga: Boolean = false,
    modifier: Modifier = Modifier
) {
    var mostrarBarraSutil by remember(mostrarIndicadorCarga) { mutableStateOf(false) }

    LaunchedEffect(mostrarIndicadorCarga) {
        if (mostrarIndicadorCarga) {
            delay(450L)
            mostrarBarraSutil = true
        } else {
            mostrarBarraSutil = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.White)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
            .testTag("elegan_splash_screen"),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_splash_icon),
            contentDescription = stringResource(R.string.splash_logo_cd),
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(240.dp)
        )

        AnimatedVisibility(
            visible = mostrarBarraSutil,
            enter = fadeIn(animationSpec = tween(durationMillis = 260)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 72.dp)
        ) {
            LinearProgressIndicator(
                color = EleganBurgundy,
                trackColor = EleganBurgundy.copy(alpha = 0.14f),
                modifier = Modifier
                    .width(116.dp)
                    .height(2.5.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .testTag("elegan_splash_progress")
            )
        }
    }
}

/**
 * Determina si el feed paginado de Inicio ya concluyó su carga inicial (o falló con error
 * mostrable en pantalla) sin liberar el splash prematuramente en el primer frame vacío.
 */
internal fun estaFeedInicialListo(
    itemCount: Int,
    combinedRefresh: LoadState,
    sourceRefresh: LoadState,
    mediatorRefresh: LoadState?,
    hasSeenRefreshLoading: Boolean
): Boolean {
    val hasError = combinedRefresh is LoadState.Error ||
        sourceRefresh is LoadState.Error ||
        mediatorRefresh is LoadState.Error
    if (hasError) return true

    val combinedDone = combinedRefresh !is LoadState.Loading
    val sourceDone = sourceRefresh !is LoadState.Loading
    val mediatorDone = mediatorRefresh == null || mediatorRefresh !is LoadState.Loading
    val allRefreshDone = combinedDone && sourceDone && mediatorDone

    if (itemCount > 0 && allRefreshDone) return true
    if (hasSeenRefreshLoading && allRefreshDone) return true
    return false
}
