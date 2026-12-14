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

    @Suppress("UNCHECKED_CAST")
    val snapshot: StateFlow<Snapshot?> = combine(tables, billTables, settings.state) { t, bp, s ->
        Snapshot(
            settings = s,
            categories = t[0] as List<Category>,
            cycles = t[1] as List<Cycle>,
            expenses = t[2] as List<Expense>,
            incomes = t[3] as List<Income>,
            bills = bp.first,
            payments = bp.second,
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
    }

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
    )

    suspend fun replaceAll(d: BackupData) {
        db.withTransaction {
            dao.clearPayments(); dao.clearExpenses(); dao.clearIncomes(); dao.clearBills(); dao.clearCycles(); dao.clearCategories()
            dao.insertCategories(d.categories)
            dao.insertCycles(d.cycles)
            dao.insertIncomes(d.incomes)
            dao.insertExpenses(d.expenses)
            dao.insertBills(d.bills)
            dao.insertPayments(d.payments)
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
)
