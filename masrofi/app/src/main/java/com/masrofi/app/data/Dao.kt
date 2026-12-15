package com.masrofi.app.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface MasrofiDao {
    // Categories
    @Query("SELECT * FROM categories ORDER BY sortOrder, id")
    fun categories(): Flow<List<Category>>

    @Query("SELECT * FROM categories ORDER BY sortOrder, id")
    suspend fun categoriesNow(): List<Category>

    @Upsert
    suspend fun upsertCategory(c: Category): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategories(c: List<Category>)

    @Delete
    suspend fun deleteCategory(c: Category)

    @Query("UPDATE expenses SET categoryId = :to WHERE categoryId = :from")
    suspend fun moveExpensesCategory(from: Long, to: Long)

    @Query("UPDATE bills SET categoryId = :to WHERE categoryId = :from")
    suspend fun moveBillsCategory(from: Long, to: Long)

    // Cycles
    @Query("SELECT * FROM cycles ORDER BY startDay")
    fun cycles(): Flow<List<Cycle>>

    @Query("SELECT * FROM cycles ORDER BY startDay")
    suspend fun cyclesNow(): List<Cycle>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCycle(c: Cycle): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCycles(c: List<Cycle>)

    @Update
    suspend fun updateCycle(c: Cycle)

    // Expenses
    @Query("SELECT * FROM expenses ORDER BY day DESC, createdAt DESC")
    fun expenses(): Flow<List<Expense>>

    @Query("SELECT * FROM expenses ORDER BY day DESC, createdAt DESC")
    suspend fun expensesNow(): List<Expense>

    @Query("SELECT * FROM expenses WHERE id = :id")
    suspend fun expense(id: Long): Expense?

    @Upsert // a real UPDATE: REPLACE would delete the row and cascade to its children
    suspend fun upsertExpense(e: Expense): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExpenses(e: List<Expense>)

    @Delete
    suspend fun deleteExpense(e: Expense)

    // Incomes
    @Query("SELECT * FROM incomes ORDER BY day DESC, createdAt DESC")
    fun incomes(): Flow<List<Income>>

    @Query("SELECT * FROM incomes ORDER BY day DESC, createdAt DESC")
    suspend fun incomesNow(): List<Income>

    @Upsert // a real UPDATE: REPLACE would delete the row and cascade to its children
    suspend fun upsertIncome(i: Income): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertIncomes(i: List<Income>)

    @Delete
    suspend fun deleteIncome(i: Income)

    // Bills
    @Query("SELECT * FROM bills ORDER BY dueDay, id")
    fun bills(): Flow<List<Bill>>

    @Query("SELECT * FROM bills ORDER BY dueDay, id")
    suspend fun billsNow(): List<Bill>

    @Upsert // a real UPDATE: REPLACE would delete the row and cascade to its children
    suspend fun upsertBill(b: Bill): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBills(b: List<Bill>)

    @Delete
    suspend fun deleteBill(b: Bill)

    // Bill payments
    @Query("SELECT * FROM bill_payments")
    fun payments(): Flow<List<BillPayment>>

    @Query("SELECT * FROM bill_payments")
    suspend fun paymentsNow(): List<BillPayment>

    @Query("SELECT * FROM bill_payments WHERE expenseId = :expenseId")
    suspend fun paymentForExpense(expenseId: Long): BillPayment?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPayment(p: BillPayment): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPayments(p: List<BillPayment>)

    // Recurring income
    @Query("SELECT * FROM recurring_incomes ORDER BY dayOfMonth, id")
    fun recurringIncomes(): Flow<List<RecurringIncome>>

    @Query("SELECT * FROM recurring_incomes ORDER BY dayOfMonth, id")
    suspend fun recurringIncomesNow(): List<RecurringIncome>

    @Upsert
    suspend fun upsertRecurringIncome(r: RecurringIncome): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRecurringIncomes(r: List<RecurringIncome>)

    @Delete
    suspend fun deleteRecurringIncome(r: RecurringIncome)

    @Query("UPDATE incomes SET recurringId = NULL WHERE recurringId = :id")
    suspend fun detachRecurringIncome(id: Long)

    // Savings
    @Query("SELECT * FROM savings_goals ORDER BY createdAt, id")
    fun goals(): Flow<List<SavingsGoal>>

    @Query("SELECT * FROM savings_goals ORDER BY createdAt, id")
    suspend fun goalsNow(): List<SavingsGoal>

    @Upsert // a real UPDATE: REPLACE would delete the row and cascade to its children
    suspend fun upsertGoal(g: SavingsGoal): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertGoals(g: List<SavingsGoal>)

    @Delete
    suspend fun deleteGoal(g: SavingsGoal)

    @Query("SELECT * FROM savings_deposits ORDER BY day DESC, createdAt DESC")
    fun deposits(): Flow<List<SavingsDeposit>>

    @Query("SELECT * FROM savings_deposits ORDER BY day DESC, createdAt DESC")
    suspend fun depositsNow(): List<SavingsDeposit>

    @Query("SELECT * FROM savings_deposits WHERE goalId = :goalId")
    suspend fun depositsOf(goalId: Long): List<SavingsDeposit>

    @Upsert
    suspend fun upsertDeposit(d: SavingsDeposit): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDeposits(d: List<SavingsDeposit>)

    @Delete
    suspend fun deleteDeposit(d: SavingsDeposit)

    // Debts
    @Query("SELECT * FROM debts ORDER BY createdAt, id")
    fun debts(): Flow<List<Debt>>

    @Query("SELECT * FROM debts ORDER BY createdAt, id")
    suspend fun debtsNow(): List<Debt>

    @Upsert // a real UPDATE: REPLACE would delete the row and cascade to its children
    suspend fun upsertDebt(d: Debt): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDebts(d: List<Debt>)

    @Delete
    suspend fun deleteDebt(d: Debt)

    @Query("SELECT * FROM debt_payments ORDER BY day DESC, createdAt DESC")
    fun debtPayments(): Flow<List<DebtPayment>>

    @Query("SELECT * FROM debt_payments ORDER BY day DESC, createdAt DESC")
    suspend fun debtPaymentsNow(): List<DebtPayment>

    @Query("SELECT * FROM debt_payments WHERE debtId = :debtId")
    suspend fun debtPaymentsOf(debtId: Long): List<DebtPayment>

    @Upsert
    suspend fun upsertDebtPayment(p: DebtPayment): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDebtPayments(p: List<DebtPayment>)

    @Delete
    suspend fun deleteDebtPayment(p: DebtPayment)

    @Query("DELETE FROM incomes WHERE id = :id")
    suspend fun deleteIncomeById(id: Long)

    @Query("DELETE FROM expenses WHERE id = :id")
    suspend fun deleteExpenseById(id: Long)

    // Wipe (restore)
    @Query("DELETE FROM debt_payments") suspend fun clearDebtPayments()
    @Query("DELETE FROM debts") suspend fun clearDebts()
    @Query("DELETE FROM savings_deposits") suspend fun clearDeposits()
    @Query("DELETE FROM savings_goals") suspend fun clearGoals()
    @Query("DELETE FROM recurring_incomes") suspend fun clearRecurringIncomes()
    @Query("DELETE FROM bill_payments") suspend fun clearPayments()
    @Query("DELETE FROM expenses") suspend fun clearExpenses()
    @Query("DELETE FROM incomes") suspend fun clearIncomes()
    @Query("DELETE FROM bills") suspend fun clearBills()
    @Query("DELETE FROM cycles") suspend fun clearCycles()
    @Query("DELETE FROM categories") suspend fun clearCategories()
}
