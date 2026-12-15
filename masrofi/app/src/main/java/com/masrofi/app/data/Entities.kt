package com.masrofi.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

object Currency {
    const val USD = "USD"
    const val LBP = "LBP"
    fun other(c: String) = if (c == USD) LBP else USD
}

object IncomeType {
    const val SALARY = "SALARY"
    const val CARRY = "CARRY"
    const val EXTRA = "EXTRA"
}

@Entity(tableName = "categories")
data class Category(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Built-in key (e.g. "rent") so default names follow the UI language; null for user-made. */
    val key: String? = null,
    /** Custom name; when null the localized default name for [key] is used. */
    val name: String? = null,
    val emoji: String,
    val color: Long,
    val sortOrder: Int = 0,
    /** Optional spending limit per salary cycle, in [budgetCurrency]. */
    @ColumnInfo(defaultValue = "NULL") val budget: Double? = null,
    @ColumnInfo(defaultValue = "NULL") val budgetCurrency: String? = null,
)

@Entity(tableName = "cycles")
data class Cycle(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Epoch day of the first day of the cycle. */
    val startDay: Long,
    /** Epoch day of the expected last day (day before next payday). */
    val plannedEndDay: Long,
)

@Entity(tableName = "incomes", indices = [Index("day")])
data class Income(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val amount: Double,
    val currency: String,
    val type: String,
    val note: String = "",
    val day: Long,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "expenses", indices = [Index("day"), Index("categoryId"), Index("billId")])
data class Expense(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val amount: Double,
    val currency: String,
    val categoryId: Long,
    val note: String = "",
    val day: Long,
    /** File name inside the app's private receipts folder. */
    val receiptPath: String? = null,
    val billId: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "bills")
data class Bill(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val amount: Double,
    val currency: String,
    val categoryId: Long,
    /** Day of month for monthly bills (also kept for one-time bills). */
    val dueDay: Int,
    val active: Boolean = true,
    /** null = repeats every month on [dueDay]; otherwise a one-time bill due on this epoch day. */
    @ColumnInfo(defaultValue = "NULL") val dueDate: Long? = null,
) {
    val isRecurring: Boolean get() = dueDate == null
}

@Entity(
    tableName = "bill_payments",
    indices = [Index(value = ["billId", "cycleId"], unique = true), Index("expenseId"), Index("cycleId")],
    foreignKeys = [
        ForeignKey(entity = Expense::class, parentColumns = ["id"], childColumns = ["expenseId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Bill::class, parentColumns = ["id"], childColumns = ["billId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Cycle::class, parentColumns = ["id"], childColumns = ["cycleId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class BillPayment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val billId: Long,
    val cycleId: Long,
    val expenseId: Long,
)
