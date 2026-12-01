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
    private val impresionesRegistradas = ConcurrentHashMap.newKeySet<String>()

    fun registrar(
        requestId: String,
        placement: String,
        productId: String,
        position: Int,
        modelVersion: String?
    ): Contexto {
        val now = System.currentTimeMillis()
        porProducto.entries.toList().forEach { entry ->
            if (now - entry.value.createdAtMs > MAX_AGE_MS &&
                porProducto.remove(entry.key, entry.value)
            ) {
                impresionesRegistradas.remove(entry.value.impressionId)
            }
        }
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

    fun marcarImpresionRegistrada(impressionId: String): Boolean =
        impressionId.isNotBlank() && impresionesRegistradas.add(impressionId)

    fun cancelarRegistroImpresion(impressionId: String) {
        impresionesRegistradas.remove(impressionId)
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
