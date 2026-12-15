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
    /** Set when this entry was received from a [RecurringIncome]. */
    @ColumnInfo(defaultValue = "NULL") val recurringId: Long? = null,
)

/** Income that comes every month on [dayOfMonth] (rent received, side job, allowance...). */
@Entity(tableName = "recurring_incomes")
data class RecurringIncome(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val amount: Double,
    val currency: String,
    val dayOfMonth: Int,
    /** Add it to the balance automatically on its day; otherwise wait for "received". */
    val autoAdd: Boolean = true,
    val active: Boolean = true,
    /** Last cycle it was auto-added to, so deleting that entry doesn't make it come back. */
    val lastCycleId: Long? = null,
)

@Entity(tableName = "savings_goals")
data class SavingsGoal(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val emoji: String = "🎯",
    val target: Double,
    val currency: String,
    /** Optional epoch day to reach the target by. */
    val deadline: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

/** Money moved into (positive) or out of (negative) a goal. Deposits are set aside from the cycle's balance. */
@Entity(
    tableName = "savings_deposits",
    indices = [Index("goalId"), Index("day")],
    foreignKeys = [ForeignKey(entity = SavingsGoal::class, parentColumns = ["id"], childColumns = ["goalId"], onDelete = ForeignKey.CASCADE)],
)
data class SavingsDeposit(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val goalId: Long,
    val amount: Double,
    val currency: String,
    val day: Long,
    val createdAt: Long = System.currentTimeMillis(),
)

object DebtDirection {
    /** Money I borrowed and have to pay back. */
    const val I_OWE = "I_OWE"
    /** Money I lent; someone has to pay me back. */
    const val OWED_TO_ME = "OWED_TO_ME"
}

@Entity(tableName = "debts")
data class Debt(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val person: String,
    val direction: String,
    /** Original amount, in [currency]. */
    val amount: Double,
    val currency: String,
    val startDay: Long,
    /** Final due date (epoch day), optional. */
    val dueDate: Long? = null,
    /** Optional monthly installment (in [currency]) due on [installmentDay]. */
    val installment: Double? = null,
    val installmentDay: Int? = null,
    val reminders: Boolean = true,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis(),
) {
    val iOwe: Boolean get() = direction == DebtDirection.I_OWE
    val hasInstallments: Boolean get() = (installment ?: 0.0) > 0 && installmentDay != null
}

/**
 * A repayment. When it was recorded in the balance it links to the expense (I paid) or the income
 * (I got paid back); that entry then holds the real amount and deleting it removes the payment.
 */
@Entity(
    tableName = "debt_payments",
    indices = [Index("debtId"), Index("expenseId"), Index("incomeId")],
    foreignKeys = [
        ForeignKey(entity = Debt::class, parentColumns = ["id"], childColumns = ["debtId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Expense::class, parentColumns = ["id"], childColumns = ["expenseId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Income::class, parentColumns = ["id"], childColumns = ["incomeId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class DebtPayment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val debtId: Long,
    val amount: Double,
    val currency: String,
    val day: Long,
    val expenseId: Long? = null,
    val incomeId: Long? = null,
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
