package com.xboard.personalalipay.storage

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.xboard.personalalipay.payment.PaymentEventStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface PaymentEventDao {

    /**
     * Inserts a new event, or does nothing if [event.eventId] already exists. Returns the
     * new row id, or -1 if the insert was ignored (i.e. the same Alipay notification was
     * already recorded — this is what makes duplicate notification delivery safe).
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfNew(event: PaymentEventEntity): Long

    @Query("SELECT * FROM payment_events WHERE eventId = :eventId LIMIT 1")
    suspend fun getById(eventId: String): PaymentEventEntity?

    @Query("SELECT * FROM payment_events WHERE status = :status ORDER BY createdAt ASC")
    suspend fun getByStatus(status: PaymentEventStatus): List<PaymentEventEntity>

    @Query("SELECT COUNT(*) FROM payment_events WHERE status = :status")
    fun observeCountByStatus(status: PaymentEventStatus): Flow<Int>

    @Query("SELECT * FROM payment_events ORDER BY createdAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<PaymentEventEntity>>

    @Query("UPDATE payment_events SET status = :status, lastError = :lastError WHERE eventId = :eventId")
    suspend fun updateStatus(eventId: String, status: PaymentEventStatus, lastError: String?)

    @Query(
        "UPDATE payment_events SET retryCount = retryCount + 1, status = :status, lastError = :lastError " +
            "WHERE eventId = :eventId"
    )
    suspend fun recordAttempt(eventId: String, status: PaymentEventStatus, lastError: String?)
}
