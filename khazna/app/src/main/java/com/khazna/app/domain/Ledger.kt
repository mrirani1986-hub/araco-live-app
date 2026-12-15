package com.khazna.app.domain

import com.khazna.app.data.CashMovementEntity
import com.khazna.app.data.ExpenseLineEntity
import com.khazna.app.data.ExpenseSource
import com.khazna.app.data.LedgerDao
import com.khazna.app.data.MoveKind
import com.khazna.app.data.PartyEntryEntity
import com.khazna.app.data.PartyType
import com.khazna.app.data.VoucherEntity
import com.khazna.app.data.VoucherType

/** Lines of the "where did the money go" report. */
enum class WhereKey(val ar: String, val en: String, val kinds: Set<MoveKind>) {
    CUSTOMERS("مقبوضات من الزبائن", "Received from customers", setOf(MoveKind.CUSTOMER_IN)),
    OTHER_IN("مقبوضات أخرى", "Other receipts", setOf(MoveKind.OTHER_IN)),
    ADVANCE_REPAID("سلف مستردة نقداً", "Advances repaid in cash", setOf(MoveKind.ADVANCE_REPAY_IN)),
    EXPENSES("مصاريف (مباشرة وعبر العهد)", "Expenses (direct and via floats)", setOf(MoveKind.EXPENSE_OUT)),
    SALARIES("رواتب مدفوعة نقداً (صافي)", "Salaries paid in cash (net)", setOf(MoveKind.SALARY_OUT)),
    ADVANCES("سلف للموظفين", "Advances to employees", setOf(MoveKind.ADVANCE_OUT)),
    FLOATS("عهد مفتوحة لدى الموظفين (صافي)", "Open work floats (net change)",
        setOf(MoveKind.FLOAT_OUT, MoveKind.FLOAT_RETURN_IN, MoveKind.FLOAT_EXTRA_OUT)),
    TRANSFER_IN("تحويل من صناديق أخرى", "Transfers from other boxes", setOf(MoveKind.TRANSFER_IN)),
    TRANSFER_OUT("تحويل إلى صناديق أخرى", "Transfers to other boxes", setOf(MoveKind.TRANSFER_OUT)),
    EXCHANGE_IN("صرف عملة (وارد)", "Currency exchange (in)", setOf(MoveKind.EXCHANGE_IN)),
    EXCHANGE_OUT("صرف عملة (صادر)", "Currency exchange (out)", setOf(MoveKind.EXCHANGE_OUT)),
    BANK("إيداع في البنك", "Bank deposits", setOf(MoveKind.BANK_OUT)),
    HANDOVER("تسليم للإدارة", "Handed over to owner", setOf(MoveKind.HANDOVER_OUT)),
    DIFF("فروقات الجرد (عجز / زيادة)", "Count differences (short / over)", setOf(MoveKind.DIFF));

    fun label(arabic: Boolean) = if (arabic) ar else en
}

data class WhereLine(val key: WhereKey, val amount: Long)

data class WhereResult(
    val currency: Currency,
    val opening: Long,
    val ins: List<WhereLine>,
    val outs: List<WhereLine>,
    val closing: Long,
) {
    val totalIn get() = ins.sumOf { it.amount }
    val totalOut get() = outs.sumOf { it.amount }
    /** The equation must always hold; shown on screen as a check. */
    val balances get() = opening + totalIn - totalOut == closing
}

object Ledger {

