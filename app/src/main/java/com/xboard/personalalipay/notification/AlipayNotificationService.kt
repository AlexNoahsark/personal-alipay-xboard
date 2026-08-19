package com.xboard.personalalipay.notification

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.xboard.personalalipay.MainActivity
import com.xboard.personalalipay.R
import com.xboard.personalalipay.network.SignatureUtil
import com.xboard.personalalipay.payment.PaymentEventStatus
import com.xboard.personalalipay.payment.PaymentParser
import com.xboard.personalalipay.storage.PaymentDatabase
import com.xboard.personalalipay.storage.PaymentEventEntity
import com.xboard.personalalipay.storage.SettingsRepository
import com.xboard.personalalipay.worker.UploadPaymentWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Reads Alipay's own system notifications via the official [NotificationListenerService]
 * API. This is the ONLY way this app observes Alipay activity: no accessibility service,
 * no root, no hooking, no screen scraping, no reading Alipay's app data.
 *
 * The user must grant notification-listener access once via system Settings; see
 * MainActivity for the permission check / request flow.
 *
 * Runs as a low-priority foreground service (see [onCreate]) purely to survive OEM
 * battery managers (MIUI/EMUI/ColorOS/...) that otherwise kill idle background
 * processes after the screen has been off for a while, which would silently stop
 * notification monitoring.
 */
class AlipayNotificationService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        startForeground(FOREGROUND_NOTIFICATION_ID, buildForegroundNotification())
    }

    /**
     * Called by the system when the listener connection is (re)established. On some
     * OEM ROMs the connection can be silently dropped after the process is deprioritized;
     * there is no downside to this being a no-op most of the time.
     */
    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "Notification listener connected")
    }

    /**
     * If the system drops the listener connection, ask it to rebind rather than waiting
     * for the next natural rebind opportunity (which can be a long time on some ROMs).
     */
    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.w(TAG, "Notification listener disconnected, requesting rebind")
        requestRebind(ComponentName(this, AlipayNotificationService::class.java))
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != ALIPAY_PACKAGE_NAME) return

        val notification = sbn.notification ?: return
        val combinedText = extractCombinedText(notification)
        val postTimeMillis = sbn.postTime

        serviceScope.launch {
            runCatching {
                val settingsRepository = SettingsRepository(applicationContext)
                settingsRepository.recordNotificationSeen(postTimeMillis)

                val parsed = PaymentParser.parse(combinedText) ?: return@runCatching
                handleReceivedPayment(
                    packageName = sbn.packageName,
                    notificationKey = sbn.key,
                    postTimeMillis = postTimeMillis,
                    amountCents = parsed.amountCents,
                    combinedText = combinedText,
                )
            }.onFailure { e ->
                Log.e(TAG, "Failed to process Alipay notification", e)
            }
        }
    }

    private suspend fun handleReceivedPayment(
        packageName: String,
        notificationKey: String,
        postTimeMillis: Long,
        amountCents: Long,
        combinedText: String,
    ) {
        val eventId = buildEventId(packageName, notificationKey, postTimeMillis, amountCents, combinedText)
        val timestampSeconds = postTimeMillis / 1000

        val entity = PaymentEventEntity(
            eventId = eventId,
            amountCents = amountCents,
            timestampSeconds = timestampSeconds,
            rawText = combinedText,
            status = PaymentEventStatus.PENDING,
            retryCount = 0,
            createdAt = System.currentTimeMillis(),
            lastError = null,
        )

        // Save locally FIRST. Only after this succeeds do we ever attempt a network call,
        // so a payment is never lost due to being offline or the app getting killed.
        val dao = PaymentDatabase.getInstance(applicationContext).paymentEventDao()
        dao.insertIfNew(entity)

        enqueueUpload(eventId)
    }

    private fun enqueueUpload(eventId: String) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<UploadPaymentWorker>()
            .setInputData(UploadPaymentWorker.buildInputData(eventId))
            .setConstraints(constraints)
            // Capped exponential backoff: retries slow down automatically instead of
            // hammering the server, but never stop entirely until the upload succeeds.
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY_SECONDS, TimeUnit.SECONDS)
            .build()

        // Unique work per event id: if the same Android notification fires onNotificationPosted
        // more than once (Alipay does sometimes re-post/update a notification), we never queue
        // duplicate upload attempts for the same payment.
        WorkManager.getInstance(applicationContext)
            .enqueueUniqueWork(eventId, ExistingWorkPolicy.KEEP, request)
    }

    private fun extractCombinedText(notification: Notification): String {
        val extras = notification.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val ticker = notification.tickerText?.toString().orEmpty()

        return listOf(title, text, bigText, ticker)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(separator = " | ")
    }

    private fun buildEventId(
        packageName: String,
        notificationKey: String,
        postTimeMillis: Long,
        amountCents: Long,
        combinedText: String,
    ): String {
        // Stable inputs only: the same Android notification re-delivered later must always
        // hash to the same event_id, so the server can reliably deduplicate it.
        val source = "$packageName|$notificationKey|$postTimeMillis|$amountCents|$combinedText"
        return SignatureUtil.sha256Hex(source)
    }

    /** Builds the always-on, minimally-intrusive notification required by startForeground(). */
    private fun buildForegroundNotification(): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                FOREGROUND_CHANNEL_ID,
                getString(R.string.foreground_channel_name),
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = getString(R.string.foreground_channel_description)
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, FOREGROUND_CHANNEL_ID)
            .setContentTitle(getString(R.string.foreground_notification_title))
            .setContentText(getString(R.string.foreground_notification_text))
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openAppIntent)
            .build()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "AlipayNotifService"
        private const val BACKOFF_DELAY_SECONDS = 30L
        private const val FOREGROUND_CHANNEL_ID = "alipay_listener_status"
        private const val FOREGROUND_NOTIFICATION_ID = 1
        const val ALIPAY_PACKAGE_NAME = "com.eg.android.AlipayGphone"
    }
}
