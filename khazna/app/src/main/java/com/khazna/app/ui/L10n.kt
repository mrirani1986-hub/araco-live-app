package com.khazna.app.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.khazna.app.data.BoxEntity
import com.khazna.app.data.BoxKind
import com.khazna.app.data.VoucherType
import com.khazna.app.domain.Currency
import com.khazna.app.domain.Money
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Language & theme preferences live on the device (SharedPreferences), not in the database,
 * so they apply before the database opens. Arabic is the default.
 * Strings are written bilingually at the call site: tr("قبض", "Receive").
 */
object Lang {
    var isAr by mutableStateOf(true)
        private set
    /** "system" | "light" | "dark" */
    var theme by mutableStateOf("system")
        private set
    private lateinit var prefs: android.content.SharedPreferences

    fun init(c: Context) {
        prefs = c.getSharedPreferences("device", Context.MODE_PRIVATE)
        isAr = prefs.getString("lang", "ar") == "ar"
        theme = prefs.getString("theme", "system") ?: "system"
    }

    fun setArabic(ar: Boolean) { isAr = ar; if (::prefs.isInitialized) prefs.edit().putString("lang", if (ar) "ar" else "en").apply() }
    fun setThemeMode(m: String) { theme = m; if (::prefs.isInitialized) prefs.edit().putString("theme", m).apply() }

    fun t(ar: String, en: String) = if (isAr) ar else en
}

@Composable fun tr(ar: String, en: String) = if (Lang.isAr) ar else en

object Fmt {
    private val zone get() = ZoneId.systemDefault()
    private fun two(n: Int) = n.toString().padStart(2, '0')

    fun date(ms: Long): String { val d = Instant.ofEpochMilli(ms).atZone(zone); return "${two(d.dayOfMonth)}/${two(d.monthValue)}/${d.year}" }
    fun date(d: LocalDate) = "${two(d.dayOfMonth)}/${two(d.monthValue)}/${d.year}"
    fun time(ms: Long): String { val d = Instant.ofEpochMilli(ms).atZone(zone); return "${two(d.hour)}:${two(d.minute)}" }
    fun dateTime(ms: Long) = "${date(ms)}  ${time(ms)}"
    fun localDate(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    fun startOf(d: LocalDate): Long = d.atStartOfDay(zone).toInstant().toEpochMilli()
    fun endOf(d: LocalDate): Long = d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

    fun money(amount: Long, c: Currency, signed: Boolean = false) = Money.format(amount, c, Lang.isAr, signed)
    fun cur(c: Currency) = if (Lang.isAr) (if (c == Currency.USD) "دولار" else "ليرة") else c.name
    fun curShort(c: Currency) = if (c == Currency.USD) "$" else if (Lang.isAr) "ل.ل" else "LBP"

    fun days(n: Long) = if (Lang.isAr) when {
        n == 0L -> "اليوم"
        n == 1L -> "يوم واحد"
        n == 2L -> "يومان"
        n in 3..10 -> "$n أيام"
        else -> "$n يوماً"
    } else if (n == 1L) "1 day" else "$n days"
}

fun VoucherType.label(): String = when (this) {
    VoucherType.OPENING -> Lang.t("رصيد افتتاحي", "Opening balance")
    VoucherType.RECEIPT -> Lang.t("سند قبض", "Receipt")
    VoucherType.PAYMENT -> Lang.t("سند صرف", "Payment")
    VoucherType.ADVANCE -> Lang.t("سلفة موظف", "Employee advance")
    VoucherType.ADVANCE_REPAY -> Lang.t("سداد سلفة نقداً", "Advance repaid")
    VoucherType.ADVANCE_DEDUCT -> Lang.t("خصم سلفة من الراتب", "Advance deducted")
    VoucherType.SALARY -> Lang.t("دفع راتب", "Salary payment")
    VoucherType.FLOAT_ISSUE -> Lang.t("عهدة عمل", "Work float")
    VoucherType.FLOAT_SETTLE -> Lang.t("تسوية عهدة", "Float settlement")
    VoucherType.TRANSFER -> Lang.t("تحويل بين الصناديق", "Transfer")
    VoucherType.EXCHANGE -> Lang.t("صرف عملة", "Currency exchange")
    VoucherType.BANK_DEPOSIT -> Lang.t("إيداع في البنك", "Bank deposit")
    VoucherType.HANDOVER -> Lang.t("تسليم للإدارة", "Handover to owner")
    VoucherType.CUSTOMER_DUE -> Lang.t("مبلغ مستحق على زبون", "Amount due")
    VoucherType.ADJUSTMENT -> Lang.t("فرق جرد", "Count difference")
    VoucherType.VOID -> Lang.t("إلغاء سند", "Void")
}

fun BoxEntity.displayName(): String = when {
    !Lang.isAr && kind == BoxKind.MAIN && name == "الخزنة الرئيسية" -> "Main safe"
    !Lang.isAr && kind == BoxKind.PETTY && name == "صندوق النثرية" -> "Petty cash"
    else -> name
}

fun actionLabel(a: String) = when (a) {
    "CREATE" -> Lang.t("إنشاء", "Create")
    "VOID" -> Lang.t("إلغاء", "Void")
    "OPEN" -> Lang.t("فتح صندوق", "Open box")
    "CLOSE" -> Lang.t("إقفال صندوق", "Close box")
    "REOPEN" -> Lang.t("إعادة فتح", "Reopen")
    "SETTINGS" -> Lang.t("تعديل إعدادات", "Settings change")
    "BACKUP" -> Lang.t("نسخ احتياطي", "Backup")
    "RESTORE" -> Lang.t("استعادة", "Restore")
    "LOGIN" -> Lang.t("دخول", "Unlock")
    else -> a
}
