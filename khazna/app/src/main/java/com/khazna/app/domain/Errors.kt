package com.khazna.app.domain

/**
 * Business-rule violations. Each one carries a plain-language message telling the cashier
 * what happened and what to do, in Arabic and English.
 */
sealed class KhaznaException(val ar: String, val en: String) : Exception(en) {
    fun text(arabic: Boolean) = if (arabic) ar else en

    class BoxClosed(boxName: String) : KhaznaException(
        "الصندوق \"$boxName\" مقفل. افتح الصندوق أولاً ثم أعد المحاولة.",
        "The box \"$boxName\" is closed. Open it first, then try again."
    )

    class InsufficientFunds(boxName: String, val available: Long, val currency: Currency) : KhaznaException(
        "الرصيد غير كافٍ في \"$boxName\". المتوفر: ${Money.format(available, currency, true)}. خفّض المبلغ أو حوّل إلى الصندوق أولاً.",
        "Not enough cash in \"$boxName\". Available: ${Money.format(available, currency, false)}. Lower the amount or transfer cash in first."
    )

    class InvalidAmount : KhaznaException("أدخل مبلغاً أكبر من صفر.", "Enter an amount greater than zero.")

    class ReasonRequired : KhaznaException("اكتب سبباً أو ملاحظة لهذا الفرق.", "Write a reason or note for this difference.")

    class AlreadyVoided : KhaznaException("هذا السند ملغى من قبل. لا يمكن إلغاؤه مرة ثانية.", "This voucher is already voided. It cannot be voided twice.")

    class NotVoidable : KhaznaException(
        "لا يمكن إلغاء هذا النوع من السندات. صحّح عبر سند جديد.",
        "This kind of voucher cannot be voided. Correct it with a new voucher."
    )

    class ManagerPinRequired : KhaznaException("هذه العملية تحتاج رمز المدير.", "This action needs the manager PIN.")

    class SessionAlreadyOpen(boxName: String) : KhaznaException(
        "الصندوق \"$boxName\" مفتوح أصلاً.", "The box \"$boxName\" is already open."
    )

    class NoOpenSession(boxName: String) : KhaznaException(
        "لا توجد جلسة مفتوحة للصندوق \"$boxName\".", "There is no open session for \"$boxName\"."
    )

    class AdvanceLimitExceeded(val limit: Long, val currency: Currency, val outstanding: Long) : KhaznaException(
        "تتجاوز السلفة الحد المسموح (${Money.format(limit, currency, true)}). الرصيد الحالي: ${Money.format(outstanding, currency, true)}. يلزم رمز المدير.",
        "This advance goes over the limit (${Money.format(limit, currency, false)}). Outstanding: ${Money.format(outstanding, currency, false)}. Manager PIN needed."
    )

    class MoreThanOwed(val owed: Long, val currency: Currency) : KhaznaException(
        "المبلغ أكبر من المتبقي على الموظف (${Money.format(owed, currency, true)}).",
        "The amount is more than the employee owes (${Money.format(owed, currency, false)})."
    )

    class FloatNotOpen : KhaznaException("هذه العهدة ليست مفتوحة.", "This work float is not open.")

    class SameBox : KhaznaException("اختر صندوقين مختلفين للتحويل.", "Choose two different boxes for a transfer.")

    class SameCurrency : KhaznaException("اختر عملتين مختلفتين للصرف.", "Choose two different currencies to exchange.")

    class InvalidRate : KhaznaException("سعر الصرف غير صالح. أدخل رقماً أكبر من صفر.", "Invalid exchange rate. Enter a number above zero.")

    class NotFound : KhaznaException("السجل غير موجود.", "Record not found.")

    class NameRequired : KhaznaException("الاسم مطلوب.", "A name is required.")

    class Message(ar: String, en: String) : KhaznaException(ar, en)
}
