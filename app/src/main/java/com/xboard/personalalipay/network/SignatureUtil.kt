package com.xboard.personalalipay.network

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Crypto helpers for the XBoard webhook: request signing (HMAC-SHA256) and the plain
 * SHA-256 hash used to derive a stable event_id. Pure JVM code (no Android APIs) so it
 * can be unit tested directly.
 */
object SignatureUtil {

    private const val HMAC_ALGORITHM = "HmacSHA256"

    /**
     * Builds the canonical payload that is signed for every webhook request:
     * amount + "\n" + timestamp + "\n" + event_id
     */
    fun buildSignaturePayload(amountCents: Long, timestampSeconds: Long, eventId: String): String =
        "$amountCents\n$timestampSeconds\n$eventId"

    /**
     * Computes HMAC-SHA256(payload, secret) and returns it as lowercase hex, suitable for
     * the X-Signature header. The secret is never logged.
     */
    fun sign(amountCents: Long, timestampSeconds: Long, eventId: String, secret: String): String {
        val payload = buildSignaturePayload(amountCents, timestampSeconds, eventId)
        return hmacSha256Hex(payload, secret)
    }

    fun hmacSha256Hex(payload: String, secret: String): String {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), HMAC_ALGORITHM))
        val raw = mac.doFinal(payload.toByteArray(Charsets.UTF_8))
        return raw.toHex()
    }

    /** Plain SHA-256 hex digest, used to derive a stable event_id from notification fields. */
    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.toHex()
    }

    private fun ByteArray.toHex(): String {
        val hexChars = "0123456789abcdef"
        val out = CharArray(size * 2)
        for (i in indices) {
            val v = this[i].toInt() and 0xFF
            out[i * 2] = hexChars[v ushr 4]
            out[i * 2 + 1] = hexChars[v and 0x0F]
        }
        return String(out)
    }
}
