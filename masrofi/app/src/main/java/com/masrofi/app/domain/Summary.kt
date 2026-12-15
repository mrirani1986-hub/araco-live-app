package com.masrofi.app.domain

import com.masrofi.app.data.AppSettings
import com.masrofi.app.data.Bill
import com.masrofi.app.data.BillPayment
import com.masrofi.app.data.Category
import com.masrofi.app.data.Cycle
import com.masrofi.app.data.Expense
import com.masrofi.app.data.Income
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
) {
    val ranges: List<CycleRange> = CycleMath.ranges(cycles)
    val current: CycleRange? get() = ranges.lastOrNull()
    private val categoryById = categories.associateBy { it.id }

    fun category(id: Long): Category? = categoryById[id] ?: categories.firstOrNull { it.key == "other" }
    fun rangeOf(cycleId: Long): CycleRange? = ranges.firstOrNull { it.cycle.id == cycleId }
    fun expensesIn(r: CycleRange) = expenses.filter { r.contains(it.day) }
    fun incomesIn(r: CycleRange) = incomes.filter { r.contains(it.day) }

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
        val start = LocalDate.ofEpochDay(r.cycle.startDay)
        val inStartMonth = CycleMath.paydayIn(start.year, start.monthValue, bill.dueDay)
        if (!inStartMonth.isBefore(start)) return inStartMonth
        val n = start.plusMonths(1)
        return CycleMath.paydayIn(n.year, n.monthValue, bill.dueDay)
    }

    fun summary(r: CycleRange, today: Long = CycleMath.today()): CycleSummary {
        val s = settings
        val exp = expensesIn(r)
        val inc = incomesIn(r)
        val income = inc.sumOf { s.toMain(it.amount, it.currency) }
        val spent = exp.sumOf { s.toMain(it.amount, it.currency) }
        val remaining = income - spent
        val unpaid = if (r.isCurrent) billsDueIn(r).filter { paymentOf(it, r.cycle.id) == null } else emptyList()
        val unpaidTotal = unpaid.sumOf { s.toMain(it.amount, it.currency) }
        val afterBills = remaining - unpaidTotal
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
            range = r, income = income, spent = spent, remaining = remaining,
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

data class CycleSummary(
    val range: CycleRange,
    val income: Double,
    val spent: Double,
    val remaining: Double,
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
