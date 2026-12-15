package com.khazna.app.domain

/**
 * All money in Khazna is a [Long] in the smallest unit of its currency:
 * USD in cents, LBP in whole liras. Float and Double are never used for money.
 */
enum class Currency(val minorDigits: Int, val symbolAr: String, val symbolEn: String) {
    USD(2, "$", "$"),
    LBP(0, "ل.ل", "LBP");

    /** Number of minor units in one major unit (100 for USD, 1 for LBP). */
    val factor: Long get() = if (minorDigits == 2) 100L else 1L
}

object Money {

    /** Integer division rounded half away from zero, without floating point. */
    fun divRound(numerator: Long, denominator: Long): Long {
        require(denominator > 0) { "denominator must be positive" }
        val neg = numerator < 0
        val n = Math.abs(numerator)
        val q = n / denominator
        val r = n % denominator
        val rounded = if (r * 2 >= denominator) q + 1 else q
        return if (neg) -rounded else rounded
    }

    /** LBP (whole liras) to USD cents at [rate] LBP per 1 USD. */
    fun lbpToUsdCents(lbp: Long, rate: Long): Long = divRound(Math.multiplyExact(lbp, 100L), rate)

    /** USD cents to LBP at [rate] LBP per 1 USD. */
    fun usdCentsToLbp(cents: Long, rate: Long): Long = divRound(Math.multiplyExact(cents, rate), 100L)

    /** Convert an amount between the two currencies at [rate] LBP per 1 USD. */
    fun convert(amount: Long, from: Currency, to: Currency, rate: Long): Long = when {
        from == to -> amount
        from == Currency.LBP -> lbpToUsdCents(amount, rate)
        else -> usdCentsToLbp(amount, rate)
    }

    /** Groups digits with commas, Western digits always. */
    private fun group(n: Long): String {
        val s = n.toString()
        val sb = StringBuilder()
        for (i in s.indices) {
            if (i > 0 && (s.length - i) % 3 == 0) sb.append(',')
            sb.append(s[i])
        }
        return sb.toString()
    }

    /**
     * Plain number, e.g. 123456 USD → "1,234.56", 8950000 LBP → "8,950,000".
     * [trimZeroCents] shows "1,500" instead of "1,500.00" for whole dollars.
     */
    fun number(amount: Long, currency: Currency, trimZeroCents: Boolean = false): String {
        val neg = amount < 0
        val abs = Math.abs(amount)
        val body = if (currency.minorDigits == 2) {
            val major = abs / 100
            val minor = abs % 100
            if (trimZeroCents && minor == 0L) group(major)
            else group(major) + "." + minor.toString().padStart(2, '0')
        } else group(abs)
        return if (neg) "-$body" else body
    }

    /** Number with currency, e.g. "$1,234.56" or "8,950,000 ل.ل". */
    const val LRI = "\u2066"
    const val PDI = "\u2069"

    /** Removes the direction marks added by [format] (for plain-text uses such as file names). */
    fun plain(s: String) = s.replace(LRI, "").replace(PDI, "")

    fun format(amount: Long, currency: Currency, arabic: Boolean = true, signed: Boolean = false): String {
        val sign = when {
            amount < 0 -> "−"
            signed && amount > 0 -> "+"
            else -> ""
        }
        val n = number(Math.abs(amount), currency)
        // The figure is wrapped in a left-to-right isolate so "−$5.00" never turns into
        // "$5.00−" inside Arabic text.
        return when (currency) {
            Currency.USD -> "$LRI$sign$$n$PDI"
            Currency.LBP -> if (arabic) "$LRI$sign$n$PDI ل.ل" else "$LRI$sign$n$PDI LBP"
        }
    }

    /**
     * Parses user input ("1,234.5", "1234", "٫") into minor units. Returns null when not a valid
     * non-negative amount or when it has more decimals than the currency allows.
     */
    fun parse(text: String, currency: Currency): Long? {
        val cleaned = buildString {
            for (c in text.trim()) {
                when (c) {
                    in '0'..'9' -> append(c)
                    in '٠'..'٩' -> append('0' + (c - '٠'))
                    in '۰'..'۹' -> append('0' + (c - '۰'))
                    '.', '٫' -> append('.')
                    ',', '٬', ' ' -> {}
                    else -> return null
                }
            }
        }
        if (cleaned.isEmpty() || cleaned == ".") return null
        val parts = cleaned.split('.')
        if (parts.size > 2) return null
        val major = parts[0].ifEmpty { "0" }
        val minor = if (parts.size == 2) parts[1] else ""
        if (minor.length > currency.minorDigits) return null
        if (major.length > 15) return null
        val majorL = major.toLong()
        val minorL = if (currency.minorDigits == 0) 0L else minor.padEnd(currency.minorDigits, '0').ifEmpty { "0" }.toLong()
        return majorL * currency.factor + minorL
    }

    /** Whole major units to minor units (e.g. dollars → cents). */
    fun major(units: Long, currency: Currency): Long = units * currency.factor
}

/** A pair of balances, one per currency. They are never added together. */
data class Pair2(val usd: Long, val lbp: Long) {
    operator fun get(c: Currency) = if (c == Currency.USD) usd else lbp
    operator fun plus(o: Pair2) = Pair2(usd + o.usd, lbp + o.lbp)
    companion object { val ZERO = Pair2(0, 0) }
}
