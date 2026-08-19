package com.xboard.personalalipay.network

import android.util.Log
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

private const val TAG = "ApiClient"
private const val CONNECT_TIMEOUT_MS = 15_000
private const val READ_TIMEOUT_MS = 15_000
private const val NOTIFY_PATH = "/api/v1/personal-alipay/notify"
private const val PING_PATH = "/api/v1/personal-alipay/ping"

/** Outcome of uploading a single payment event to the XBoard server. */
sealed class UploadOutcome {
    /** Server confirmed the event, including "duplicate" responses (already recorded server-side). */
    data class Success(val duplicate: Boolean) : UploadOutcome()

    /** Network error, timeout, or a 5xx response — safe to retry later. */
    data class RetryableFailure(val reason: String) : UploadOutcome()
}

/** Outcome of the "测试服务器" connectivity check. */
sealed class TestResult {
    data class Success(val message: String) : TestResult()
    data class Failure(val message: String) : TestResult()
}

/**
 * Minimal HTTP client built on [HttpURLConnection] (no third-party networking library).
 * Every request targets the server URL configured by the user in Settings; whether plain
 * HTTP is even permitted at the OS level is controlled per build-type by
 * res/xml/network_security_config.xml (release: HTTPS only).
 */
object ApiClient {

    /**
     * Uploads one payment event. The webhook secret is used only to compute the
     * X-Signature header locally; it is never logged or transmitted itself.
     */
    fun uploadPaymentEvent(
        serverUrl: String,
        webhookSecret: String,
        eventId: String,
        amountCents: Long,
        timestampSeconds: Long,
        rawText: String,
    ): UploadOutcome {
        val body = JSONObject().apply {
            put("amount", amountCents)
            put("timestamp", timestampSeconds)
            put("event_id", eventId)
            put("raw_text", rawText)
        }.toString()

        val signature = SignatureUtil.sign(amountCents, timestampSeconds, eventId, webhookSecret)

        return try {
            val connection = openConnection(joinUrl(serverUrl, NOTIFY_PATH), "POST")
            connection.setRequestProperty("X-Timestamp", timestampSeconds.toString())
            connection.setRequestProperty("X-Signature", signature)
            connection.doOutput = true
            writeBody(connection, body)

            val code = connection.responseCode
            val responseText = readResponse(connection)
            connection.disconnect()

            interpretUploadResponse(code, responseText)
        } catch (e: IOException) {
            Log.w(TAG, "Upload failed for event, will retry: ${e.javaClass.simpleName}: ${e.message}")
            UploadOutcome.RetryableFailure(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun interpretUploadResponse(code: Int, responseText: String?): UploadOutcome {
        return when (code) {
            in 200..299 -> {
                val json = responseText?.let { runCatching { JSONObject(it) }.getOrNull() }
                val success = json?.optBoolean("success", true) ?: true
                val duplicate = json?.optBoolean("duplicate", false) ?: false
                if (success) {
                    UploadOutcome.Success(duplicate = duplicate)
                } else {
                    // 2xx but success:false is unexpected; treat conservatively as retryable
                    // rather than silently dropping the event.
                    UploadOutcome.RetryableFailure("server returned success=false")
                }
            }
            500, 502, 503, 504 -> UploadOutcome.RetryableFailure("HTTP $code")
            else -> {
                // Any other status (4xx, unexpected 3xx, etc.) is treated as retryable too:
                // the event has already been saved locally, so retrying is always safe, and
                // WorkManager's backoff keeps retries from becoming a hot loop.
                UploadOutcome.RetryableFailure("HTTP $code")
            }
        }
    }

    /**
     * Tests connectivity to the configured server. Tries the dedicated ping endpoint first;
     * if the backend hasn't implemented it yet (404), falls back to a plain reachability
     * check against the server root. Never sends anything that looks like a payment event.
     */
    fun testServer(serverUrl: String): TestResult {
        return try {
            val connection = openConnection(joinUrl(serverUrl, PING_PATH), "POST")
            connection.doOutput = true
            writeBody(connection, "{}")
            val code = connection.responseCode
            connection.disconnect()

            when {
                code in 200..299 -> TestResult.Success("服务器响应正常 (HTTP $code)")
                code == 404 -> testRootReachability(serverUrl)
                else -> TestResult.Failure("服务器返回 HTTP $code")
            }
        } catch (e: IOException) {
            TestResult.Failure(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun testRootReachability(serverUrl: String): TestResult {
        return try {
            val connection = openConnection(serverUrl, "GET")
            val code = connection.responseCode
            connection.disconnect()
            // Any HTTP response (even 404/401/etc.) proves the host is reachable over HTTPS.
            TestResult.Success("已连接到服务器 (HTTP $code)，但 /api/v1/personal-alipay/ping 接口尚未实现")
        } catch (e: IOException) {
            TestResult.Failure(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun openConnection(url: String, method: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.setRequestProperty("Content-Type", "application/json")
        return connection
    }

    private fun writeBody(connection: HttpURLConnection, body: String) {
        OutputStreamWriter(connection.outputStream, StandardCharsets.UTF_8).use { it.write(body) }
    }

    private fun readResponse(connection: HttpURLConnection): String? {
        val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
        return stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }
    }

    private fun joinUrl(base: String, path: String): String {
        val trimmedBase = base.trimEnd('/')
        return trimmedBase + path
    }
}
