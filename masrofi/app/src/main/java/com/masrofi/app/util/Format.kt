package com.masrofi.app.util

import com.masrofi.app.data.Currency
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

object Fmt {
    private val symbols = DecimalFormatSymbols(Locale.US)

    private fun pattern(currency: String, amount: Double): DecimalFormat {
        val p = if (currency == Currency.LBP || amount % 1.0 == 0.0) "#,##0" else "#,##0.00"
        return DecimalFormat(p, symbols).apply { roundingMode = RoundingMode.HALF_UP }
    }

    /** Number with thousand separators, no currency sign. LBP is rounded to whole pounds. */
    fun number(amount: Double, currency: String): String {
        val a = if (currency == Currency.LBP) Math.round(amount).toDouble() else Math.round(amount * 100) / 100.0
        return pattern(currency, a).format(a)
    }

    /** "$1,234.50" or "1,234,000 ل.ل" depending on [lbpLabel]. */
    fun money(amount: Double, currency: String, lbpLabel: String): String {
        val n = number(kotlin.math.abs(amount), currency)
        val sign = if (amount < 0 && n.any { it in '1'..'9' }) "-" else ""
        return if (currency == Currency.USD) "$sign$$n" else "$sign$n $lbpLabel"
    }

    /** Format the raw keypad input ("12500.5") with separators while typing. */
    fun typing(raw: String): String {
        if (raw.isEmpty()) return "0"
        val parts = raw.split('.')
        val intPart = parts[0].ifEmpty { "0" }.toBigInteger()
        val grouped = DecimalFormat("#,##0", symbols).format(intPart)
        return if (parts.size > 1) "$grouped.${parts[1]}" else grouped
    }

    fun locale(lang: String): Locale = if (lang == "en") Locale.ENGLISH else Locale.forLanguageTag("ar-LB")

    fun date(day: Long, lang: String, pattern: String = "d MMM yyyy"): String =
        LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofPattern(pattern, locale(lang)))

    fun shortDate(day: Long, lang: String) = date(day, lang, "d MMM")
    fun dayName(day: Long, lang: String) = date(day, lang, "EEEE d MMM")

    /** Parse user-typed numbers, accepting commas and Arabic-Indic digits. */
    fun parse(text: String): Double? {
        val normalized = buildString {
            for (ch in text.trim()) {
                when (ch) {
                    in '٠'..'٩' -> append('0' + (ch - '٠'))
                    in '۰'..'۹' -> append('0' + (ch - '۰'))
                    ',', '٬', ' ' -> {}
                    '٫' -> append('.')
                    else -> append(ch)
                }
            }
        }
        return normalized.toDoubleOrNull()
    }
}
