package com.masrofi.app.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface MasrofiDao {
    // Categories
    @Query("SELECT * FROM categories ORDER BY sortOrder, id")
    fun categories(): Flow<List<Category>>

    @Query("SELECT * FROM categories ORDER BY sortOrder, id")
    suspend fun categoriesNow(): List<Category>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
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

    // Wipe (restore)
    @Query("DELETE FROM bill_payments") suspend fun clearPayments()
    @Query("DELETE FROM expenses") suspend fun clearExpenses()
    @Query("DELETE FROM incomes") suspend fun clearIncomes()
    @Query("DELETE FROM bills") suspend fun clearBills()
    @Query("DELETE FROM cycles") suspend fun clearCycles()
    @Query("DELETE FROM categories") suspend fun clearCategories()
}
