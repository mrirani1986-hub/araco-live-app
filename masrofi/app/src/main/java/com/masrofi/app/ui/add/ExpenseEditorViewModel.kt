package com.masrofi.app.ui.add

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.masrofi.app.MasrofiApp
import com.masrofi.app.data.Currency
import com.masrofi.app.data.Expense
import com.masrofi.app.domain.CycleMath
import com.masrofi.app.util.Files
import com.masrofi.app.util.Fmt
import kotlinx.coroutines.launch

class ExpenseEditorViewModel(app: Application, handle: SavedStateHandle) : AndroidViewModel(app) {
    private val repo = (app as MasrofiApp).repo
    val id: Long = handle.get<Long>("id") ?: 0L
    val isEdit get() = id != 0L

    var raw by mutableStateOf("")
        private set
    var currency by mutableStateOf(repo.settings.current.lastCurrency)
        private set
    var categoryId by mutableLongStateOf(repo.settings.current.lastCategoryId)
    var note by mutableStateOf("")
    var day by mutableLongStateOf(CycleMath.today())
    var receipt by mutableStateOf<String?>(null)
    var loaded by mutableStateOf(!isEdit)
        private set

    var original: Expense? = null
        private set

    init {
        if (isEdit) viewModelScope.launch {
            repo.expense(id)?.let { e ->
                original = e
                currency = e.currency
                raw = Fmt.number(e.amount, e.currency).replace(",", "").removeSuffix(".00")
                categoryId = e.categoryId
                note = e.note
                day = e.day
                receipt = e.receiptPath
            }
            loaded = true
        }
    }

    val amount: Double get() = raw.toDoubleOrNull() ?: 0.0
    val canSave: Boolean get() = amount > 0 && loaded

    fun setCurrencyTo(c: String) {
        currency = c
        if (c == Currency.LBP) raw = raw.substringBefore('.')
    }

    fun key(k: String) {
        val intPart = raw.substringBefore('.')
        val hasDot = raw.contains('.')
        raw = when (k) {
            "⌫" -> raw.dropLast(1)
            "." -> if (currency == Currency.USD && !hasDot) (raw.ifEmpty { "0" }) + "." else raw
            "000" -> if (raw.isNotEmpty() && raw != "0" && !hasDot && intPart.length <= 9) raw + "000" else raw
            else -> when {
                hasDot && raw.substringAfter('.').length >= 2 -> raw
                !hasDot && intPart.length >= 12 -> raw
                raw == "0" -> k
                else -> raw + k
            }
        }
    }

    fun save(onDone: () -> Unit) {
        if (!canSave) return
        viewModelScope.launch {
            val base = original ?: Expense(amount = 0.0, currency = currency, categoryId = categoryId, day = day)
            repo.saveExpense(
                base.copy(amount = amount, currency = currency, categoryId = categoryId, note = note.trim(), day = day, receiptPath = receipt)
            )
            original?.receiptPath?.let { old -> if (old != receipt) Files.receipt(getApplication(), old).delete() }
            onDone()
        }
    }

    /** Called when leaving without saving: drop a photo that was attached in this session only. */
    fun discard() {
        val r = receipt
        if (r != null && r != original?.receiptPath) Files.receipt(getApplication(), r).delete()
    }

    fun replaceReceipt(newName: String?) {
        val r = receipt
        if (r != null && r != original?.receiptPath && r != newName) Files.receipt(getApplication(), r).delete()
        receipt = newName
    }
}
