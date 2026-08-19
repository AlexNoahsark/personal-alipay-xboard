package com.xboard.personalalipay.payment

/**
 * Lifecycle status of a locally stored payment event.
 *
 * PENDING -> waiting for (or retrying) upload to the XBoard server.
 * SUCCESS -> server confirmed receipt (including a "duplicate" response, which is
 *            treated as success since the server has already recorded the event).
 */
enum class PaymentEventStatus {
    PENDING,
    SUCCESS,
}

/**
 * A single "money received" event extracted from an Alipay notification, before it is
 * written to local storage. See storage.PaymentEventEntity for the persisted form.
 *
 * @param eventId stable SHA-256 id, see network.SignatureUtil / notification service for
 *                how it is derived, so that the same Android notification never produces
 *                two different events.
 * @param amountCents received amount in integer cents.
 * @param timestampSeconds Alipay notification post time, in epoch seconds.
 * @param rawText the combined raw notification text the amount was parsed from (kept for
 *                debugging / display in the event detail screen).
 */
data class PaymentEvent(
    val eventId: String,
    val amountCents: Long,
    val timestampSeconds: Long,
    val rawText: String,
)
