package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
internal interface PendingLearningEventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(events: List<PendingLearningEventEntity>)

    @Query("SELECT * FROM pending_learning_events ORDER BY createdAt ASC LIMIT 1")
    suspend fun oldestEvent(): PendingLearningEventEntity?

    @Query("""
        SELECT * FROM pending_learning_events
        WHERE visitorId = :visitorId AND userId IS :userId
        ORDER BY createdAt ASC LIMIT :limit
    """)
    suspend fun getBatch(visitorId: String, userId: String?, limit: Int): List<PendingLearningEventEntity>

    @Query("DELETE FROM pending_learning_events WHERE eventId IN (:eventIds)")
    suspend fun deleteByIds(eventIds: List<String>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun archiveRejected(events: List<FailedLearningEventEntity>)

    @Query("SELECT COUNT(*) FROM pending_learning_events")
    suspend fun countPending(): Int
}
