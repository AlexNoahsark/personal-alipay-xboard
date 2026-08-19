package com.xboard.personalalipay.storage

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import com.xboard.personalalipay.payment.PaymentEventStatus

/**
 * Locally persisted record of one parsed Alipay "money received" notification.
 *
 * Events are written here BEFORE any network request is attempted (see
 * notification.AlipayNotificationService), so a payment is never lost just because the
 * phone was offline or the app was killed right after the notification arrived.
 */
@Entity(tableName = "payment_events")
data class PaymentEventEntity(
    @PrimaryKey val eventId: String,
    val amountCents: Long,
    val timestampSeconds: Long,
    val rawText: String,
    val status: PaymentEventStatus,
    val retryCount: Int,
    val createdAt: Long,
    val lastError: String?,
)

/** Room needs an explicit converter to store the [PaymentEventStatus] enum as TEXT. */
class PaymentEventStatusConverter {
    @TypeConverter
    fun fromStatus(status: PaymentEventStatus): String = status.name

    @TypeConverter
    fun toStatus(value: String): PaymentEventStatus = PaymentEventStatus.valueOf(value)
}
