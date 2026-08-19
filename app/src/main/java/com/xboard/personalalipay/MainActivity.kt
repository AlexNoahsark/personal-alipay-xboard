package com.xboard.personalalipay

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.xboard.personalalipay.databinding.ActivityMainBinding
import com.xboard.personalalipay.network.ApiClient
import com.xboard.personalalipay.network.TestResult
import com.xboard.personalalipay.notification.AlipayNotificationService
import com.xboard.personalalipay.payment.PaymentEventStatus
import com.xboard.personalalipay.storage.PaymentDatabase
import com.xboard.personalalipay.storage.PaymentEventEntity
import com.xboard.personalalipay.storage.SettingsRepository
import com.xboard.personalalipay.ui.PaymentEventAdapter
import com.xboard.personalalipay.util.MoneyFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Single-screen "tool" UI: server settings, notification-listener permission status,
 * a live status summary, the 10 most recent events, and a "测试服务器" connectivity check.
 * Deliberately not split into a ViewModel/MVVM layer — this is a small, mostly-static
 * settings screen and the extra structure would not pay for itself.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val settingsRepository by lazy { SettingsRepository(applicationContext) }
    private val paymentEventDao by lazy { PaymentDatabase.getInstance(applicationContext).paymentEventDao() }
    private val adapter = PaymentEventAdapter(onClick = ::openEventDetail)

    private val dateTimeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

    // Android 13+ requires this runtime permission just to *show* notifications,
    // including the foreground-service one that keeps the listener alive in the
    // background. The service keeps running even if this is denied; only the visible
    // status notification is affected.
    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.recyclerRecentEvents.layoutManager = LinearLayoutManager(this)
        binding.recyclerRecentEvents.adapter = adapter

        binding.btnSaveSettings.setOnClickListener { saveSettings() }
        binding.btnOpenNotificationSettings.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        binding.btnOpenBatterySettings.setOnClickListener { requestIgnoreBatteryOptimizations() }
        binding.btnTestServer.setOnClickListener { testServer() }

        requestNotificationPermissionIfNeeded()
        loadSettingsIntoFields()
        observeStatus()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionStatus()
        updateBatteryStatus()

        // Safety net: if the system silently dropped the listener connection while this
        // app was in the background, nudge it to reconnect the next time the user opens
        // the app rather than waiting for the next natural rebind opportunity.
        if (NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)) {
            runCatching {
                NotificationListenerService.requestRebind(
                    android.content.ComponentName(this, AlipayNotificationService::class.java)
                )
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimizations() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (powerManager.isIgnoringBatteryOptimizations(packageName)) return
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$packageName")
        }
        startActivity(intent)
    }

    private fun updateBatteryStatus() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        val ignoringOptimizations = powerManager.isIgnoringBatteryOptimizations(packageName)
        binding.textBatteryStatus.text = getString(
            if (ignoringOptimizations) R.string.battery_optimization_ignored else R.string.battery_optimization_not_ignored
        )
        binding.btnOpenBatterySettings.isEnabled = !ignoringOptimizations
    }

    private fun loadSettingsIntoFields() {
        lifecycleScope.launch {
            binding.editServerUrl.setText(settingsRepository.getServerUrl())
            binding.editWebhookSecret.setText(settingsRepository.getWebhookSecret())
        }
    }

    private fun saveSettings() {
        val serverUrl = binding.editServerUrl.text?.toString()?.trim().orEmpty()
        val webhookSecret = binding.editWebhookSecret.text?.toString().orEmpty()

        if (serverUrl.isEmpty() || !(serverUrl.startsWith("https://") || serverUrl.startsWith("http://"))) {
            Toast.makeText(this, R.string.error_server_url_required, Toast.LENGTH_LONG).show()
            return
        }
        if (webhookSecret.isEmpty()) {
            Toast.makeText(this, R.string.error_webhook_secret_required, Toast.LENGTH_LONG).show()
            return
        }

        lifecycleScope.launch {
            settingsRepository.saveSettings(serverUrl, webhookSecret)
            Toast.makeText(this@MainActivity, R.string.toast_settings_saved, Toast.LENGTH_SHORT).show()
        }
    }

    private fun updatePermissionStatus() {
        val enabled = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        binding.textPermissionStatus.text = getString(
            if (enabled) R.string.permission_granted else R.string.permission_not_granted
        )
    }

    private fun observeStatus() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    paymentEventDao.observeRecent(RECENT_EVENTS_LIMIT).collect { events ->
                        renderRecentEvents(events)
                    }
                }
                launch {
                    settingsRepository.lastNotificationAtFlow.collect { epochMillis ->
                        binding.textLastNotification.text = if (epochMillis > 0) {
                            dateTimeFormat.format(Date(epochMillis))
                        } else {
                            getString(R.string.value_none)
                        }
                    }
                }
                launch {
                    paymentEventDao.observeCountByStatus(PaymentEventStatus.PENDING).collect { count ->
                        binding.textPendingCount.text = count.toString()
                    }
                }
            }
        }
    }

    private fun renderRecentEvents(events: List<PaymentEventEntity>) {
        adapter.submitList(events)
        binding.textNoEvents.visibility = if (events.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE

        val latest = events.firstOrNull()
        binding.textLastAmount.text = latest?.let { MoneyFormat.centsToYuanDisplay(it.amountCents) }
            ?: getString(R.string.value_none)

        binding.textLastUpload.text = when {
            latest == null -> getString(R.string.value_none)
            latest.status == PaymentEventStatus.SUCCESS -> getString(R.string.upload_status_success)
            latest.lastError != null -> getString(R.string.upload_status_failed)
            else -> getString(R.string.upload_status_pending)
        }
    }

    private fun testServer() {
        val serverUrl = binding.editServerUrl.text?.toString()?.trim().orEmpty()
        if (serverUrl.isEmpty()) {
            Toast.makeText(this, R.string.error_server_url_required, Toast.LENGTH_LONG).show()
            return
        }

        Toast.makeText(this, R.string.testing_server, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { ApiClient.testServer(serverUrl) }
            val message = when (result) {
                is TestResult.Success -> getString(R.string.test_server_success) + "\n" + result.message
                is TestResult.Failure -> getString(R.string.test_server_failed, result.message)
            }
            Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun openEventDetail(event: PaymentEventEntity) {
        val intent = Intent(this, EventDetailActivity::class.java)
            .putExtra(EventDetailActivity.EXTRA_EVENT_ID, event.eventId)
        startActivity(intent)
    }

    companion object {
        private const val RECENT_EVENTS_LIMIT = 10
    }
}
