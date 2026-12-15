package com.masrofi.app.data

import com.masrofi.app.domain.CycleMath
import com.masrofi.app.domain.Snapshot
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate

class Repository(
    private val db: AppDatabase,
    val settings: SettingsStore,
    scope: CoroutineScope,
) {
    private val dao = db.dao()

    private val tables = combine(dao.categories(), dao.cycles(), dao.expenses(), dao.incomes()) { c, cy, e, i ->
        arrayOf<Any>(c, cy, e, i)
    }
    private val billTables = combine(dao.bills(), dao.payments()) { b, p -> b to p }
    private val planTables = combine(dao.recurringIncomes(), dao.goals(), dao.deposits()) { r, g, d -> Triple(r, g, d) }
    private val allTables = combine(tables, billTables, planTables) { t, bp, pl -> Triple(t, bp, pl) }

    @Suppress("UNCHECKED_CAST")
    val snapshot: StateFlow<Snapshot?> = combine(allTables, settings.state) { (t, bp, pl), s ->
        Snapshot(
            settings = s,
            categories = t[0] as List<Category>,
            cycles = t[1] as List<Cycle>,
            expenses = t[2] as List<Expense>,
            incomes = t[3] as List<Income>,
            bills = bp.first,
            payments = bp.second,
            recurringIncomes = pl.first,
            goals = pl.second,
            deposits = pl.third,
        )
    }.stateIn(scope, SharingStarted.Eagerly, null)

    /** First-run setup: create categories and the first cycle. */
    suspend fun completeSetup(s: AppSettings) {
        db.withTransaction {
            if (dao.categoriesNow().isEmpty()) dao.insertCategories(DefaultCategories.build())
            if (dao.cyclesNow().isEmpty()) {
                val start = CycleMath.lastPaydayOnOrBefore(LocalDate.now(), s.payday)
                val end = CycleMath.nextPaydayAfter(start, s.payday).minusDays(1)
                dao.insertCycle(Cycle(startDay = start.toEpochDay(), plannedEndDay = end.toEpochDay()))
                if (s.salaryAmount > 0) {
                    dao.upsertIncome(Income(amount = s.salaryAmount, currency = s.salaryCurrency, type = IncomeType.SALARY, day = start.toEpochDay()))
                }
            }
        }
        val other = dao.categoriesNow().firstOrNull { it.key == "groceries" }?.id ?: 0
        settings.update { s.copy(onboarded = true, lastCategoryId = other) }
    }

    /** "I got paid": start a new cycle on [start], optionally carrying [carryOver] (main currency). */
    suspend fun startNewCycle(start: LocalDate, salary: Double, salaryCurrency: String, carryOver: Double?) {
        val s = settings.current
        db.withTransaction {
            val end = CycleMath.plannedEnd(start, s.payday)
            val day = start.toEpochDay()
            dao.insertCycle(Cycle(startDay = day, plannedEndDay = end.toEpochDay()))
            if (carryOver != null && carryOver != 0.0) {
                dao.upsertIncome(Income(amount = carryOver, currency = s.mainCurrency, type = IncomeType.CARRY, day = day))
            }
            if (salary > 0) {
                dao.upsertIncome(Income(amount = salary, currency = salaryCurrency, type = IncomeType.SALARY, day = day))
            }
        }
        applyRecurringIncomes()
    }

    private suspend fun currentRange() = CycleMath.ranges(dao.cyclesNow()).lastOrNull()

    /**
     * Adds every auto-add recurring income whose day has come in the current cycle.
     * Each one is added at most once per cycle (tracked by lastCycleId), so deleting the entry sticks.
     */
    suspend fun applyRecurringIncomes(today: Long = CycleMath.today()): Int {
        var added = 0
        db.withTransaction {
            val r = currentRange() ?: return@withTransaction
            val incomes = dao.incomesNow()
            for (ri in dao.recurringIncomesNow()) {
                if (!ri.active || !ri.autoAdd || ri.lastCycleId == r.cycle.id) continue
                val day = CycleMath.dayInCycle(ri.dayOfMonth, r.cycle.startDay).toEpochDay()
                if (day > today || day > r.cycle.plannedEndDay) continue
                if (incomes.none { it.recurringId == ri.id && r.contains(it.day) }) {
                    dao.upsertIncome(Income(amount = ri.amount, currency = ri.currency, type = IncomeType.EXTRA, note = ri.name, day = day, recurringId = ri.id))
                    added++
                }
                dao.upsertRecurringIncome(ri.copy(lastCycleId = r.cycle.id))
            }
        }
        return added
    }

    /** Manual "received" for this cycle. */
    suspend fun receiveRecurring(ri: RecurringIncome, day: Long = CycleMath.today()) {
        db.withTransaction {
            val r = currentRange()
            dao.upsertIncome(Income(amount = ri.amount, currency = ri.currency, type = IncomeType.EXTRA, note = ri.name, day = day, recurringId = ri.id))
            if (r != null) dao.upsertRecurringIncome(ri.copy(lastCycleId = r.cycle.id))
        }
    }

    /**
     * Saves a recurring income. A new one whose day has already passed this cycle isn't back-filled
     * (you may have logged it by hand already); use "received" for that.
     */
    suspend fun saveRecurringIncome(ri: RecurringIncome) {
        val r = currentRange()
        val fresh = ri.id == 0L && r != null &&
            CycleMath.dayInCycle(ri.dayOfMonth, r.cycle.startDay).toEpochDay() < CycleMath.today()
        dao.upsertRecurringIncome(if (fresh) ri.copy(lastCycleId = r.cycle.id) else ri)
        applyRecurringIncomes()
    }

    /** Deletes the template; past entries stay as ordinary extra income. */
    suspend fun deleteRecurringIncome(ri: RecurringIncome) {
        db.withTransaction {
            dao.detachRecurringIncome(ri.id)
            dao.deleteRecurringIncome(ri)
        }
    }

    suspend fun saveGoal(g: SavingsGoal) = dao.upsertGoal(g)

    /** Deletes a goal and its deposits (their money returns to the balance); returns the deposits for undo. */
    suspend fun deleteGoal(g: SavingsGoal): List<SavingsDeposit> {
        val deps = dao.depositsOf(g.id)
        dao.deleteGoal(g)
        return deps
    }

    suspend fun restoreGoal(g: SavingsGoal, deps: List<SavingsDeposit>) {
        db.withTransaction {
            dao.upsertGoal(g)
            dao.insertDeposits(deps)
        }
    }

    suspend fun saveDeposit(d: SavingsDeposit) = dao.upsertDeposit(d)
    suspend fun deleteDeposit(d: SavingsDeposit) = dao.deleteDeposit(d)

    suspend fun updateCycle(c: Cycle) = dao.updateCycle(c)

    suspend fun saveExpense(e: Expense): Long {
        settings.update { it.copy(lastCategoryId = e.categoryId, lastCurrency = e.currency) }
        return dao.upsertExpense(e)
    }

    suspend fun expense(id: Long) = dao.expense(id)

    /** Deletes the expense and returns what's needed to undo. */
    suspend fun deleteExpense(e: Expense): BillPayment? {
        val p = dao.paymentForExpense(e.id)
        dao.deleteExpense(e)
        return p
    }

    suspend fun restoreExpense(e: Expense, payment: BillPayment?) {
        db.withTransaction {
            dao.upsertExpense(e)
            if (payment != null) dao.insertPayment(payment)
        }
    }

    suspend fun saveIncome(i: Income) = dao.upsertIncome(i)
    suspend fun deleteIncome(i: Income) = dao.deleteIncome(i)

    suspend fun saveBill(b: Bill) = dao.upsertBill(b)
    suspend fun deleteBill(b: Bill) = dao.deleteBill(b)

    /** One tap "paid": creates the expense and links it to the bill for this cycle. */
    suspend fun payBill(bill: Bill, cycleId: Long, day: Long = CycleMath.today()) {
        db.withTransaction {
            val id = dao.upsertExpense(
                Expense(amount = bill.amount, currency = bill.currency, categoryId = bill.categoryId, note = bill.name, day = day, billId = bill.id)
            )
            dao.insertPayment(BillPayment(billId = bill.id, cycleId = cycleId, expenseId = id))
        }
    }

    suspend fun saveCategory(c: Category) = dao.upsertCategory(c)

    suspend fun deleteCategory(c: Category) {
        db.withTransaction {
            val other = dao.categoriesNow().firstOrNull { it.key == "other" && it.id != c.id }
                ?: dao.categoriesNow().firstOrNull { it.id != c.id } ?: return@withTransaction
            dao.moveExpensesCategory(c.id, other.id)
            dao.moveBillsCategory(c.id, other.id)
            dao.deleteCategory(c)
        }
    }

    // ---- Backup / restore helpers ----
    suspend fun dump() = BackupData(
        dao.categoriesNow(), dao.cyclesNow(), dao.incomesNow(), dao.expensesNow(), dao.billsNow(), dao.paymentsNow(),
        dao.recurringIncomesNow(), dao.goalsNow(), dao.depositsNow(),
    )

    suspend fun replaceAll(d: BackupData) {
        db.withTransaction {
            dao.clearDeposits(); dao.clearGoals(); dao.clearRecurringIncomes()
            dao.clearPayments(); dao.clearExpenses(); dao.clearIncomes(); dao.clearBills(); dao.clearCycles(); dao.clearCategories()
            dao.insertCategories(d.categories)
            dao.insertCycles(d.cycles)
            dao.insertIncomes(d.incomes)
            dao.insertExpenses(d.expenses)
            dao.insertBills(d.bills)
            dao.insertPayments(d.payments)
            dao.insertRecurringIncomes(d.recurringIncomes)
            dao.insertGoals(d.goals)
            dao.insertDeposits(d.deposits)
        }
    }
}

data class BackupData(
    val categories: List<Category>,
    val cycles: List<Cycle>,
    val incomes: List<Income>,
    val expenses: List<Expense>,
    val bills: List<Bill>,
    val payments: List<BillPayment>,
    val recurringIncomes: List<RecurringIncome> = emptyList(),
    val goals: List<SavingsGoal> = emptyList(),
    val deposits: List<SavingsDeposit> = emptyList(),
)
