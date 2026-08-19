package com.xboard.personalalipay.payment

/**
 * Parses Alipay notification text and extracts a "money received" amount, in cents.
 *
 * This is deliberately a pure Kotlin object with no Android dependencies so it can be
 * unit-tested with plain JUnit (no Robolectric / instrumentation required).
 *
 * Design notes:
 * - Amounts are always returned as [Long] cents. Float/Double are never used for money.
 * - Only text that clearly indicates an incoming payment ("收款") is accepted. Outgoing
 *   payment / consumption notifications ("付款", "消费", ...) are rejected, even if they
 *   happen to contain a matching amount pattern.
 * - When several keyword phrases are present in the combined notification text (title +
 *   text + bigText + ticker often repeat the same sentence), the first keyword+amount
 *   match found wins. If only a rejecting keyword is found, the result is null.
 */
object PaymentParser {

    /** Keywords that unambiguously indicate the amount that follows was RECEIVED. */
    private val RECEIVE_KEYWORDS = listOf(
        "收款到账",
        "到账收款",
        "成功收款",
        "收款成功",
        "收款",
    )

    /** Keywords that indicate an outgoing / non-receipt transaction; must never match as income. */
    private val REJECT_KEYWORDS = listOf(
        "付款",
        "消费",
        "支出",
        "扣款",
        "还款",
        "转出",
        "退款",
        "充值",
        "缴费",
    )

    /**
     * All keyword alternatives ordered so that longer / more specific phrases are tried
     * before shorter ones that are a prefix of them (e.g. "收款到账" before "收款"). Regex
     * alternation tries alternatives left-to-right at each position, so ordering matters.
     */
    private val KEYWORD_ALTERNATION = (REJECT_KEYWORDS + RECEIVE_KEYWORDS)
        .sortedByDescending { it.length }
        .joinToString("|") { Regex.escape(it) }

    // Captures: 1) the matched keyword, 2) the numeric amount (up to 2 decimal places).
    private val AMOUNT_PATTERN = Regex("""($KEYWORD_ALTERNATION)\s*(\d+(?:\.\d{1,2})?)\s*元""")

    /**
     * Result of a successful parse.
     *
     * @param amountCents the received amount, in cents (e.g. 20.07 元 -> 2007)
     * @param matchedKeyword the keyword phrase that triggered the match, useful for debugging
     */
    data class ParsedPayment(val amountCents: Long, val matchedKeyword: String)

    /**
     * Attempts to find a "money received" amount in [rawText].
     *
     * @return the parsed payment, or null if no unambiguous receipt amount was found.
     */
    fun parse(rawText: String?): ParsedPayment? {
        if (rawText.isNullOrBlank()) return null

        for (match in AMOUNT_PATTERN.findAll(rawText)) {
            val keyword = match.groupValues[1]
            if (keyword !in RECEIVE_KEYWORDS) {
                // A reject keyword (付款/消费/...) matched an amount pattern; this specific
                // occurrence is not income. Keep scanning in case a later, genuine receipt
                // phrase also appears in the same combined notification text.
                continue
            }
            val amountCents = yuanTextToCents(match.groupValues[2]) ?: continue
            return ParsedPayment(amountCents = amountCents, matchedKeyword = keyword)
        }
        return null
    }

    /** Convenience wrapper returning only the amount in cents, or null. */
    fun parseAmountCents(rawText: String?): Long? = parse(rawText)?.amountCents

    /**
     * Converts a decimal yuan string (e.g. "20.07", "5", "0.1") into integer cents,
     * using only string/integer arithmetic to avoid floating point rounding errors.
     */
    private fun yuanTextToCents(yuanText: String): Long? {
        val parts = yuanText.split(".")
        val yuanPart = parts.getOrNull(0)?.takeIf { it.isNotEmpty() } ?: return null
        val yuan = yuanPart.toLongOrNull() ?: return null

        val fractionRaw = parts.getOrNull(1).orEmpty()
        // Pad a single decimal digit ("1" -> "10") so it represents cents correctly.
        val fractionCents = fractionRaw.padEnd(2, '0').take(2).toLongOrNull() ?: 0L

        return yuan * 100 + fractionCents
    }
}