    /**
     * Builds "where did the money go" for one currency over [from, to) for the given boxes
     * (null = all boxes). Pure function over movements and expense lines.
     *
     * Opening = movements before [from] plus setup opening balances inside the range.
     * Expenses = direct expense cash + purchases settled from floats.
     * Open floats (net) = float cash out − float cash returned − float purchases.
     * Transfers whose two legs are both inside the selected boxes cancel out and are hidden.
     */
    fun where(
        movements: List<CashMovementEntity>,
        expenses: List<ExpenseLineEntity>,
        currency: Currency,
        from: Long,
        to: Long,
        boxIds: Set<Long>? = null,
    ): WhereResult {
        val inScope = movements.filter { it.currency == currency && (boxIds == null || it.boxId in boxIds) }
        val before = inScope.filter { it.createdAt < from }.sumOf { it.amount }
        val range = inScope.filter { it.createdAt in from until to }
        val openingInRange = range.filter { it.kind == MoveKind.OPENING }.sumOf { it.amount }
        val flows = range.filter { it.kind != MoveKind.OPENING }

        // internal transfers: both legs within scope -> drop both
        val internalVouchers = flows.filter { it.kind == MoveKind.TRANSFER_IN || it.kind == MoveKind.TRANSFER_OUT }
            .groupBy { it.voucherId }.filter { (_, legs) -> legs.any { it.amount > 0 } && legs.any { it.amount < 0 } }.keys
        val external = flows.filterNot { it.voucherId in internalVouchers && (it.kind == MoveKind.TRANSFER_IN || it.kind == MoveKind.TRANSFER_OUT) }

        fun s(vararg kinds: MoveKind) = external.filter { it.kind in kinds }.sumOf { it.amount }
        val floatPurchases = expenses.filter {
            it.currency == currency && it.source == ExpenseSource.FLOAT && it.createdAt in from until to &&
                (boxIds == null || it.boxId in boxIds)
        }.sumOf { it.amount }

        val contribution = linkedMapOf(
            WhereKey.CUSTOMERS to s(MoveKind.CUSTOMER_IN),
            WhereKey.OTHER_IN to s(MoveKind.OTHER_IN),
            WhereKey.ADVANCE_REPAID to s(MoveKind.ADVANCE_REPAY_IN),
            WhereKey.TRANSFER_IN to s(MoveKind.TRANSFER_IN),
            WhereKey.EXCHANGE_IN to s(MoveKind.EXCHANGE_IN),
            WhereKey.EXPENSES to s(MoveKind.EXPENSE_OUT) - floatPurchases,
            WhereKey.SALARIES to s(MoveKind.SALARY_OUT),
            WhereKey.ADVANCES to s(MoveKind.ADVANCE_OUT),
            WhereKey.FLOATS to s(MoveKind.FLOAT_OUT, MoveKind.FLOAT_EXTRA_OUT, MoveKind.FLOAT_RETURN_IN) + floatPurchases,
            WhereKey.TRANSFER_OUT to s(MoveKind.TRANSFER_OUT),
            WhereKey.EXCHANGE_OUT to s(MoveKind.EXCHANGE_OUT),
            WhereKey.BANK to s(MoveKind.BANK_OUT),
            WhereKey.HANDOVER to s(MoveKind.HANDOVER_OUT),
            WhereKey.DIFF to s(MoveKind.DIFF),
        )
        val ins = contribution.filter { it.value > 0 }.map { WhereLine(it.key, it.value) }
        val outs = contribution.filter { it.value < 0 }.map { WhereLine(it.key, -it.value) }
        val closing = inScope.filter { it.createdAt < to }.sumOf { it.amount }
        return WhereResult(currency, before + openingInRange, ins, outs, closing)
    }

    /** Signed balance per box and currency. */
    fun boxBalances(movements: List<CashMovementEntity>, until: Long = Long.MAX_VALUE): Map<Long, Pair2> =
        movements.filter { it.createdAt < until }.groupBy { it.boxId }.mapValues { (_, l) ->
            Pair2(l.filter { it.currency == Currency.USD }.sumOf { it.amount }, l.filter { it.currency == Currency.LBP }.sumOf { it.amount })
        }

    fun partyBalance(entries: List<PartyEntryEntity>, type: PartyType, id: Long): Pair2 {
        val l = entries.filter {
            it.partyType == type && when (type) {
                PartyType.CUSTOMER -> it.customerId == id
                else -> it.employeeId == id
            }
        }
        return Pair2(l.filter { it.currency == Currency.USD }.sumOf { it.amount }, l.filter { it.currency == Currency.LBP }.sumOf { it.amount })
    }

    /** Total expenses (all sources) per currency over [from, to). Voids net out automatically. */
    fun expenseTotal(expenses: List<ExpenseLineEntity>, currency: Currency, from: Long = Long.MIN_VALUE, to: Long = Long.MAX_VALUE) =
        expenses.filter { it.currency == currency && it.createdAt in from until to }.sumOf { it.amount }

    /**
     * Today's money in / out per currency. Internal transfers and setup opening balances are
     * excluded (they are not money entering or leaving the company).
     */
    fun inOut(movements: List<CashMovementEntity>, currency: Currency, from: Long, to: Long): Pair<Long, Long> {
        val l = movements.filter {
            it.currency == currency && it.createdAt in from until to &&
                it.kind != MoveKind.TRANSFER_IN && it.kind != MoveKind.TRANSFER_OUT && it.kind != MoveKind.OPENING
        }
        // a void of an "in" is a negative "in", so group by kind direction, not by sign
        val inKinds = setOf(MoveKind.CUSTOMER_IN, MoveKind.OTHER_IN, MoveKind.ADVANCE_REPAY_IN, MoveKind.FLOAT_RETURN_IN, MoveKind.EXCHANGE_IN)
        val ins = l.filter { it.kind in inKinds || (it.kind == MoveKind.DIFF && it.amount > 0) }.sumOf { it.amount }
        val outs = -l.filter { it.kind !in inKinds && !(it.kind == MoveKind.DIFF && it.amount > 0) }.sumOf { it.amount }
        return ins to outs
    }

    /** Amount needed to bring a petty-cash box back to its target (never negative). */
    fun topUpSuggestion(target: Long, balance: Long): Long = (target - balance).coerceAtLeast(0)
}

/** Snapshot of everything; used by reports and the home screen. Small data → computed in memory. */
data class Book(
    val vouchers: List<VoucherEntity>,
    val movements: List<CashMovementEntity>,
    val parties: List<PartyEntryEntity>,
    val expenses: List<ExpenseLineEntity>,
) {
    val byId: Map<Long, VoucherEntity> by lazy { vouchers.associateBy { it.id } }
    companion object {
        suspend fun load(dao: LedgerDao) = Book(dao.vouchers(), dao.movements(), dao.partyEntries(), dao.expenses())
    }
}

fun VoucherType.isCashless() = this == VoucherType.ADVANCE_DEDUCT || this == VoucherType.CUSTOMER_DUE
