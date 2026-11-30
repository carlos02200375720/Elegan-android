package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
internal interface PendingLearningEventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(events: List<PendingLearningEventEntity>)

    @Query("SELECT DISTINCT visitorId FROM pending_learning_events ORDER BY MIN(createdAt) LIMIT 1")
    suspend fun oldestVisitorId(): String?

    @Query("SELECT * FROM pending_learning_events WHERE visitorId = :visitorId ORDER BY createdAt ASC LIMIT :limit")
    suspend fun getBatch(visitorId: String, limit: Int): List<PendingLearningEventEntity>

    @Query("DELETE FROM pending_learning_events WHERE eventId IN (:eventIds)")
    suspend fun deleteByIds(eventIds: List<String>)

    @Query("SELECT COUNT(*) FROM pending_learning_events")
    suspend fun countPending(): Int
}
