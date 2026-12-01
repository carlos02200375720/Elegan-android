package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "pending_learning_events",
    indices = [Index(value = ["visitorId", "createdAt"]), Index(value = ["userId", "createdAt"])]
)
internal data class PendingLearningEventEntity(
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
    val modelVersion: String? = null,
    val recommendationRequestId: String? = null,
    val impressionId: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)
