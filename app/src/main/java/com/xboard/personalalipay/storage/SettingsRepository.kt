package com.xboard.personalalipay.storage

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(name = "settings")

/**
 * Stores user-configured settings (server URL, webhook secret) and a couple of small
 * status fields for the "监听状态" section of the UI. Backed by DataStore Preferences —
 * intentionally simple key/value storage, no Room needed for this.
 *
 * The webhook secret is stored only in this app-private DataStore file. It is never
 * logged (see network.ApiClient) and never sent anywhere except as the HMAC signature
 * derived from it.
 */
class SettingsRepository(private val context: Context) {

    private object Keys {
        val SERVER_URL = stringPreferencesKey("server_url")
        val WEBHOOK_SECRET = stringPreferencesKey("webhook_secret")
        val LAST_NOTIFICATION_AT = longPreferencesKey("last_notification_at")
    }

    val serverUrlFlow: Flow<String> = context.settingsDataStore.data.map { it[Keys.SERVER_URL].orEmpty() }
    val webhookSecretFlow: Flow<String> = context.settingsDataStore.data.map { it[Keys.WEBHOOK_SECRET].orEmpty() }

    /** Epoch millis of the last time ANY Alipay notification was observed (parsed or not). */
    val lastNotificationAtFlow: Flow<Long> =
        context.settingsDataStore.data.map { it[Keys.LAST_NOTIFICATION_AT] ?: 0L }

    suspend fun getServerUrl(): String = serverUrlFlow.first()

    suspend fun getWebhookSecret(): String = webhookSecretFlow.first()

    suspend fun saveSettings(serverUrl: String, webhookSecret: String) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.SERVER_URL] = serverUrl.trim()
            prefs[Keys.WEBHOOK_SECRET] = webhookSecret
        }
    }

    suspend fun recordNotificationSeen(epochMillis: Long) {
        context.settingsDataStore.edit { prefs -> prefs[Keys.LAST_NOTIFICATION_AT] = epochMillis }
    }
}
