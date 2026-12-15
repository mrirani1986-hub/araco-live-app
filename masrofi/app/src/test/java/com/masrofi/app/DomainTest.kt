package com.masrofi.app

import com.masrofi.app.data.AppSettings
import com.masrofi.app.data.Bill
import com.masrofi.app.data.BillPayment
import com.masrofi.app.data.Category
import com.masrofi.app.data.Currency
import com.masrofi.app.data.Cycle
import com.masrofi.app.data.Expense
import com.masrofi.app.data.Income
import com.masrofi.app.data.IncomeType
import com.masrofi.app.data.Debt
import com.masrofi.app.data.DebtDirection
import com.masrofi.app.data.DebtPayment
import com.masrofi.app.data.RecurringIncome
import com.masrofi.app.data.SavingsDeposit
import com.masrofi.app.data.SavingsGoal
import com.masrofi.app.domain.CycleMath
import com.masrofi.app.domain.Snapshot
import com.masrofi.app.util.Fmt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DomainTest {
    private fun d(s: String) = LocalDate.parse(s)

    @Test fun payday1_cycleIsWholeMonth() {
        assertEquals(d("2026-12-01"), CycleMath.lastPaydayOnOrBefore(d("2026-12-14"), 1))
        assertEquals(d("2026-12-31"), CycleMath.plannedEnd(d("2026-12-01"), 1))
        assertEquals(d("2026-12-31"), CycleMath.plannedEnd(d("2026-12-03"), 1))
    }

    @Test fun payday25_crossesMonths() {
        assertEquals(d("2026-11-25"), CycleMath.lastPaydayOnOrBefore(d("2026-12-14"), 25))
        assertEquals(d("2026-12-24"), CycleMath.plannedEnd(d("2026-11-25"), 25))
        // salary arrived 2 days early: still covers until the day before the following payday
        assertEquals(d("2027-01-24"), CycleMath.plannedEnd(d("2026-12-23"), 25))
    }

    @Test fun payday31_clampsToShortMonths() {
        assertEquals(d("2027-02-28"), CycleMath.nextPaydayAfter(d("2027-01-31"), 31))
        assertEquals(d("2027-02-27"), CycleMath.plannedEnd(d("2027-01-31"), 31))
    }

    @Test fun formatting() {
        assertEquals("1,234,500", Fmt.number(1_234_500.0, Currency.LBP))
        assertEquals("1,234.50", Fmt.number(1234.5, Currency.USD))
        assertEquals("1,234", Fmt.number(1234.0, Currency.USD))
        assertEquals("$1,234.50", Fmt.money(1234.5, Currency.USD, "LBP"))
        assertEquals("-$5", Fmt.money(-5.0, Currency.USD, "LBP"))
        assertEquals("89,500 ل.ل", Fmt.money(89_500.0, Currency.LBP, "ل.ل"))
        assertEquals("12,500.5", Fmt.typing("12500.5"))
        assertEquals(1500.0, Fmt.parse("١٬٥٠٠")!!, 0.0)
        assertEquals(89500.0, Fmt.parse("89,500")!!, 0.0)
    }

    @Test fun summary_allowanceAndBills() {
        val today = CycleMath.today()
        val start = today - 4
        val settings = AppSettings(onboarded = true, rate = 100_000.0, mainCurrency = Currency.USD)
        val cycle = Cycle(1, start, today + 5) // 6 days left including today
        val snap = Snapshot(
            settings = settings,
            categories = listOf(Category(1, "groceries", null, "🛒", 0, 0), Category(2, "other", null, "📦", 0, 1)),
            cycles = listOf(cycle),
            expenses = listOf(
                Expense(1, 100.0, Currency.USD, 1, day = start),
                Expense(2, 2_000_000.0, Currency.LBP, 1, day = today), // $20 today
                Expense(3, 50.0, Currency.USD, 2, day = today, billId = 7), // bill paid today
            ),
            incomes = listOf(Income(1, 1000.0, Currency.USD, IncomeType.SALARY, day = start)),
            bills = listOf(
                Bill(7, "Rent", 50.0, Currency.USD, 2, 1),
                Bill(8, "Generator", 3_000_000.0, Currency.LBP, 2, 10),
            ),
            payments = listOf(BillPayment(1, 7, 1, 3)),
        )
        val s = snap.summary(snap.current!!, today)
        assertEquals(1000.0, s.income, 1e-9)
        assertEquals(170.0, s.spent, 1e-9)
        assertEquals(830.0, s.remaining, 1e-9)
        assertEquals(1, s.unpaidBills.size)
        assertEquals(30.0, s.unpaidTotal, 1e-9)
        assertEquals(800.0, s.afterBills, 1e-9)
        assertEquals(6, s.daysLeft)
        // start-of-day balance after bills = 800 + 20 discretionary today → 820 / 6
        assertEquals(820.0 / 6, s.dailyAllowance, 1e-9)
        assertEquals(20.0, s.todayDiscretionary, 1e-9)
        assertFalse(s.overAllowanceToday)
        assertEquals(0.17, s.usedFraction, 1e-9)
    }

    @Test fun cycleRanges_pastCyclesEndBeforeNextStart() {
        val c1 = Cycle(1, 100, 129)
        val c2 = Cycle(2, 127, 157) // started early
        val snap = Snapshot(AppSettings(), emptyList(), listOf(c2, c1), emptyList(), emptyList(), emptyList(), emptyList())
        val r = snap.ranges
        assertEquals(126, r[0].endDay)
        assertTrue(r[1].isCurrent)
        assertTrue(r[1].contains(10_000))
        assertTrue(r[0].contains(126))
        assertFalse(r[0].contains(127))
    }

    @Test fun oneTimeBills_nextMonthIsUpcomingNotDueNow() {
        val today = CycleMath.today()
        val cycle = Cycle(1, today - 3, today + 10)
        val snap = Snapshot(
            settings = AppSettings(onboarded = true, rate = 100_000.0, payday = LocalDate.ofEpochDay(today - 3).dayOfMonth),
            categories = listOf(Category(1, "other", null, "📦", 0, 0)),
            cycles = listOf(cycle), expenses = emptyList(),
            incomes = listOf(Income(1, 1000.0, Currency.USD, IncomeType.SALARY, day = today - 3)),
            bills = listOf(
                Bill(1, "Internet", 30.0, Currency.USD, 1, 5),                          // monthly
                Bill(2, "School", 200.0, Currency.USD, 1, 1, dueDate = today + 20),     // next month, one-time
                Bill(3, "Car fix", 50.0, Currency.USD, 1, 1, dueDate = today - 1),      // overdue one-time
            ),
            payments = emptyList(),
        )
        val s = snap.summary(snap.current!!, today)
        assertEquals(listOf(1L, 3L), s.unpaidBills.map { it.id })
        assertEquals(80.0, s.unpaidTotal, 1e-9)
        assertEquals(listOf(2L), snap.upcomingBills().map { it.id })
        assertEquals(230.0, snap.nextCycleBillsTotal(), 1e-9)
        assertEquals(LocalDate.ofEpochDay(today + 20), snap.dueDate(snap.bills[1], snap.current!!))
        // Paying a one-time bill early settles it for good
        val paid = snap.copy(payments = listOf(BillPayment(1, 2, 1, 99)))
        assertEquals(emptyList<Bill>(), paid.upcomingBills())
        assertEquals(30.0, paid.nextCycleBillsTotal(), 1e-9)
    }

    @Test fun budgets_convertAndSortByUsage() {
        val today = CycleMath.today()
        val snap = Snapshot(
            settings = AppSettings(onboarded = true, rate = 100_000.0),
            categories = listOf(
                Category(1, "groceries", null, "🛒", 0, 0, budget = 200.0, budgetCurrency = Currency.USD),
                Category(2, "fuel", null, "⛽", 0, 1, budget = 5_000_000.0, budgetCurrency = Currency.LBP), // $50
                Category(3, "other", null, "📦", 0, 2),
            ),
            cycles = listOf(Cycle(1, today - 2, today + 20)),
            expenses = listOf(
                Expense(1, 50.0, Currency.USD, 1, day = today),
                Expense(2, 6_000_000.0, Currency.LBP, 2, day = today), // $60
                Expense(3, 10.0, Currency.USD, 3, day = today),
            ),
            incomes = emptyList(), bills = emptyList(), payments = emptyList(),
        )
        val b = snap.summary(snap.current!!, today).budgets
        assertEquals(listOf(2L, 1L), b.map { it.category.id })
        assertEquals(50.0, b[0].limit, 1e-9)
        assertEquals(-10.0, b[0].left, 1e-9)
        assertEquals(0.25, b[1].fraction, 1e-9)
    }

    @Test fun savings_reduceBalanceButNotSpending() {
        val today = CycleMath.today()
        val settings = AppSettings(onboarded = true, rate = 100_000.0, mainCurrency = Currency.USD)
        val goal = SavingsGoal(1, "Car", target = 1000.0, currency = Currency.USD, deadline = today + 300)
        val snap = Snapshot(
            settings = settings, categories = emptyList(), cycles = listOf(Cycle(9, today - 60, today - 31), Cycle(1, today - 3, today + 6)),
            expenses = listOf(Expense(1, 50.0, Currency.USD, 1, day = today)),
            incomes = listOf(Income(1, 1000.0, Currency.USD, IncomeType.SALARY, day = today - 3)),
            bills = emptyList(), payments = emptyList(), goals = listOf(goal),
            deposits = listOf(
                SavingsDeposit(1, 1, 200.0, Currency.USD, today - 1),
                SavingsDeposit(2, 1, 5_000_000.0, Currency.LBP, today), // $50
                SavingsDeposit(3, 1, -100.0, Currency.USD, today),      // withdrawal
                SavingsDeposit(4, 1, 400.0, Currency.USD, today - 40),  // an earlier cycle
            ),
        )
        val sum = snap.summary(snap.current!!)
        assertEquals(150.0, sum.saved, 0.001)
        assertEquals(1000.0 - 50 - 150, sum.remaining, 0.001)
        assertEquals(50.0, sum.spent, 0.001)
        assertEquals(0.05, sum.usedFraction, 0.0001)

        val g = snap.goalStatuses(today).single()
        assertEquals(550.0, g.saved, 0.001)
        assertEquals(450.0, g.left, 0.001)
        assertEquals(0.55, g.fraction, 0.0001)
        // 301 days ≈ 9.9 months -> 10 months -> $45 a month
        assertEquals(45.0, g.suggestedPerMonth!!, 0.001)
        assertFalse(g.reached)
        assertFalse(g.overdue)
        val done = snap.copy(goals = listOf(goal.copy(target = 500.0, deadline = today - 1))).goalStatuses(today).single()
        assertTrue(done.reached)
        assertFalse(done.overdue)
        assertEquals(null, done.suggestedPerMonth)
    }

    @Test fun recurringIncome_expectedUntilReceived() {
        val today = CycleMath.today()
        val settings = AppSettings(onboarded = true, rate = 100_000.0, mainCurrency = Currency.USD)
        val start = LocalDate.ofEpochDay(today).withDayOfMonth(1).toEpochDay()
        val rent = RecurringIncome(1, "Shop rent", 300.0, Currency.USD, dayOfMonth = 10)
        val tips = RecurringIncome(2, "Tutoring", 10_000_000.0, Currency.LBP, dayOfMonth = 20)
        val paused = RecurringIncome(3, "Old", 50.0, Currency.USD, dayOfMonth = 5, active = false)
        val base = Snapshot(
            settings = settings, categories = emptyList(), cycles = listOf(Cycle(1, start, start + 27)),
            expenses = emptyList(), incomes = emptyList(), bills = emptyList(), payments = emptyList(),
            recurringIncomes = listOf(rent, tips, paused),
        )
        assertEquals(listOf(rent, tips), base.pendingRecurring())
        assertEquals(400.0, base.summary(base.current!!, today).expectedIncome, 0.001)
        assertEquals(0.0, base.summary(base.current!!, today).income, 0.001)
        assertEquals(LocalDate.ofEpochDay(start).withDayOfMonth(10), base.expectedDate(rent, base.current!!))

        val got = base.copy(incomes = listOf(Income(9, 300.0, Currency.USD, IncomeType.EXTRA, "Shop rent", start + 9, recurringId = 1)))
        assertEquals(listOf(tips), got.pendingRecurring())
        assertEquals(100.0, got.summary(got.current!!, today).expectedIncome, 0.001)
        assertEquals(300.0, got.summary(got.current!!, today).income, 0.001)
    }

    @Test fun debts_installmentsReservedAndLinkedPayments() {
        val today = CycleMath.today()
        val settings = AppSettings(onboarded = true, rate = 100_000.0, mainCurrency = Currency.USD)
        val start = today - 10
        val cycle = Cycle(1, start, today + 19)
        val instDay = LocalDate.ofEpochDay(today + 5).dayOfMonth
        val loan = Debt(1, "Bank", DebtDirection.I_OWE, 1200.0, Currency.USD, startDay = start - 100, installment = 200.0, installmentDay = instDay)
        val friend = Debt(2, "Sami", DebtDirection.OWED_TO_ME, 10_000_000.0, Currency.LBP, startDay = start - 20, dueDate = today - 2)
        val oneOff = Debt(3, "Uncle", DebtDirection.I_OWE, 300.0, Currency.USD, startDay = start - 50, dueDate = today + 3)
        val later = Debt(4, "Shop", DebtDirection.I_OWE, 500.0, Currency.USD, startDay = start - 50, dueDate = today + 90)
        val base = Snapshot(
            settings = settings, categories = emptyList(), cycles = listOf(Cycle(9, start - 60, start - 1), cycle),
            expenses = listOf(Expense(50, 250.0, Currency.USD, 1, day = start - 30)), // older payment, edited to $250
            incomes = listOf(Income(1, 1000.0, Currency.USD, IncomeType.SALARY, day = start)),
            bills = emptyList(), payments = emptyList(), debts = listOf(loan, friend, oneOff, later),
            debtPayments = listOf(
                DebtPayment(1, 1, 200.0, Currency.USD, start - 30, expenseId = 50), // linked: the expense says 250
                DebtPayment(2, 2, 4_000_000.0, Currency.LBP, start - 5),           // not in balance
            ),
        )
        val st = base.debtStatuses(today).associateBy { it.debt.id }
        assertEquals(250.0, st[1]!!.paid, 0.001)
        assertEquals(950.0, st[1]!!.remaining, 0.001)
        assertEquals(today + 5, st[1]!!.nextDue)
        assertEquals(200.0, st[1]!!.dueThisCycle, 0.001)
        assertFalse(st[1]!!.overdue)
        // Owed to me: overdue, nothing reserved
        assertEquals(6_000_000.0, st[2]!!.remaining, 0.001)
        assertTrue(st[2]!!.overdue)
        assertEquals(300.0, st[3]!!.dueThisCycle, 0.001)
        assertEquals(0.0, st[4]!!.dueThisCycle, 0.001)

        // With a single (first) cycle that also covers older history, an old payment still isn't "this month's".
        val single = base.copy(cycles = listOf(cycle))
        assertEquals(200.0, single.debtStatus(loan, today).dueThisCycle, 0.001)

        val sum = base.summary(base.current!!, today)
        assertEquals(500.0, sum.debtDue, 0.001) // 200 installment + 300 one-off
        assertEquals(1000.0 - 500.0, sum.afterBills, 0.001)
        assertEquals(1000.0, sum.remaining, 0.001) // reserved, not spent

        // Paying $150 of this month's installment leaves $50 reserved; paying the rest moves to next month.
        val partial = base.copy(debtPayments = base.debtPayments + DebtPayment(3, 1, 150.0, Currency.USD, today))
        assertEquals(50.0, partial.debtStatus(loan, today).dueThisCycle, 0.001)
        val paid = base.copy(debtPayments = base.debtPayments + DebtPayment(3, 1, 200.0, Currency.USD, today))
        val ps = paid.debtStatus(loan, today)
        assertEquals(0.0, ps.dueThisCycle, 0.001)
        assertTrue(ps.nextDue!! > cycle.plannedEndDay)
        // Fully paid back
        val done = base.copy(debtPayments = base.debtPayments + DebtPayment(4, 2, 60.0, Currency.USD, today))
        assertTrue(done.debtStatus(friend, today).settled)
        assertFalse(done.debtStatus(friend, today).overdue)
    }
}
