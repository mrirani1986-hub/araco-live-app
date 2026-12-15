package com.masrofi.app.domain

import com.masrofi.app.data.AppSettings
import com.masrofi.app.data.Bill
import com.masrofi.app.data.BillPayment
import com.masrofi.app.data.Category
import com.masrofi.app.data.Cycle
import com.masrofi.app.data.Expense
import com.masrofi.app.data.Income
import com.masrofi.app.data.Debt
import com.masrofi.app.data.DebtPayment
import com.masrofi.app.data.RecurringIncome
import com.masrofi.app.data.SavingsDeposit
import com.masrofi.app.data.SavingsGoal
import java.time.LocalDate

/** Everything the UI needs, loaded once and recomputed when any table changes. */
data class Snapshot(
    val settings: AppSettings,
    val categories: List<Category>,
    val cycles: List<Cycle>,
    val expenses: List<Expense>,
    val incomes: List<Income>,
    val bills: List<Bill>,
    val payments: List<BillPayment>,
    val recurringIncomes: List<RecurringIncome> = emptyList(),
    val goals: List<SavingsGoal> = emptyList(),
    val deposits: List<SavingsDeposit> = emptyList(),
    val debts: List<Debt> = emptyList(),
    val debtPayments: List<DebtPayment> = emptyList(),
) {
    val ranges: List<CycleRange> = CycleMath.ranges(cycles)
    val current: CycleRange? get() = ranges.lastOrNull()
    private val categoryById = categories.associateBy { it.id }

    fun category(id: Long): Category? = categoryById[id] ?: categories.firstOrNull { it.key == "other" }
    fun rangeOf(cycleId: Long): CycleRange? = ranges.firstOrNull { it.cycle.id == cycleId }
    fun expensesIn(r: CycleRange) = expenses.filter { r.contains(it.day) }
    fun incomesIn(r: CycleRange) = incomes.filter { r.contains(it.day) }
    fun depositsIn(r: CycleRange) = deposits.filter { r.contains(it.day) }

    /** Entry that received [ri] in cycle [r], if any. */
    fun receivedIn(ri: RecurringIncome, r: CycleRange): Income? = incomes.firstOrNull { it.recurringId == ri.id && r.contains(it.day) }

    /** Recurring income still expected in the current cycle. */
    fun pendingRecurring(): List<RecurringIncome> {
        val r = current ?: return emptyList()
        return recurringIncomes.filter { it.active && receivedIn(it, r) == null }
    }

    private val expenseById by lazy { expenses.associateBy { it.id } }
    private val incomeById by lazy { incomes.associateBy { it.id } }

    /** Amount and currency of a repayment; a linked expense / income is the source of truth (it may have been edited). */
    fun paymentValue(p: DebtPayment): Pair<Double, String> {
        p.expenseId?.let { id -> expenseById[id]?.let { return it.amount to it.currency } }
        p.incomeId?.let { id -> incomeById[id]?.let { return it.amount to it.currency } }
        return p.amount to p.currency
    }

    fun paymentsOf(d: Debt) = debtPayments.filter { it.debtId == d.id }

    fun debtStatuses(today: Long = CycleMath.today()): List<DebtStatus> = debts.map { debtStatus(it, today) }

    fun debtStatus(d: Debt, today: Long = CycleMath.today()): DebtStatus {
        val pays = paymentsOf(d)
        fun inDebtCur(p: DebtPayment) = paymentValue(p).let { (a, c) -> settings.convert(a, c, d.currency) }
        val paid = pays.sumOf { inDebtCur(it) }
        val remaining = (d.amount - paid).coerceAtLeast(0.0)
        val settled = remaining < 0.005 || (d.currency == com.masrofi.app.data.Currency.LBP && remaining < 1.0)
        val r = current
        var nextDue: Long? = null
        var dueNow = 0.0 // what should be paid by the end of the current cycle (debt currency)
        if (!settled) {
            if (d.hasInstallments && r != null) {
                // Only payments from the cycle's real start (the first cycle also covers older history).
                val paidInCycle = pays.filter { it.day >= r.cycle.startDay && r.contains(it.day) }.sumOf { inDebtCur(it) }
                val dateThis = CycleMath.dayInCycle(d.installmentDay!!, r.cycle.startDay).toEpochDay()
                val owedThis = if (dateThis >= d.startDay && dateThis <= r.cycle.plannedEndDay) (d.installment!! - paidInCycle).coerceAtLeast(0.0) else 0.0
                if (owedThis > 0.005) {
                    nextDue = dateThis
                    dueNow = minOf(owedThis, remaining)
                } else {
                    nextDue = CycleMath.dayInCycle(d.installmentDay, r.cycle.plannedEndDay + 1).toEpochDay()
                }
                // The final date wins once it is closer.
                d.dueDate?.let { if (it <= nextDue) { nextDue = it; if (it <= r.cycle.plannedEndDay) dueNow = remaining } }
            } else if (d.dueDate != null) {
                nextDue = d.dueDate
                if (r != null && d.dueDate <= r.cycle.plannedEndDay) dueNow = remaining
            }
        }
        return DebtStatus(
            debt = d, paid = paid, remaining = remaining, settled = settled, nextDue = nextDue,
            overdue = nextDue != null && nextDue < today, dueThisCycle = dueNow,
        )
    }

    fun goalStatuses(today: Long = CycleMath.today()): List<GoalStatus> = goals.map { g ->
        val saved = deposits.filter { it.goalId == g.id }.sumOf { settings.convert(it.amount, it.currency, g.currency) }
        val left = (g.target - saved).coerceAtLeast(0.0)
        // Suggested deposit per month to hit the deadline.
        val perMonth = g.deadline?.takeIf { left > 0 }?.let { d ->
            val months = Math.ceil((d - today + 1).coerceAtLeast(1) / 30.44).coerceAtLeast(1.0)
            left / months
        }
        GoalStatus(g, saved, left, perMonth, overdue = g.deadline != null && g.deadline < today && left > 0)
    }

    fun paymentFor(billId: Long, cycleId: Long) = payments.firstOrNull { it.billId == billId && it.cycleId == cycleId }

    /** Payment that settles [bill] for cycle [cycleId]: one-time bills are settled by any payment. */
    fun paymentOf(bill: Bill, cycleId: Long): BillPayment? =
        if (bill.isRecurring) paymentFor(bill.id, cycleId) else payments.firstOrNull { it.billId == bill.id }

    /** Bills to pay in cycle [r]: monthly ones, plus one-time bills due by the end of the cycle (overdue included). */
    fun billsDueIn(r: CycleRange): List<Bill> = bills.filter { b ->
        b.active && (b.isRecurring || b.dueDate!! <= r.cycle.plannedEndDay)
    }

    /** One-time bills due after the current cycle (e.g. next month). */
    fun upcomingBills(): List<Bill> {
        val r = current ?: return emptyList()
        return bills.filter { it.active && !it.isRecurring && it.dueDate!! > r.cycle.plannedEndDay && paymentOf(it, r.cycle.id) == null }
            .sortedBy { it.dueDate }
    }

    /** What the next cycle will cost in bills: every monthly bill + one-time bills dated in it. */
    fun nextCycleBillsTotal(): Double {
        val r = current ?: return 0.0
        val nextStart = LocalDate.ofEpochDay(r.cycle.plannedEndDay + 1)
        val nextEnd = CycleMath.plannedEnd(nextStart, settings.payday).toEpochDay()
        return bills.filter { b -> b.active && (b.isRecurring || b.dueDate!! in nextStart.toEpochDay()..nextEnd && paymentOf(b, r.cycle.id) == null) }
            .sumOf { settings.toMain(it.amount, it.currency) }
    }

    /** Due date of [bill] inside cycle [r] (first matching day of month on/after the start). */
    fun dueDate(bill: Bill, r: CycleRange): LocalDate {
        bill.dueDate?.let { return LocalDate.ofEpochDay(it) }
        return CycleMath.dayInCycle(bill.dueDay, r.cycle.startDay)
    }

    /** Day [ri] is expected in cycle [r]. */
    fun expectedDate(ri: RecurringIncome, r: CycleRange): LocalDate = CycleMath.dayInCycle(ri.dayOfMonth, r.cycle.startDay)

    fun summary(r: CycleRange, today: Long = CycleMath.today()): CycleSummary {
        val s = settings
        val exp = expensesIn(r)
        val inc = incomesIn(r)
        val income = inc.sumOf { s.toMain(it.amount, it.currency) }
        val spent = exp.sumOf { s.toMain(it.amount, it.currency) }
        // Money moved to savings goals is set aside: it leaves the balance but isn't "spending".
        val saved = depositsIn(r).sumOf { s.toMain(it.amount, it.currency) }
        val remaining = income - spent - saved
        val unpaid = if (r.isCurrent) billsDueIn(r).filter { paymentOf(it, r.cycle.id) == null } else emptyList()
        val unpaidTotal = unpaid.sumOf { s.toMain(it.amount, it.currency) }
        // Debt installments / due debts I still have to pay this cycle are reserved like bills.
        val debtDue = if (r.isCurrent) debtStatuses(today).filter { it.debt.iOwe }.sumOf { s.toMain(it.dueThisCycle, it.debt.currency) } else 0.0
        val afterBills = remaining - unpaidTotal - debtDue
        val daysLeft = if (r.isCurrent) (r.cycle.plannedEndDay - today + 1).coerceAtLeast(0) else 0L
        val todayExp = exp.filter { it.day == today }
        val todaySpent = todayExp.sumOf { s.toMain(it.amount, it.currency) }
        // Discretionary spending today (bill payments excluded: they were already reserved).
        val todayDiscretionary = todayExp.filter { it.billId == null }.sumOf { s.toMain(it.amount, it.currency) }
        // Allowance is based on the balance at the start of today so it stays stable during the day.
        val allowance = (afterBills + todayDiscretionary) / daysLeft.coerceAtLeast(1)
        val byCategory = exp.groupBy { it.categoryId }
            .mapValues { (_, v) -> v.sumOf { s.toMain(it.amount, it.currency) } }
            .toList().sortedByDescending { it.second }
        val byDay = exp.groupBy { it.day }.mapValues { (_, v) -> v.sumOf { s.toMain(it.amount, it.currency) } }
        return CycleSummary(
            range = r, income = income, spent = spent, remaining = remaining, saved = saved, debtDue = debtDue,
            expectedIncome = if (r.isCurrent) pendingRecurring().sumOf { s.toMain(it.amount, it.currency) } else 0.0,
            unpaidBills = unpaid, unpaidTotal = unpaidTotal, afterBills = afterBills,
            daysLeft = daysLeft, dailyAllowance = allowance, todaySpent = todaySpent,
            todayDiscretionary = todayDiscretionary,
            usedFraction = if (income > 0) (spent / income) else if (spent > 0) 1.0 else 0.0,
            byCategory = byCategory, byDay = byDay,
            budgets = categories.filter { (it.budget ?: 0.0) > 0 }.map { c ->
                BudgetStatus(c, byCategory.firstOrNull { it.first == c.id }?.second ?: 0.0, s.toMain(c.budget!!, c.budgetCurrency ?: s.mainCurrency))
            }.sortedByDescending { it.fraction },
        )
    }
}

