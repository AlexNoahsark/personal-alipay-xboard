package com.xboard.personalalipay.util

import java.util.Locale

/** Formats integer cent amounts for display only. All arithmetic stays in cents (Long). */
object MoneyFormat {
    fun centsToYuanDisplay(cents: Long): String {
        val yuan = cents / 100
        val remainder = cents % 100
        return String.format(Locale.CHINA, "¥%d.%02d", yuan, remainder)
    }
}
