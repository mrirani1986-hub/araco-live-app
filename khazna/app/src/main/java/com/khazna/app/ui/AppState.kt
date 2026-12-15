package com.khazna.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.khazna.app.KhaznaApp
import com.khazna.app.data.AppSettings
import com.khazna.app.data.BoxEntity
import com.khazna.app.data.BoxKind
import com.khazna.app.data.CashMovementEntity
import com.khazna.app.data.CategoryEntity
import com.khazna.app.data.CustomerEntity
import com.khazna.app.data.EmployeeEntity
import com.khazna.app.data.ExpenseLineEntity
import com.khazna.app.data.FloatEntity
import com.khazna.app.data.FloatStatus
import com.khazna.app.data.PartyEntryEntity
import com.khazna.app.data.PartyType
import com.khazna.app.data.SessionEntity
import com.khazna.app.data.SessionStatus
import com.khazna.app.data.Settings
import com.khazna.app.data.VoucherEntity
import com.khazna.app.domain.Book
import com.khazna.app.domain.CashService
import com.khazna.app.domain.Currency
import com.khazna.app.domain.KhaznaException
import com.khazna.app.domain.Ledger
import com.khazna.app.domain.Pair2
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Everything the screens show, recomputed whenever any table changes. */
data class Snapshot(
    val boxes: List<BoxEntity>,
    val sessions: List<SessionEntity>,
    val vouchers: List<VoucherEntity>,
    val movements: List<CashMovementEntity>,
    val parties: List<PartyEntryEntity>,
    val expenses: List<ExpenseLineEntity>,
    val floats: List<FloatEntity>,
    val customers: List<CustomerEntity>,
    val employees: List<EmployeeEntity>,
    val categories: List<CategoryEntity>,
    val settings: AppSettings,
) {
    val book by lazy { Book(vouchers, movements, parties, expenses) }
    val balances: Map<Long, Pair2> by lazy { Ledger.boxBalances(movements) }
    fun balance(boxId: Long) = balances[boxId] ?: Pair2.ZERO
    val activeBoxes by lazy { boxes.filter { it.active } }
    val openSessions: Map<Long, SessionEntity> by lazy { sessions.filter { it.status == SessionStatus.OPEN }.associateBy { it.boxId } }
    fun isOpen(boxId: Long) = openSessions.containsKey(boxId)
    val openBoxes by lazy { activeBoxes.filter { isOpen(it.id) } }
    val mainBox by lazy { activeBoxes.firstOrNull { it.kind == BoxKind.MAIN } ?: activeBoxes.firstOrNull() }
    val pettyBoxes by lazy { activeBoxes.filter { it.kind == BoxKind.PETTY } }

    private fun sums(type: PartyType, key: (PartyEntryEntity) -> Long?): Map<Long, Pair2> =
        parties.filter { it.partyType == type && key(it) != null }.groupBy { key(it)!! }.mapValues { (_, l) ->
            Pair2(l.filter { it.currency == Currency.USD }.sumOf { it.amount }, l.filter { it.currency == Currency.LBP }.sumOf { it.amount })
        }

    val customerBal: Map<Long, Pair2> by lazy { sums(PartyType.CUSTOMER) { it.customerId } }
    val advanceBal: Map<Long, Pair2> by lazy { sums(PartyType.ADVANCE) { it.employeeId } }
    val floatBalByEmployee: Map<Long, Pair2> by lazy { sums(PartyType.FLOAT) { it.employeeId } }
    val floatBal: Map<Long, Long> by lazy {
        parties.filter { it.partyType == PartyType.FLOAT && it.floatId != null }.groupBy { it.floatId!! }.mapValues { (_, l) -> l.sumOf { it.amount } }
    }
    val openFloats by lazy { floats.filter { it.status == FloatStatus.OPEN } }

    /** Net cash effect of each voucher, per currency, over all boxes. */
    val voucherNet: Map<Long, Pair2> by lazy {
        movements.groupBy { it.voucherId }.mapValues { (_, l) ->
            Pair2(l.filter { it.currency == Currency.USD }.sumOf { it.amount }, l.filter { it.currency == Currency.LBP }.sumOf { it.amount })
        }
    }
    val movementsByVoucher by lazy { movements.groupBy { it.voucherId } }

    fun box(id: Long?) = boxes.firstOrNull { it.id == id }
    fun customer(id: Long?) = customers.firstOrNull { it.id == id }
    fun employee(id: Long?) = employees.firstOrNull { it.id == id }
    fun category(id: Long?) = categories.firstOrNull { it.id == id }
    fun voucher(id: Long?) = book.byId[id]
    val salaryCategoryId by lazy { categories.firstOrNull { it.name == Settings.SALARY_CATEGORY }?.id }

    /** Customers ordered by most recent activity first, then by name. */
    val recentCustomers by lazy {
        val last = vouchers.filter { it.customerId != null }.groupBy { it.customerId!! }.mapValues { (_, l) -> l.maxOf { it.createdAt } }
        customers.filter { it.active }.sortedWith(compareByDescending<CustomerEntity> { last[it.id] ?: 0L }.thenBy { it.name })
    }
    val recentEmployees by lazy {
        val last = vouchers.filter { it.employeeId != null }.groupBy { it.employeeId!! }.mapValues { (_, l) -> l.maxOf { it.createdAt } }
        employees.filter { it.active }.sortedWith(compareByDescending<EmployeeEntity> { last[it.id] ?: 0L }.thenBy { it.name })
    }
    val recentPayees by lazy { vouchers.mapNotNull { it.payee }.reversed().distinct().take(12) }

    /** Customers owing money (positive balances), per currency. */
    val owedByCustomers by lazy { Pair2(customerBal.values.sumOf { maxOf(it.usd, 0) }, customerBal.values.sumOf { maxOf(it.lbp, 0) }) }
    val advancesTotal by lazy { Pair2(advanceBal.values.sumOf { it.usd }, advanceBal.values.sumOf { it.lbp }) }
    val floatsTotal by lazy { Pair2(floatBalByEmployee.values.sumOf { it.usd }, floatBalByEmployee.values.sumOf { it.lbp }) }
}

