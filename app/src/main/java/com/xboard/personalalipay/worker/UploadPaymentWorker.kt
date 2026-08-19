package com.xboard.personalalipay.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.xboard.personalalipay.network.ApiClient
import com.xboard.personalalipay.network.UploadOutcome
import com.xboard.personalalipay.payment.PaymentEventStatus
import com.xboard.personalalipay.storage.PaymentDatabase
import com.xboard.personalalipay.storage.SettingsRepository

/**
 * Uploads exactly one locally-saved [com.xboard.personalalipay.storage.PaymentEventEntity]
 * to the XBoard server.
 *
 * Every failure path returns [Result.retry], never [Result.failure]: the event has already
 * been durably saved (see AlipayNotificationService), so it is always safe to try again
 * later. WorkManager applies exponential backoff between attempts (configured where this
 * worker is enqueued), which is what keeps this from becoming a hot retry loop while still
 * guaranteeing the payment eventually reaches the server once it's reachable again.
 */
class UploadPaymentWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val eventId = inputData.getString(KEY_EVENT_ID) ?: return Result.failure()

        val dao = PaymentDatabase.getInstance(applicationContext).paymentEventDao()
        val event = dao.getById(eventId) ?: return Result.failure()

        if (event.status == PaymentEventStatus.SUCCESS) {
            // Already confirmed by the server (e.g. a duplicate enqueue raced this one).
            return Result.success()
        }

        val settings = SettingsRepository(applicationContext)
        val serverUrl = settings.getServerUrl()
        val webhookSecret = settings.getWebhookSecret()

        if (serverUrl.isBlank() || webhookSecret.isBlank()) {
            dao.recordAttempt(eventId, PaymentEventStatus.PENDING, "尚未配置服务器地址或 Webhook Secret")
            return Result.retry()
        }

        return when (
            val outcome = ApiClient.uploadPaymentEvent(
                serverUrl = serverUrl,
                webhookSecret = webhookSecret,
                eventId = eventId,
                amountCents = event.amountCents,
                timestampSeconds = event.timestampSeconds,
                rawText = event.rawText,
            )
        ) {
            is UploadOutcome.Success -> {
                // A "duplicate" response still means the server has the event recorded,
                // so it is treated the same as a fresh success.
                dao.updateStatus(eventId, PaymentEventStatus.SUCCESS, null)
                Result.success()
            }
            is UploadOutcome.RetryableFailure -> {
                dao.recordAttempt(eventId, PaymentEventStatus.PENDING, outcome.reason)
                Result.retry()
            }
        }
    }

    companion object {
        private const val KEY_EVENT_ID = "event_id"

        fun buildInputData(eventId: String): Data = workDataOf(KEY_EVENT_ID to eventId)
    }
}
