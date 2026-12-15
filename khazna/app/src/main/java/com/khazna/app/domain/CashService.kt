package com.khazna.app.domain

import androidx.room.withTransaction
import com.khazna.app.data.ActivityLogEntity
import com.khazna.app.data.BoxEntity
import com.khazna.app.data.BoxKind
import com.khazna.app.data.CashMovementEntity
import com.khazna.app.data.CategoryEntity
import com.khazna.app.data.CountPhase
import com.khazna.app.data.CustomerEntity
import com.khazna.app.data.EmployeeEntity
import com.khazna.app.data.ExpenseLineEntity
import com.khazna.app.data.ExpenseSource
import com.khazna.app.data.FloatEntity
import com.khazna.app.data.FloatStatus
import com.khazna.app.data.KhaznaDatabase
import com.khazna.app.data.MoveKind
import com.khazna.app.data.PartyEntryEntity
import com.khazna.app.data.PartyKind
import com.khazna.app.data.PartyType
import com.khazna.app.data.SessionCountEntity
import com.khazna.app.data.SessionEntity
import com.khazna.app.data.SessionStatus
import com.khazna.app.data.Settings
import com.khazna.app.data.VoucherEntity
import com.khazna.app.data.VoucherSeqEntity
import com.khazna.app.data.VoucherStatus
import com.khazna.app.data.VoucherType
import java.time.Instant
import java.time.ZoneId

/** One denomination line of a cash count. [denomination] in minor units. */
data class CountLine(val currency: Currency, val denomination: Long, val quantity: Long)

/** A purchase made from a work float, entered at settlement. */
data class Purchase(val categoryId: Long?, val amount: Long, val description: String? = null, val photoPath: String? = null)

data class CloseResult(val session: SessionEntity, val diffUsd: Long, val diffLbp: Long, val adjustment: VoucherEntity?)

/**
 * The only place that writes money. Every public operation:
 *  - runs in ONE database transaction (all rows saved or none),
 *  - refuses boxes that are not open and balances that would go negative,
 *  - numbers its voucher gap-free per type and year,
 *  - is idempotent on its requestKey (a double tap returns the first voucher),
 *  - writes an activity-log row in the same transaction.
 */