class MainVM(app: Application) : AndroidViewModel(app) {
    private val k = KhaznaApp.of(app)
    val svc: CashService get() = k.svc
    private val dao get() = k.db.dao()

    @Suppress("UNCHECKED_CAST")
    val snapshot: StateFlow<Snapshot?> = combine(
        listOf<Flow<Any>>(
            dao.boxesFlow(), dao.sessionsFlow(), dao.allVouchersFlow(), dao.movementsFlow(), dao.partyEntriesFlow(),
            dao.expensesFlow(), dao.floatsFlow(), dao.customersFlow(), dao.employeesFlow(), dao.categoriesFlow(), svc.settings.flow,
        )
    ) { a ->
        Snapshot(
            a[0] as List<BoxEntity>, a[1] as List<SessionEntity>, a[2] as List<VoucherEntity>, a[3] as List<CashMovementEntity>,
            a[4] as List<PartyEntryEntity>, a[5] as List<ExpenseLineEntity>, a[6] as List<FloatEntity>, a[7] as List<CustomerEntity>,
            a[8] as List<EmployeeEntity>, a[9] as List<CategoryEntity>, a[10] as AppSettings,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** A business-rule error to show in plain language. */
    val error = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)

    /**
     * Runs a write. While one is running, further taps are ignored (and the request key
     * makes a repeated save return the same voucher anyway).
     */
    fun <T> run(onOk: (T) -> Unit = {}, block: suspend CashService.() -> T) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                val r = svc.block()
                onOk(r)
            } catch (e: KhaznaException) {
                error.value = e.text(Lang.isAr)
            } catch (e: Exception) {
                error.value = Lang.t("حدث خطأ غير متوقع ولم يُحفظ شيء: ", "Unexpected error, nothing was saved: ") + (e.message ?: e.javaClass.simpleName)
            } finally {
                busy.value = false
            }
        }
    }

    fun showError(msg: String) { error.value = msg }
}
