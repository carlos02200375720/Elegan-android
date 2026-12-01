package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Conserva eventos que el servidor rechazó permanentemente para que un lote inválido
 * no bloquee el resto de la cola. No se eliminan sin dejar un registro local recuperable.
 */
@Entity(
    tableName = "failed_learning_events",
    indices = [Index(value = ["failedAt"]), Index(value = ["eventType", "failedAt"])]
)
internal data class FailedLearningEventEntity(
    @PrimaryKey val eventId: String,
    val eventType: String,
    val productId: String?,
    val categoryId: String?,
    val placement: String?,
    val source: String?,
    val position: Int?,
    val queryLength: Int?,
    val sessionId: String,
    val visitorId: String,
    val userId: String?,
    val modelVersion: String?,
    val recommendationRequestId: String?,
    val impressionId: String?,
    val createdAt: Long,
    val failureType: String,
    val httpStatus: Int?,
    val failedAt: Long
)
