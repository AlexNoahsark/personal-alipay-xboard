package com.xboard.personalalipay.network

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Test vectors were independently computed with Python's hmac/hashlib against the same
 * payload format documented in SignatureUtil: amount, timestamp, and event_id joined by
 * newline characters.
 */
class SignatureUtilTest {

    @Test
    fun `buildSignaturePayload joins fields with newlines`() {
        val payload = SignatureUtil.buildSignaturePayload(2007, 1787032800, "abc123")
        assertEquals("2007\n1787032800\nabc123", payload)
    }

    @Test
    fun `sign matches known HMAC-SHA256 test vector 1`() {
        val signature = SignatureUtil.sign(
            amountCents = 2007,
            timestampSeconds = 1787032800,
            eventId = "abc123",
            secret = "test-secret",
        )
        assertEquals(
            "633e0f819ffa8ed3a7e2eb637fdbcc5fe4a469d8525d5d1470d9fd758594d5b6",
            signature,
        )
    }

    @Test
    fun `sign matches known HMAC-SHA256 test vector 2`() {
        val signature = SignatureUtil.sign(
            amountCents = 1,
            timestampSeconds = 1700000000,
            eventId = "eventid-2",
            secret = "another_secret_key",
        )
        assertEquals(
            "37df26d3b37c805850cb4ab9504eb9ef21dff14c9159f06849c1e383e494dd3c",
            signature,
        )
    }

    @Test
    fun `sign output is lowercase hex`() {
        val signature = SignatureUtil.sign(100, 1, "x", "secret")
        assertEquals(64, signature.length)
        assertEquals(signature.lowercase(), signature)
        assertEquals(true, signature.all { it in "0123456789abcdef" })
    }

    @Test
    fun `sign is deterministic for the same inputs`() {
        val a = SignatureUtil.sign(500, 123456789, "same-event", "shared-secret")
        val b = SignatureUtil.sign(500, 123456789, "same-event", "shared-secret")
        assertEquals(a, b)
    }

    @Test
    fun `sign differs when the secret differs`() {
        val a = SignatureUtil.sign(500, 123456789, "same-event", "secret-one")
        val b = SignatureUtil.sign(500, 123456789, "same-event", "secret-two")
        assert(a != b)
    }

    @Test
    fun `sha256Hex matches known SHA-256 test vectors`() {
        assertEquals(
            "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
            SignatureUtil.sha256Hex("hello"),
        )
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            SignatureUtil.sha256Hex(""),
        )
    }

    @Test
    fun `sha256Hex is stable for the same event fields, matching event_id derivation use-case`() {
        val source = "com.eg.android.AlipayGphone|key123|1700000000000|2007|支付宝成功收款20.07元"
        assertEquals(
            "c45eee6215f12918dd59e3d04922de87903a9af68f05f5b1b9f50acf762fda99",
            SignatureUtil.sha256Hex(source),
        )
    }
}
