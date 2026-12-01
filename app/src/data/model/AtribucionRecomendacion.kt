package com.example.data.model

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal object AtribucionRecomendacion {
    data class Contexto(
        val recommendationRequestId: String,
        val impressionId: String,
        val placement: String,
        val productId: String,
        val position: Int,
        val modelVersion: String?,
        val createdAtMs: Long = System.currentTimeMillis()
    )

    private val porProducto = ConcurrentHashMap<String, Contexto>()

    fun registrar(
        requestId: String,
        placement: String,
        productId: String,
        position: Int,
        modelVersion: String?
    ): Contexto {
        val now = System.currentTimeMillis()
        porProducto.entries.removeIf { now - it.value.createdAtMs > MAX_AGE_MS }
        val context = Contexto(
            recommendationRequestId = requestId,
            impressionId = UUID.randomUUID().toString(),
            placement = placement,
            productId = productId,
            position = position,
            modelVersion = modelVersion,
            createdAtMs = now
        )
        porProducto["$placement:$productId"] = context
        return context
    }

    fun obtener(placement: String, productId: String): Contexto? =
        porProducto["$placement:$productId"]?.takeIf {
            System.currentTimeMillis() - it.createdAtMs <= MAX_AGE_MS
        }

    fun obtenerMasReciente(productId: String): Contexto? =
        porProducto.values
            .asSequence()
            .filter { it.productId == productId && System.currentTimeMillis() - it.createdAtMs <= MAX_AGE_MS }
            .maxByOrNull { it.createdAtMs }

    private const val MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L
}