/** Spending of one category against its budget, both in the main currency. */
data class BudgetStatus(val category: Category, val spent: Double, val limit: Double) {
    val fraction: Double get() = if (limit > 0) spent / limit else 0.0
    val left: Double get() = limit - spent
}

/** Where a debt stands; amounts in the debt's own currency. */
data class DebtStatus(
    val debt: Debt,
    val paid: Double,
    val remaining: Double,
    val settled: Boolean,
    /** Next installment or the final due date, if any. */
    val nextDue: Long?,
    val overdue: Boolean,
    /** Still to pay (or receive) by the end of the current cycle. */
    val dueThisCycle: Double,
) {
    val fraction: Double get() = if (debt.amount > 0) (paid / debt.amount).coerceIn(0.0, 1.0) else 0.0
}

/** Progress of a savings goal, amounts in the goal's own currency. */
data class GoalStatus(val goal: SavingsGoal, val saved: Double, val left: Double, val suggestedPerMonth: Double?, val overdue: Boolean) {
    val fraction: Double get() = if (goal.target > 0) saved / goal.target else 0.0
    val reached: Boolean get() = goal.target > 0 && saved >= goal.target - 0.005
}

data class CycleSummary(
    val range: CycleRange,
    val income: Double,
    val spent: Double,
    val remaining: Double,
    /** Debt payments still due this cycle, reserved from the balance (main currency). */
    val debtDue: Double = 0.0,
    /** Net moved into savings goals during the cycle (main currency). */
    val saved: Double = 0.0,
    /** Recurring income not yet received this cycle (main currency, not part of the balance). */
    val expectedIncome: Double = 0.0,
    val unpaidBills: List<Bill>,
    val unpaidTotal: Double,
    val afterBills: Double,
    val daysLeft: Long,
    val dailyAllowance: Double,
    val todaySpent: Double,
    val todayDiscretionary: Double,
    val usedFraction: Double,
    val byCategory: List<Pair<Long, Double>>,
    val byDay: Map<Long, Double>,
    val budgets: List<BudgetStatus> = emptyList(),
) {
    val overAllowanceToday: Boolean get() = range.isCurrent && todayDiscretionary > 0 && todayDiscretionary > dailyAllowance.coerceAtLeast(0.0)
    val cycleEnded: Boolean get() = range.isCurrent && daysLeft == 0L
}