class CashService(
    private val db: KhaznaDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private val dao = db.dao()
    val settings = Settings(dao)

    // ------------------------------------------------------------------ internals

    private data class Mv(val boxId: Long, val currency: Currency, val amount: Long, val kind: MoveKind)
    private data class Pe(
        val type: PartyType, val currency: Currency, val amount: Long, val kind: PartyKind,
        val customerId: Long? = null, val employeeId: Long? = null, val floatId: Long? = null,
    )
    private data class Ex(
        val categoryId: Long?, val currency: Currency, val amount: Long, val source: ExpenseSource,
        val boxId: Long? = null, val employeeId: Long? = null, val description: String? = null, val photoPath: String? = null,
    )

    private data class Draft(
        val type: VoucherType,
        val requestKey: String,
        val amount: Long,
        val currency: Currency,
        val rate: Long,
        val boxId: Long? = null,
        val toBoxId: Long? = null,
        val customerId: Long? = null,
        val employeeId: Long? = null,
        val floatId: Long? = null,
        val payee: String? = null,
        val categoryId: Long? = null,
        val description: String? = null,
        val amount2: Long? = null,
        val currency2: Currency? = null,
        val photoPath: String? = null,
        val invoiceRef: String? = null,
        val voidOfId: Long? = null,
        val voidReason: String? = null,
        val moves: List<Mv> = emptyList(),
        val parties: List<Pe> = emptyList(),
        val expenses: List<Ex> = emptyList(),
        /** only the setup opening balance may be posted into a box with no open session */
        val allowClosedBox: Boolean = false,
    )

    private fun yearOf(t: Long) = Instant.ofEpochMilli(t).atZone(zone).year

    private suspend fun log(action: String, entity: String, id: Long?, details: String) {
        dao.insertLog(ActivityLogEntity(at = clock(), action = action, entity = entity, entityId = id, details = details))
    }

    private fun positive(amount: Long) { if (amount <= 0) throw KhaznaException.InvalidAmount() }

    private suspend fun boxName(id: Long) = dao.box(id)?.name ?: throw KhaznaException.NotFound()

    /** Must be called inside a transaction. */
    private suspend fun post(d: Draft, logAction: String = "CREATE"): VoucherEntity {
        dao.voucherByKey(d.requestKey)?.let { return it }
        val moves = d.moves.filter { it.amount != 0L }
        val sessions = HashMap<Long, Long?>()
        for (boxId in moves.map { it.boxId }.distinct()) {
            val name = boxName(boxId)
            val s = dao.openSession(boxId)
            if (s == null && !d.allowClosedBox) throw KhaznaException.BoxClosed(name)
            sessions[boxId] = s?.id
        }
        // A box can never go negative, in either currency.
        for ((key, list) in moves.groupBy { it.boxId to it.currency }) {
            val delta = list.sumOf { it.amount }
            if (delta < 0) {
                val bal = dao.boxBalance(key.first, key.second)
                if (bal + delta < 0) throw KhaznaException.InsufficientFunds(boxName(key.first), bal, key.second)
            }
        }
        val now = clock()
        val year = yearOf(now)
        val seq = (dao.seqLast(d.type, year) ?: 0) + 1
        dao.putSeq(VoucherSeqEntity(d.type, year, seq))
        val number = "%s-%d-%04d".format(java.util.Locale.ROOT, d.type.prefix, year, seq)
        val v = VoucherEntity(
            number = number, type = d.type, year = year, seq = seq, createdAt = now,
            boxId = d.boxId, toBoxId = d.toBoxId, sessionId = d.boxId?.let { sessions[it] ?: dao.openSession(it)?.id },
            customerId = d.customerId, employeeId = d.employeeId, floatId = d.floatId, payee = d.payee,
            categoryId = d.categoryId, description = d.description?.trim()?.ifBlank { null },
            amount = d.amount, currency = d.currency, amount2 = d.amount2, currency2 = d.currency2, rate = d.rate,
            voidOfId = d.voidOfId, voidReason = d.voidReason, photoPath = d.photoPath, invoiceRef = d.invoiceRef,
            requestKey = d.requestKey,
        )
        val id = dao.insertVoucher(v)
        if (moves.isNotEmpty()) dao.insertMovements(moves.map {
            CashMovementEntity(voucherId = id, boxId = it.boxId, sessionId = sessions[it.boxId], currency = it.currency,
                amount = it.amount, kind = it.kind, rate = d.rate, createdAt = now)
        })
        val parties = d.parties.filter { it.amount != 0L }
        if (parties.isNotEmpty()) dao.insertParty(parties.map {
            PartyEntryEntity(voucherId = id, partyType = it.type, customerId = it.customerId, employeeId = it.employeeId,
                floatId = it.floatId, currency = it.currency, amount = it.amount, kind = it.kind, rate = d.rate, createdAt = now)
        })
        val ex = d.expenses.filter { it.amount != 0L }
        if (ex.isNotEmpty()) dao.insertExpenses(ex.map {
            ExpenseLineEntity(voucherId = id, categoryId = it.categoryId, currency = it.currency, amount = it.amount,
                source = it.source, boxId = it.boxId, employeeId = it.employeeId, description = it.description,
                photoPath = it.photoPath, createdAt = now)
        })
        log(logAction, "voucher", id, "$number ${Money.format(d.amount, d.currency, true)}" +
            (d.voidReason?.let { " — $it" } ?: ""))
        return v.copy(id = id)
    }

    private suspend fun <T> tx(block: suspend () -> T): T = db.withTransaction { block() }

    // ------------------------------------------------------------------ setup & master data

    /** Creates the default boxes, categories and settings if they do not exist yet. Idempotent. */
    suspend fun ensureDefaults() = tx {
        val now = clock()
        if (dao.boxes().isEmpty()) {
            dao.insertBox(BoxEntity(name = "الخزنة الرئيسية", kind = BoxKind.MAIN, sortOrder = 0, createdAt = now))
            dao.insertBox(BoxEntity(name = "صندوق النثرية", kind = BoxKind.PETTY, pettyTargetUsd = 20_000, sortOrder = 1, createdAt = now))
        }
        if (dao.categories().isEmpty()) {
            Settings.DEFAULT_CATEGORIES.forEachIndexed { i, n -> dao.insertCategory(CategoryEntity(name = n, sortOrder = i)) }
        }
        if (dao.setting(Settings.RATE) == null) settings.put(Settings.RATE, Settings.DEFAULT_RATE.toString())
    }

    suspend fun addBox(name: String, kind: BoxKind = BoxKind.OTHER): Long = tx {
        if (name.isBlank()) throw KhaznaException.NameRequired()
        val order = (dao.boxes().maxOfOrNull { it.sortOrder } ?: 0) + 1
        val id = dao.insertBox(BoxEntity(name = name.trim(), kind = kind, sortOrder = order, createdAt = clock()))
        log("CREATE", "box", id, name.trim())
        id
    }

    suspend fun updateBox(box: BoxEntity) = tx {
        if (box.name.isBlank()) throw KhaznaException.NameRequired()
        dao.updateBox(box)
        log("SETTINGS", "box", box.id, "${box.name} target ${Money.format(box.pettyTargetUsd, Currency.USD)} / ${Money.format(box.pettyTargetLbp, Currency.LBP)}")
    }

    /** Opening cash of a box at first-run setup. Only allowed while the box has no movements. */
    suspend fun setOpeningBalance(requestKey: String, boxId: Long, usd: Long, lbp: Long): VoucherEntity? = tx {
        dao.voucherByKey(requestKey)?.let { return@tx it }
        if (usd < 0 || lbp < 0) throw KhaznaException.InvalidAmount()
        if (usd == 0L && lbp == 0L) return@tx null
        if (dao.movementCount(boxId) > 0) throw KhaznaException.Message(
            "لا يمكن إدخال رصيد افتتاحي لصندوق فيه حركات.", "Opening cash can only be set on a box with no movements.")
        post(Draft(
            type = VoucherType.OPENING, requestKey = requestKey,
            amount = if (usd != 0L) usd else lbp, currency = if (usd != 0L) Currency.USD else Currency.LBP,
            amount2 = if (usd != 0L && lbp != 0L) lbp else null, currency2 = if (usd != 0L && lbp != 0L) Currency.LBP else null,
            rate = settings.rate(), boxId = boxId, allowClosedBox = true, description = "رصيد افتتاحي",
            moves = listOf(Mv(boxId, Currency.USD, usd, MoveKind.OPENING), Mv(boxId, Currency.LBP, lbp, MoveKind.OPENING)),
        ))
    }

    suspend fun addCustomer(name: String, phone: String?, openingUsd: Long = 0, openingLbp: Long = 0): Long = tx {
        if (name.isBlank()) throw KhaznaException.NameRequired()
        val id = dao.insertCustomer(CustomerEntity(name = name.trim(), phone = phone?.trim()?.ifBlank { null }, createdAt = clock()))
        log("CREATE", "customer", id, name.trim())
        val rate = settings.rate()
        for ((cur, amt) in listOf(Currency.USD to openingUsd, Currency.LBP to openingLbp)) {
            if (amt != 0L) post(Draft(
                type = VoucherType.CUSTOMER_DUE, requestKey = "cust-open-$id-$cur", amount = amt, currency = cur, rate = rate,
                customerId = id, description = "رصيد افتتاحي",
                parties = listOf(Pe(PartyType.CUSTOMER, cur, amt, PartyKind.OPENING, customerId = id)),
            ))
        }
        id
    }

    suspend fun updateCustomer(c: CustomerEntity) = tx {
        if (c.name.isBlank()) throw KhaznaException.NameRequired()
        dao.updateCustomer(c); log("SETTINGS", "customer", c.id, c.name)
    }

    suspend fun addEmployee(name: String, phone: String?, limitUsd: Long = 0, limitLbp: Long = 0): Long = tx {
        if (name.isBlank()) throw KhaznaException.NameRequired()
        val id = dao.insertEmployee(EmployeeEntity(name = name.trim(), phone = phone?.trim()?.ifBlank { null },
            advanceLimitUsd = limitUsd, advanceLimitLbp = limitLbp, createdAt = clock()))
        log("CREATE", "employee", id, name.trim())
        id
    }

    suspend fun updateEmployee(e: EmployeeEntity) = tx {
        if (e.name.isBlank()) throw KhaznaException.NameRequired()
        dao.updateEmployee(e); log("SETTINGS", "employee", e.id, "${e.name} limit ${Money.format(e.advanceLimitUsd, Currency.USD)}")
    }

    suspend fun addCategory(name: String): Long = tx {
        if (name.isBlank()) throw KhaznaException.NameRequired()
        val order = (dao.categories().maxOfOrNull { it.sortOrder } ?: 0) + 1
        val id = dao.insertCategory(CategoryEntity(name = name.trim(), sortOrder = order))
        log("SETTINGS", "category", id, name.trim()); id
    }

    suspend fun updateCategory(c: CategoryEntity) = tx {
        if (c.name.isBlank()) throw KhaznaException.NameRequired()
        dao.updateCategory(c); log("SETTINGS", "category", c.id, c.name + if (c.active) "" else " (off)")
    }

    /** Changing the rate needs the manager PIN. Old vouchers keep the rate they were saved with. */
    suspend fun setRate(rate: Long, managerOk: Boolean) = tx {
        if (!managerOk) throw KhaznaException.ManagerPinRequired()
        if (rate <= 0) throw KhaznaException.InvalidRate()
        val old = settings.rate()
        settings.put(Settings.RATE, rate.toString())
        log("SETTINGS", "rate", null, "${Money.number(old, Currency.LBP)} → ${Money.number(rate, Currency.LBP)}")
    }

    suspend fun putSetting(key: String, value: String, logIt: Boolean = true) = tx {
        settings.put(key, value)
        if (logIt) log("SETTINGS", key, null, if (key.contains("hash")) "••••" else value)
    }

    suspend fun logEvent(action: String, entity: String, details: String) = tx { log(action, entity, null, details) }

    // ------------------------------------------------------------------ sessions

    suspend fun openSession(
        boxId: Long, countedUsd: Long, countedLbp: Long, note: String?, counts: List<CountLine> = emptyList(),
    ): SessionEntity = tx {
        val name = boxName(boxId)
        if (dao.openSession(boxId) != null) throw KhaznaException.SessionAlreadyOpen(name)
        if (countedUsd < 0 || countedLbp < 0) throw KhaznaException.InvalidAmount()
        val expUsd = dao.boxBalance(boxId, Currency.USD)
        val expLbp = dao.boxBalance(boxId, Currency.LBP)
        val dUsd = countedUsd - expUsd
        val dLbp = countedLbp - expLbp
        if ((dUsd != 0L || dLbp != 0L) && note.isNullOrBlank()) throw KhaznaException.ReasonRequired()
        val now = clock()
        val s = SessionEntity(boxId = boxId, status = SessionStatus.OPEN, openedAt = now,
            openExpectedUsd = expUsd, openExpectedLbp = expLbp, openCountedUsd = countedUsd, openCountedLbp = countedLbp,
            openNote = note?.trim()?.ifBlank { null })
        val sid = dao.insertSession(s)
        if (counts.isNotEmpty()) dao.insertCounts(counts.map { SessionCountEntity(sessionId = sid, phase = CountPhase.OPEN, currency = it.currency, denomination = it.denomination, quantity = it.quantity) })
        log("OPEN", "session", sid, name)
        if (dUsd != 0L || dLbp != 0L) postDiff("open-$sid", boxId, dUsd, dLbp, "فرق عند الفتح: ${note!!.trim()}")
        s.copy(id = sid)
    }

    private suspend fun postDiff(key: String, boxId: Long, dUsd: Long, dLbp: Long, note: String): VoucherEntity {
        val primaryUsd = dUsd != 0L
        return post(Draft(
            type = VoucherType.ADJUSTMENT, requestKey = key,
            amount = if (primaryUsd) dUsd else dLbp, currency = if (primaryUsd) Currency.USD else Currency.LBP,
            amount2 = if (primaryUsd && dLbp != 0L) dLbp else null, currency2 = if (primaryUsd && dLbp != 0L) Currency.LBP else null,
            rate = settings.rate(), boxId = boxId, description = note,
            moves = listOf(Mv(boxId, Currency.USD, dUsd, MoveKind.DIFF), Mv(boxId, Currency.LBP, dLbp, MoveKind.DIFF)),
        ))
    }

    suspend fun closeSession(
        boxId: Long, countedUsd: Long, countedLbp: Long, note: String?, counts: List<CountLine> = emptyList(),
    ): CloseResult = tx {
        val name = boxName(boxId)
        val s = dao.openSession(boxId) ?: throw KhaznaException.NoOpenSession(name)
        if (countedUsd < 0 || countedLbp < 0) throw KhaznaException.InvalidAmount()
        val expUsd = dao.boxBalance(boxId, Currency.USD)
        val expLbp = dao.boxBalance(boxId, Currency.LBP)
        val dUsd = countedUsd - expUsd
        val dLbp = countedLbp - expLbp
        if ((dUsd != 0L || dLbp != 0L) && note.isNullOrBlank()) throw KhaznaException.ReasonRequired()
        val adj = if (dUsd != 0L || dLbp != 0L)
            postDiff("close-${s.id}-${s.reopenCount}", boxId, dUsd, dLbp, "فرق عند الإقفال: ${note!!.trim()}") else null
        val closed = s.copy(status = SessionStatus.CLOSED, closedAt = clock(), closeExpectedUsd = expUsd, closeExpectedLbp = expLbp,
            closeCountedUsd = countedUsd, closeCountedLbp = countedLbp, closeNote = note?.trim()?.ifBlank { null })
        dao.updateSession(closed)
        if (counts.isNotEmpty()) dao.insertCounts(counts.map { SessionCountEntity(sessionId = s.id, phase = CountPhase.CLOSE, currency = it.currency, denomination = it.denomination, quantity = it.quantity) })
        log("CLOSE", "session", s.id, "$name — ${Money.format(countedUsd, Currency.USD)} / ${Money.format(countedLbp, Currency.LBP)}")
        CloseResult(closed, dUsd, dLbp, adj)
    }

    /** Reopening a locked session needs the manager PIN and is logged. Only the box's last session can be reopened. */
    suspend fun reopenSession(sessionId: Long, reason: String, managerOk: Boolean): SessionEntity = tx {
        if (!managerOk) throw KhaznaException.ManagerPinRequired()
        if (reason.isBlank()) throw KhaznaException.ReasonRequired()
        val s = dao.session(sessionId) ?: throw KhaznaException.NotFound()
        val name = boxName(s.boxId)
        if (s.status != SessionStatus.CLOSED) throw KhaznaException.SessionAlreadyOpen(name)
        if (dao.openSession(s.boxId) != null) throw KhaznaException.SessionAlreadyOpen(name)
        val last = dao.lastClosedSession(s.boxId)
        val newer = dao.sessions().any { it.boxId == s.boxId && it.openedAt > s.openedAt }
        if (last?.id != s.id || newer) throw KhaznaException.Message(
            "يمكن إعادة فتح آخر جلسة فقط لهذا الصندوق.", "Only the latest session of this box can be reopened.")
        val re = s.copy(status = SessionStatus.OPEN, reopenCount = s.reopenCount + 1)
        dao.updateSession(re)
        log("REOPEN", "session", s.id, "$name — ${reason.trim()}")
        re
    }

    // ------------------------------------------------------------------ operations

    suspend fun receive(
        requestKey: String, boxId: Long, customerId: Long?, amount: Long, currency: Currency,
        creditCurrency: Currency = currency, rate: Long? = null, payer: String? = null,
        description: String? = null, photoPath: String? = null,
    ): VoucherEntity = tx {
        dao.voucherByKey(requestKey)?.let { return@tx it }
        positive(amount)
        val r = rate ?: settings.rate()
        if (r <= 0) throw KhaznaException.InvalidRate()
        val credited = Money.convert(amount, currency, creditCurrency, r)
        post(Draft(
            type = VoucherType.RECEIPT, requestKey = requestKey, amount = amount, currency = currency, rate = r,
            boxId = boxId, customerId = customerId, payee = payer, description = description, photoPath = photoPath,
            amount2 = if (customerId != null && creditCurrency != currency) credited else null,
            currency2 = if (customerId != null && creditCurrency != currency) creditCurrency else null,
            moves = listOf(Mv(boxId, currency, amount, if (customerId != null) MoveKind.CUSTOMER_IN else MoveKind.OTHER_IN)),
            parties = if (customerId != null) listOf(Pe(PartyType.CUSTOMER, creditCurrency, -credited, PartyKind.PAYMENT, customerId = customerId)) else emptyList(),
        ))
    }

    suspend fun pay(
        requestKey: String, boxId: Long, payee: String?, categoryId: Long?, amount: Long, currency: Currency,
        description: String? = null, photoPath: String? = null,
    ): VoucherEntity = tx {
        positive(amount)
        post(Draft(
            type = VoucherType.PAYMENT, requestKey = requestKey, amount = amount, currency = currency, rate = settings.rate(),
            boxId = boxId, payee = payee?.trim()?.ifBlank { null }, categoryId = categoryId, description = description, photoPath = photoPath,
            moves = listOf(Mv(boxId, currency, -amount, MoveKind.EXPENSE_OUT)),
            expenses = listOf(Ex(categoryId, currency, amount, ExpenseSource.DIRECT, boxId = boxId, description = description ?: payee, photoPath = photoPath)),
        ))
    }

    suspend fun customerDue(
        requestKey: String, customerId: Long, amount: Long, currency: Currency, invoiceRef: String?, description: String? = null,
    ): VoucherEntity = tx {
        positive(amount)
        post(Draft(
            type = VoucherType.CUSTOMER_DUE, requestKey = requestKey, amount = amount, currency = currency, rate = settings.rate(),
            customerId = customerId, invoiceRef = invoiceRef?.trim()?.ifBlank { null }, description = description,
            parties = listOf(Pe(PartyType.CUSTOMER, currency, amount, PartyKind.DUE, customerId = customerId)),
        ))
    }

    suspend fun giveAdvance(
        requestKey: String, boxId: Long, employeeId: Long, amount: Long, currency: Currency,
        description: String? = null, managerOk: Boolean = false,
    ): VoucherEntity = tx {
        dao.voucherByKey(requestKey)?.let { return@tx it }
        positive(amount)
        val emp = dao.employee(employeeId) ?: throw KhaznaException.NotFound()
        val limit = if (currency == Currency.USD) emp.advanceLimitUsd else emp.advanceLimitLbp
        val outstanding = dao.advanceBalance(employeeId, currency)
        if (limit > 0 && outstanding + amount > limit && !managerOk)
            throw KhaznaException.AdvanceLimitExceeded(limit, currency, outstanding)
        post(Draft(
            type = VoucherType.ADVANCE, requestKey = requestKey, amount = amount, currency = currency, rate = settings.rate(),
            boxId = boxId, employeeId = employeeId, description = description,
            moves = listOf(Mv(boxId, currency, -amount, MoveKind.ADVANCE_OUT)),
            parties = listOf(Pe(PartyType.ADVANCE, currency, amount, PartyKind.ADVANCE_GIVEN, employeeId = employeeId)),
        ))
    }

    suspend fun repayAdvanceCash(
        requestKey: String, boxId: Long, employeeId: Long, amount: Long, currency: Currency, description: String? = null,
    ): VoucherEntity = tx {
        dao.voucherByKey(requestKey)?.let { return@tx it }
        positive(amount)
        val owed = dao.advanceBalance(employeeId, currency)
        if (amount > owed) throw KhaznaException.MoreThanOwed(owed, currency)
        post(Draft(
            type = VoucherType.ADVANCE_REPAY, requestKey = requestKey, amount = amount, currency = currency, rate = settings.rate(),
            boxId = boxId, employeeId = employeeId, description = description,
            moves = listOf(Mv(boxId, currency, amount, MoveKind.ADVANCE_REPAY_IN)),
            parties = listOf(Pe(PartyType.ADVANCE, currency, -amount, PartyKind.ADVANCE_REPAID, employeeId = employeeId)),
        ))
    }

    /** Deduction from salary as a cashless entry: nothing enters or leaves a box. */
    suspend fun deductAdvance(
        requestKey: String, employeeId: Long, amount: Long, currency: Currency, description: String? = null,
    ): VoucherEntity = tx {
        dao.voucherByKey(requestKey)?.let { return@tx it }
        positive(amount)
        val owed = dao.advanceBalance(employeeId, currency)
        if (amount > owed) throw KhaznaException.MoreThanOwed(owed, currency)
        post(Draft(
            type = VoucherType.ADVANCE_DEDUCT, requestKey = requestKey, amount = amount, currency = currency, rate = settings.rate(),
            employeeId = employeeId, description = description,
            parties = listOf(Pe(PartyType.ADVANCE, currency, -amount, PartyKind.ADVANCE_DEDUCTED, employeeId = employeeId)),
        ))
    }

    /** Cash salary with an advance deduction: only the net amount leaves the box. */
    suspend fun paySalary(
        requestKey: String, boxId: Long, employeeId: Long, gross: Long, currency: Currency, deduction: Long,
        categoryId: Long?, description: String? = null,
    ): VoucherEntity = tx {
        dao.voucherByKey(requestKey)?.let { return@tx it }
        positive(gross)
        if (deduction < 0 || deduction > gross) throw KhaznaException.InvalidAmount()
        val owed = dao.advanceBalance(employeeId, currency)
        if (deduction > owed) throw KhaznaException.MoreThanOwed(owed, currency)
        post(Draft(
            type = VoucherType.SALARY, requestKey = requestKey, amount = gross, currency = currency, rate = settings.rate(),
            amount2 = deduction, currency2 = currency, boxId = boxId, employeeId = employeeId, categoryId = categoryId,
            description = description,
            moves = listOf(Mv(boxId, currency, -(gross - deduction), MoveKind.SALARY_OUT)),
            parties = listOf(Pe(PartyType.ADVANCE, currency, -deduction, PartyKind.ADVANCE_DEDUCTED, employeeId = employeeId)),
            expenses = listOf(Ex(categoryId, currency, gross, ExpenseSource.SALARY, boxId = boxId, employeeId = employeeId, description = description)),
        ))
    }

    suspend fun issueFloat(
        requestKey: String, boxId: Long, employeeId: Long, amount: Long, currency: Currency, description: String? = null,
    ): VoucherEntity = tx {
        dao.voucherByKey(requestKey)?.let { return@tx it }
        positive(amount)
        val now = clock()
        val fid = dao.insertFloat(FloatEntity(employeeId = employeeId, boxId = boxId, currency = currency, amount = amount,
            issuedAt = now, description = description?.trim()?.ifBlank { null }))
        val v = post(Draft(
            type = VoucherType.FLOAT_ISSUE, requestKey = requestKey, amount = amount, currency = currency, rate = settings.rate(),
            boxId = boxId, employeeId = employeeId, floatId = fid, description = description,
            moves = listOf(Mv(boxId, currency, -amount, MoveKind.FLOAT_OUT)),
            parties = listOf(Pe(PartyType.FLOAT, currency, amount, PartyKind.FLOAT_GIVEN, employeeId = employeeId, floatId = fid)),
        ))
        dao.updateFloat(dao.floatById(fid)!!.copy(issueVoucherId = v.id))
        v
    }

    /**
     * Settles a work float: purchases become expenses, any leftover returns to [boxId];
     * if purchases exceed the float, the difference is paid out of [boxId]. Afterwards the float is at 0.
     */
    suspend fun settleFloat(
        requestKey: String, floatId: Long, boxId: Long?, purchases: List<Purchase>, description: String? = null,
    ): VoucherEntity = tx {
        dao.voucherByKey(requestKey)?.let { return@tx it }
        val f = dao.floatById(floatId) ?: throw KhaznaException.NotFound()
        if (f.status != FloatStatus.OPEN) throw KhaznaException.FloatNotOpen()
        purchases.forEach { if (it.amount <= 0) throw KhaznaException.InvalidAmount() }
        val box = boxId ?: f.boxId
        val outstanding = dao.floatBalance(floatId)
        val spent = purchases.sumOf { it.amount }
        val returned = if (spent <= outstanding) outstanding - spent else 0L
        val extra = if (spent > outstanding) spent - outstanding else 0L
        val cur = f.currency
        val v = post(Draft(
            type = VoucherType.FLOAT_SETTLE, requestKey = requestKey, amount = spent, currency = cur, rate = settings.rate(),
            amount2 = if (returned > 0) returned else if (extra > 0) extra else 0L, currency2 = cur,
            boxId = box, employeeId = f.employeeId, floatId = floatId, description = description,
            moves = listOf(Mv(box, cur, returned, MoveKind.FLOAT_RETURN_IN), Mv(box, cur, -extra, MoveKind.FLOAT_EXTRA_OUT)),
            parties = listOf(
                Pe(PartyType.FLOAT, cur, -spent, PartyKind.FLOAT_PURCHASES, employeeId = f.employeeId, floatId = floatId),
                Pe(PartyType.FLOAT, cur, -returned, PartyKind.FLOAT_RETURNED, employeeId = f.employeeId, floatId = floatId),
                Pe(PartyType.FLOAT, cur, extra, PartyKind.FLOAT_EXTRA_PAID, employeeId = f.employeeId, floatId = floatId),
            ),
            expenses = purchases.map { Ex(it.categoryId, cur, it.amount, ExpenseSource.FLOAT, boxId = f.boxId, employeeId = f.employeeId, description = it.description, photoPath = it.photoPath) },
        ))
        dao.updateFloat(f.copy(status = FloatStatus.SETTLED, settledAt = clock(), settleVoucherId = v.id))
        v
    }

    suspend fun transfer(
        requestKey: String, fromBoxId: Long, toBoxId: Long, amount: Long, currency: Currency, description: String? = null,
    ): VoucherEntity = tx {
        positive(amount)
        if (fromBoxId == toBoxId) throw KhaznaException.SameBox()
        post(Draft(
            type = VoucherType.TRANSFER, requestKey = requestKey, amount = amount, currency = currency, rate = settings.rate(),
            boxId = fromBoxId, toBoxId = toBoxId, description = description,
            moves = listOf(Mv(fromBoxId, currency, -amount, MoveKind.TRANSFER_OUT), Mv(toBoxId, currency, amount, MoveKind.TRANSFER_IN)),
        ))
    }

    suspend fun exchange(
        requestKey: String, boxId: Long, from: Currency, fromAmount: Long, toAmount: Long, rate: Long, description: String? = null,
    ): VoucherEntity = tx {
        positive(fromAmount); positive(toAmount)
        if (rate <= 0) throw KhaznaException.InvalidRate()
        val to = if (from == Currency.USD) Currency.LBP else Currency.USD
        post(Draft(
            type = VoucherType.EXCHANGE, requestKey = requestKey, amount = fromAmount, currency = from, rate = rate,
            amount2 = toAmount, currency2 = to, boxId = boxId, description = description,
            moves = listOf(Mv(boxId, from, -fromAmount, MoveKind.EXCHANGE_OUT), Mv(boxId, to, toAmount, MoveKind.EXCHANGE_IN)),
        ))
    }

    suspend fun bankDeposit(
        requestKey: String, boxId: Long, amount: Long, currency: Currency, bank: String?, description: String? = null, photoPath: String? = null,
    ): VoucherEntity = tx {
        positive(amount)
        post(Draft(
            type = VoucherType.BANK_DEPOSIT, requestKey = requestKey, amount = amount, currency = currency, rate = settings.rate(),
            boxId = boxId, payee = bank?.trim()?.ifBlank { null }, description = description, photoPath = photoPath,
            moves = listOf(Mv(boxId, currency, -amount, MoveKind.BANK_OUT)),
        ))
    }

    suspend fun handover(
        requestKey: String, boxId: Long, amount: Long, currency: Currency, receiver: String?, description: String? = null,
    ): VoucherEntity = tx {
        positive(amount)
        post(Draft(
            type = VoucherType.HANDOVER, requestKey = requestKey, amount = amount, currency = currency, rate = settings.rate(),
            boxId = boxId, payee = receiver?.trim()?.ifBlank { null }, description = description,
            moves = listOf(Mv(boxId, currency, -amount, MoveKind.HANDOVER_OUT)),
        ))
    }

    // ------------------------------------------------------------------ void

    /**
     * Voids a voucher by posting its exact opposite. Requires a reason; voiding a voucher from a
     * closed day requires the manager PIN. Both vouchers stay visible and linked.
     */
    suspend fun void(requestKey: String, voucherId: Long, reason: String, managerOk: Boolean = false): VoucherEntity = tx {
        dao.voucherByKey(requestKey)?.let { return@tx it }
        val v = dao.voucher(voucherId) ?: throw KhaznaException.NotFound()
        if (v.status == VoucherStatus.VOIDED) throw KhaznaException.AlreadyVoided()
        if (v.type == VoucherType.VOID || v.type == VoucherType.ADJUSTMENT || v.type == VoucherType.OPENING)
            throw KhaznaException.NotVoidable()
        if (reason.isBlank()) throw KhaznaException.ReasonRequired()
        if (!managerOk && isFromClosedDay(v)) throw KhaznaException.ManagerPinRequired()

        val f = v.floatId?.let { dao.floatById(it) }
        if (v.type == VoucherType.FLOAT_ISSUE && f?.status != FloatStatus.OPEN) throw KhaznaException.Message(
            "لا يمكن إلغاء عهدة تمت تسويتها. ألغِ سند التسوية أولاً.",
            "A settled float cannot be voided. Void its settlement first.")
        if (v.type == VoucherType.FLOAT_SETTLE && (f?.status != FloatStatus.SETTLED || f.settleVoucherId != v.id))
            throw KhaznaException.NotVoidable()

        val moves = dao.movementsOf(v.id)
        val parties = dao.partyOf(v.id)
        val expenses = dao.expensesOf(v.id)
        val vv = post(Draft(
            type = VoucherType.VOID, requestKey = requestKey, amount = v.amount, currency = v.currency, rate = v.rate,
            amount2 = v.amount2, currency2 = v.currency2, boxId = v.boxId, toBoxId = v.toBoxId, customerId = v.customerId,
            employeeId = v.employeeId, floatId = v.floatId, payee = v.payee, categoryId = v.categoryId,
            description = "إلغاء ${v.number}", voidOfId = v.id, voidReason = reason.trim(),
            moves = moves.map { Mv(it.boxId, it.currency, -it.amount, it.kind) },
            parties = parties.map { Pe(it.partyType, it.currency, -it.amount, it.kind, it.customerId, it.employeeId, it.floatId) },
            expenses = expenses.map { Ex(it.categoryId, it.currency, -it.amount, it.source, it.boxId, it.employeeId, it.description, it.photoPath) },
        ), logAction = "VOID")
        if (dao.markVoided(v.id, vv.id, reason.trim()) != 1) throw KhaznaException.AlreadyVoided()
        if (f != null) when (v.type) {
            VoucherType.FLOAT_ISSUE -> dao.updateFloat(f.copy(status = FloatStatus.VOIDED))
            VoucherType.FLOAT_SETTLE -> dao.updateFloat(f.copy(status = FloatStatus.OPEN, settledAt = null, settleVoucherId = null))
            else -> {}
        }
        vv
    }

    /**
     * True when any cash movement of the voucher belongs to a session that is now closed.
     * A cashless voucher (no session) counts as "closed day" once its calendar day has passed.
     */
    suspend fun isFromClosedDay(v: VoucherEntity): Boolean {
        val ids = (dao.movementsOf(v.id).mapNotNull { it.sessionId } + listOfNotNull(v.sessionId)).distinct()
        if (ids.isEmpty()) {
            val day = Instant.ofEpochMilli(v.createdAt).atZone(zone).toLocalDate()
            return day.isBefore(Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate())
        }
        return ids.any { dao.session(it)?.status == SessionStatus.CLOSED }
    }
}
