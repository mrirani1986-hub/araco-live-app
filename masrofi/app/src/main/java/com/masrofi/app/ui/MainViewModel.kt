package com.masrofi.app.ui

import android.app.Application
import android.net.Uri
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.masrofi.app.MasrofiApp
import com.masrofi.app.data.AppSettings
import com.masrofi.app.data.BackupManager
import com.masrofi.app.data.Bill
import com.masrofi.app.data.Category
import com.masrofi.app.data.Cycle
import com.masrofi.app.data.CsvExporter
import com.masrofi.app.data.Expense
import com.masrofi.app.data.Income
import com.masrofi.app.data.Debt
import com.masrofi.app.data.DebtPayment
import com.masrofi.app.data.RecurringIncome
import com.masrofi.app.data.SavingsDeposit
import com.masrofi.app.data.SavingsGoal
import com.masrofi.app.domain.CycleRange
import com.masrofi.app.notify.BillReminderWorker
import com.masrofi.app.util.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx get() = getApplication<MasrofiApp>()
    val repo = (app as MasrofiApp).repo
    val snapshot = repo.snapshot
    val snackbar = SnackbarHostState()

    fun updateSettings(block: (AppSettings) -> AppSettings) {
        repo.settings.update(block)
        BillReminderWorker.schedule(ctx, repo.settings.current)
    }

    fun completeSetup(s: AppSettings) = viewModelScope.launch {
        repo.completeSetup(s)
        BillReminderWorker.schedule(ctx, repo.settings.current)
    }

    fun startNewCycle(start: LocalDate, salary: Double, currency: String, carry: Double?) = viewModelScope.launch {
        repo.startNewCycle(start, salary, currency, carry)
    }

    fun updateCycle(c: Cycle) = viewModelScope.launch { repo.updateCycle(c) }

    fun deleteExpense(e: Expense, msg: String, undo: String) = viewModelScope.launch {
        val payment = repo.deleteExpense(e)
        val r = snackbar.showSnackbar(msg, undo, withDismissAction = false, duration = SnackbarDuration.Long)
        if (r == SnackbarResult.ActionPerformed) repo.restoreExpense(e, payment)
        else e.receiptPath?.let { withContext(Dispatchers.IO) { Files.receipt(ctx, it).delete() } }
    }

    fun notify(msg: String) = viewModelScope.launch { snackbar.showSnackbar(msg, withDismissAction = true, duration = SnackbarDuration.Long) }

    fun saveIncome(i: Income) = viewModelScope.launch { repo.saveIncome(i) }

    fun deleteIncome(i: Income, msg: String, undo: String) = viewModelScope.launch {
        val removed = repo.deleteIncome(i)
        val r = snackbar.showSnackbar(msg, undo, duration = SnackbarDuration.Long)
        if (r == SnackbarResult.ActionPerformed) repo.restoreIncome(i, removed)
    }

    // Debts
    fun saveDebt(d: Debt, openingNote: String?) = viewModelScope.launch { repo.saveDebt(d, openingNote) }

    fun deleteDebt(d: Debt, msg: String, undo: String) = viewModelScope.launch {
        val pays = repo.deleteDebt(d)
        val r = snackbar.showSnackbar(msg, undo, duration = SnackbarDuration.Long)
        if (r == SnackbarResult.ActionPerformed) repo.restoreDebt(d, pays)
    }

    fun addDebtPayment(d: Debt, amount: Double, currency: String, day: Long, record: Boolean, note: String, msg: String) = viewModelScope.launch {
        repo.addDebtPayment(d, amount, currency, day, record, note)
        snackbar.showSnackbar(msg, duration = SnackbarDuration.Short)
    }

    fun deleteDebtPayment(p: DebtPayment) = viewModelScope.launch { repo.deleteDebtPayment(p) }

    fun saveBill(b: Bill) = viewModelScope.launch { repo.saveBill(b) }

    fun deleteBill(b: Bill, msg: String, undo: String) = viewModelScope.launch {
        repo.deleteBill(b)
        val r = snackbar.showSnackbar(msg, undo, duration = SnackbarDuration.Long)
        if (r == SnackbarResult.ActionPerformed) repo.saveBill(b)
    }

    fun payBill(b: Bill, cycleId: Long) = viewModelScope.launch { repo.payBill(b, cycleId) }

    /** Undo a bill payment: removes the generated expense (and with it the paid mark). */
    fun unpayBill(expenseId: Long) = viewModelScope.launch {
        repo.expense(expenseId)?.let { repo.deleteExpense(it) }
    }

    // Recurring income
    fun saveRecurring(ri: RecurringIncome) = viewModelScope.launch { repo.saveRecurringIncome(ri) }
    fun deleteRecurring(ri: RecurringIncome) = viewModelScope.launch { repo.deleteRecurringIncome(ri) }
    fun receiveRecurring(ri: RecurringIncome, msg: String) = viewModelScope.launch {
        repo.receiveRecurring(ri)
        snackbar.showSnackbar(msg, duration = SnackbarDuration.Short)
    }

    // Savings goals
    fun saveGoal(g: SavingsGoal) = viewModelScope.launch { repo.saveGoal(g) }

    fun deleteGoal(g: SavingsGoal, msg: String, undo: String) = viewModelScope.launch {
        val deps = repo.deleteGoal(g)
        val r = snackbar.showSnackbar(msg, undo, duration = SnackbarDuration.Long)
        if (r == SnackbarResult.ActionPerformed) repo.restoreGoal(g, deps)
    }

    /** [amount] > 0 deposits into the goal, < 0 withdraws back to the balance. */
    fun moveToGoal(g: SavingsGoal, amount: Double, currency: String, msg: String, undo: String) = viewModelScope.launch {
        val d = SavingsDeposit(goalId = g.id, amount = amount, currency = currency, day = com.masrofi.app.domain.CycleMath.today())
        val id = repo.saveDeposit(d)
        val r = snackbar.showSnackbar(msg, undo, duration = SnackbarDuration.Long)
        if (r == SnackbarResult.ActionPerformed) repo.deleteDeposit(d.copy(id = id))
    }

    fun saveCategory(c: Category) = viewModelScope.launch { repo.saveCategory(c) }
    fun deleteCategory(c: Category) = viewModelScope.launch { repo.deleteCategory(c) }

    fun exportCsv(range: CycleRange?, shareTitle: String) = viewModelScope.launch {
        val snap = snapshot.value ?: return@launch
        val f = withContext(Dispatchers.IO) { CsvExporter.export(ctx, snap, range) }
        Files.share(ctx, f, "text/csv", shareTitle)
    }

    fun backup(uri: Uri, ok: String, fail: String) = viewModelScope.launch {
        val res = runCatching { withContext(Dispatchers.IO) { BackupManager.backup(ctx, repo, uri) } }
        snackbar.showSnackbar(if (res.isSuccess) ok else fail)
    }

    fun restore(uri: Uri, ok: String, fail: String, onDone: () -> Unit) = viewModelScope.launch {
        val res = runCatching { withContext(Dispatchers.IO) { BackupManager.restore(ctx, repo, uri) } }
        BillReminderWorker.schedule(ctx, repo.settings.current)
        if (res.isSuccess) onDone()
        snackbar.showSnackbar(if (res.isSuccess) ok else fail + (res.exceptionOrNull()?.message?.let { "\n$it" } ?: ""))
    }
}
