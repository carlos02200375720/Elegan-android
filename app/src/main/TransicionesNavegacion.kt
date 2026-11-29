package com.example

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally

private const val DURACION_ENTRADA_MS = 320
private const val DURACION_SALIDA_MS = 280

internal fun obtenerEnterTransition(destino: RutaApp): EnterTransition =
    slideInHorizontally(
        initialOffsetX = { fullWidth ->
            if (destino == RutaApp.Categoria) -fullWidth else fullWidth
        },
        animationSpec = tween(durationMillis = DURACION_ENTRADA_MS)
    )

internal fun obtenerExitTransition(origen: RutaApp): ExitTransition =
    if (origen == RutaApp.Categoria) {
        slideOutHorizontally(
            targetOffsetX = { fullWidth -> -fullWidth },
            animationSpec = tween(durationMillis = DURACION_ENTRADA_MS)
        )
    } else {
        fadeOut(
            animationSpec = tween(durationMillis = DURACION_ENTRADA_MS),
            targetAlpha = 0.99f
        )
    }

internal fun obtenerPopEnterTransition(): EnterTransition =
    fadeIn(
        animationSpec = tween(durationMillis = DURACION_SALIDA_MS),
        initialAlpha = 0.99f
    )

internal fun obtenerPopExitTransition(origen: RutaApp): ExitTransition =
    slideOutHorizontally(
        targetOffsetX = { fullWidth ->
            if (origen == RutaApp.Categoria) -fullWidth else fullWidth
        },
        animationSpec = tween(durationMillis = DURACION_SALIDA_MS)
    )
