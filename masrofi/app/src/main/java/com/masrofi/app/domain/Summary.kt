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

    /** Due date of [bill] inside cycle [r] (first matching day of month on/after the start). */
    fun dueDate(bill: Bill, r: CycleRange): LocalDate {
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
        val unpaid = if (r.isCurrent) bills.filter { it.active && paymentFor(it.id, r.cycle.id) == null } else emptyList()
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
        )
    }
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
) {
    val overAllowanceToday: Boolean get() = range.isCurrent && todayDiscretionary > 0 && todayDiscretionary > dailyAllowance.coerceAtLeast(0.0)
    val cycleEnded: Boolean get() = range.isCurrent && daysLeft == 0L
}
