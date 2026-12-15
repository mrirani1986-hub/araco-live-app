package com.khazna.app.report

import com.khazna.app.data.ActivityLogEntity
import com.khazna.app.data.BoxKind
import com.khazna.app.data.CashMovementEntity
import com.khazna.app.data.FloatStatus
import com.khazna.app.data.MoveKind
import com.khazna.app.data.PartyEntryEntity
import com.khazna.app.data.PartyKind
import com.khazna.app.data.PartyType
import com.khazna.app.data.VoucherStatus
import com.khazna.app.data.VoucherType
import com.khazna.app.domain.Currency
import com.khazna.app.domain.Ledger
import com.khazna.app.ui.Fmt
import com.khazna.app.ui.Lang
import com.khazna.app.ui.R
import com.khazna.app.ui.Snapshot
import com.khazna.app.ui.actionLabel
import com.khazna.app.ui.displayName
import com.khazna.app.ui.label
import com.khazna.app.ui.screens.partyKindLabel
import com.khazna.app.ui.screens.voucherParty

data class ReportFilter(
    val from: Long = Long.MIN_VALUE,
    val to: Long = Long.MAX_VALUE,
    val periodLabel: String = "",
    val boxIds: Set<Long>? = null,
    val currency: Currency? = null,
    val customerId: Long? = null,
    val employeeId: Long? = null,
    val categoryId: Long? = null,
    val sessionId: Long? = null,
)

enum class ReportKind(val key: String, val ar: String, val en: String) {
    DAILY("daily", "تقرير الصندوق اليومي", "Daily cash report"),
    WHERE("where", "وين راحت المصاري؟", "Where did the money go"),
    BOX("box", "كشف حركة الصندوق", "Box movement statement"),
    EXPENSES("expenses", "المصاريف حسب الفئة", "Expenses by category"),
    ADVANCES("advances", "السلف المتبقية وكشف الموظف", "Advances & employee statement"),
    FLOATS("floats", "العهد المفتوحة والمسوّاة", "Open and settled floats"),
    CUSTOMERS("customers", "أرصدة الزبائن", "Customer balances"),
    CUSTOMER("customer", "كشف حساب زبون", "Customer statement"),
    PETTY("petty", "مطابقة النثرية", "Petty cash reconciliation"),
    DIFFS("diffs", "سجل العجز والزيادة", "Shortages & overages"),
    VOIDS("voids", "السندات الملغاة وسجل النشاط", "Voided vouchers & activity log");

    fun title() = Lang.t(ar, en)
    companion object { fun of(k: String) = entries.firstOrNull { it.key == k } ?: WHERE }
}

object Reports {
    private fun L(ar: String, en: String) = Lang.t(ar, en)
    private fun curs(f: ReportFilter) = f.currency?.let { listOf(it) } ?: Currency.entries.toList()
    private fun curTitle(c: Currency) = if (c == Currency.USD) L("بالدولار الأميركي", "In US dollars") else L("بالليرة اللبنانية", "In Lebanese pounds")
    private fun inRange(t: Long, f: ReportFilter) = t >= f.from && t < f.to

    fun filterText(f: ReportFilter, s: Snapshot): String = buildList {
        if (f.periodLabel.isNotBlank()) add(f.periodLabel)
        f.boxIds?.let { ids -> add(ids.mapNotNull { s.box(it)?.displayName() }.joinToString("، ")) }
        f.currency?.let { add(Fmt.cur(it)) }
        f.customerId?.let { s.customer(it)?.name?.let(::add) }
        f.employeeId?.let { s.employee(it)?.name?.let(::add) }
        f.categoryId?.let { s.category(it)?.name?.let(::add) }
    }.joinToString("  ·  ")

    fun build(kind: ReportKind, f: ReportFilter, s: Snapshot, log: List<ActivityLogEntity> = emptyList()): Report = when (kind) {
        ReportKind.DAILY -> daily(f, s)
        ReportKind.WHERE -> where(f, s)
        ReportKind.BOX -> box(f, s)
        ReportKind.EXPENSES -> expenses(f, s)
        ReportKind.ADVANCES -> advances(f, s)
        ReportKind.FLOATS -> floats(f, s)
        ReportKind.CUSTOMERS -> if (f.customerId != null) customer(f, s) else customers(f, s)
        ReportKind.CUSTOMER -> if (f.customerId != null) customer(f, s) else customers(f, s)
        ReportKind.PETTY -> petty(f, s)
        ReportKind.DIFFS -> diffs(f, s)
        ReportKind.VOIDS -> voids(f, s, log)
    }

    private fun describe(m: CashMovementEntity, s: Snapshot): String {
        val v = s.voucher(m.voucherId) ?: return ""
        return v.type.label() + (voucherParty(v, s)?.let { " · $it" } ?: "") + if (v.status == VoucherStatus.VOIDED) L(" (ملغى)", " (voided)") else ""
    }

    // 1 -------------------------------------------------------------- daily
    fun daily(f0: ReportFilter, s: Snapshot): Report {
        val session = f0.sessionId?.let { id -> s.sessions.firstOrNull { it.id == id } }
        val f = if (session != null) f0.copy(from = session.openedAt, to = (session.closedAt ?: Long.MAX_VALUE - 1) + 1, boxIds = setOf(session.boxId),
            periodLabel = Fmt.dateTime(session.openedAt) + (session.closedAt?.let { " → " + Fmt.time(it) } ?: "")) else f0
        val cs = curs(f)
        val openAdj = session?.let { se -> s.vouchers.firstOrNull { it.requestKey == "open-${se.id}" }?.id }
        val lines = mutableListOf<SummaryLine>()
        val tables = mutableListOf<Table>()
        val opening = HashMap<Currency, Long>(); val ins = HashMap<Currency, Long>(); val outs = HashMap<Currency, Long>()
        val diffs = HashMap<Currency, Long>(); val closing = HashMap<Currency, Long>()
        var ok = true
        for (c in cs) {
            val scope = s.movements.filter { it.currency == c && (f.boxIds == null || it.boxId in f.boxIds) }
            val flows: List<CashMovementEntity>
            if (session != null) {
                opening[c] = if (c == Currency.USD) session.openCountedUsd else session.openCountedLbp
                flows = scope.filter { it.sessionId == session.id && it.voucherId != openAdj }
            } else {
                opening[c] = scope.filter { it.createdAt < f.from }.sumOf { it.amount }
                flows = scope.filter { inRange(it.createdAt, f) }
            }
            val normal = flows.filter { it.kind != MoveKind.DIFF }
            ins[c] = normal.filter { it.amount > 0 }.sumOf { it.amount }
            outs[c] = -normal.filter { it.amount < 0 }.sumOf { it.amount }
            diffs[c] = flows.filter { it.kind == MoveKind.DIFF }.sumOf { it.amount }
            closing[c] = opening[c]!! + ins[c]!! - outs[c]!! + diffs[c]!!
            if (session?.closedAt != null) {
                val counted = if (c == Currency.USD) session.closeCountedUsd else session.closeCountedLbp
                if (counted != closing[c]) ok = false
            } else if (session == null) {
                if (closing[c] != scope.filter { it.createdAt < f.to }.sumOf { it.amount }) ok = false
            }
            if (normal.isNotEmpty() || flows.isNotEmpty()) tables += Table(
                L("الحركات ", "Movements ") + curTitle(c),
                listOf(Col(L("الوقت", "Time"), 0.7f), Col(L("السند", "Voucher"), 1.1f), Col(L("البيان", "Description"), 2.2f),
                    Col(L("داخل", "In"), 1.1f, true), Col(L("خارج", "Out"), 1.1f, true)),
                flows.map { m ->
                    listOf(t(if (session == null && f.to - f.from > 86_400_000L) Fmt.date(m.createdAt) else Fmt.time(m.createdAt)),
                        t(s.voucher(m.voucherId)?.number ?: ""), t(describe(m, s)),
                        if (m.amount > 0) n(m.amount, c) else Cell.E, if (m.amount < 0) n(-m.amount, c) else Cell.E)
                },
                total = listOf(t(L("المجموع", "Total"), true), Cell.E, Cell.E, n(flows.filter { it.amount > 0 }.sumOf { it.amount }, c, bold = true),
                    n(-flows.filter { it.amount < 0 }.sumOf { it.amount }, c, bold = true)),
                links = flows.map { R.voucher(it.voucherId) },
            )
        }
        lines += SummaryLine(L("الرصيد الافتتاحي", "Opening balance"), cs.map { n(opening[it]!!, it) })
        lines += SummaryLine(L("+ المقبوضات", "+ Money in"), cs.map { n(ins[it]!!, it) })
        lines += SummaryLine(L("− المدفوعات", "− Money out"), cs.map { n(outs[it]!!, it) })
        lines += SummaryLine(L("± فرق الجرد", "± Count difference"), cs.map { n(diffs[it]!!, it, signed = true) })
        lines += SummaryLine(L("= الرصيد الختامي", "= Closing balance"), cs.map { n(closing[it]!!, it, bold = true) }, bold = true)
        val notes = mutableListOf<String>()
        session?.closeNote?.let { notes += L("ملاحظة الإقفال: ", "Closing note: ") + it }
        session?.openNote?.let { notes += L("ملاحظة الفتح: ", "Opening note: ") + it }
        if (session != null && session.reopenCount > 0) notes += L("أُعيد فتح هذه الجلسة ${session.reopenCount} مرة.", "This session was reopened ${session.reopenCount} time(s).")
        if (session != null && session.closedAt == null) notes += L("الجلسة ما زالت مفتوحة.", "The session is still open.")
        return Report(ReportKind.DAILY.title() + (session?.let { " — " + (s.box(it.boxId)?.displayName() ?: "") } ?: ""),
            filterText(f, s), lines, tables, notes, signatures = true, balanced = ok)
    }

    // 2 -------------------------------------------------------------- where
    fun where(f: ReportFilter, s: Snapshot): Report {
        val tables = mutableListOf<Table>()
        val summary = mutableListOf<SummaryLine>()
        var ok = true
        val boxArg = f.boxIds?.joinToString(",")
        for (c in curs(f)) {
            val w = Ledger.where(s.movements, s.expenses, c, f.from, f.to, f.boxIds)
            ok = ok && w.balances
            fun link(k: com.khazna.app.domain.WhereKey) = R.vouchers("where=${k.name}&from=${f.from}&to=${f.to}&cur=${c.name}" + (boxArg?.let { "&boxes=$it" } ?: ""))
            val rows = mutableListOf<List<Cell>>(); val links = mutableListOf<String?>()
            rows += listOf(t(L("الرصيد الافتتاحي", "Opening balance"), true), n(w.opening, c, bold = true)); links += null
            w.ins.forEach { rows += listOf(t("+ " + it.key.label(Lang.isAr)), n(it.amount, c)); links += link(it.key) }
            w.outs.forEach { rows += listOf(t("− " + it.key.label(Lang.isAr)), n(it.amount, c)); links += link(it.key) }
            tables += Table(curTitle(c), listOf(Col(L("البند", "Line"), 3f), Col(L("المبلغ", "Amount"), 1.4f, true)), rows,
                total = listOf(t(L("= الرصيد الختامي", "= Closing balance"), true), n(w.closing, c, bold = true)), links = links)
            summary += SummaryLine(
                "${curTitle(c)}: ${money(w.opening, c)} + ${money(w.totalIn, c)} − ${money(w.totalOut, c)} = ${money(w.closing, c)} " +
                    if (w.balances) L("✓ متوازن", "✓ balances") else L("✗ غير متوازن", "✗ does not balance"),
                emptyList(), bold = true)
        }
        return Report(ReportKind.WHERE.title(), filterText(f, s), summary, tables,
            notes = listOf(L("التحويلات بين الصناديق المختارة لا تظهر لأنها لا تُخرج المال من الشركة. اضغط أي بند لرؤية حركاته.",
                "Transfers between the selected boxes cancel out and are hidden. Tap any line to see its movements.")),
            balanced = ok)
    }

    // 3 -------------------------------------------------------------- box statement
    fun box(f0: ReportFilter, s: Snapshot): Report {
        val boxId = f0.boxIds?.firstOrNull() ?: s.mainBox?.id
        val f = f0.copy(boxIds = boxId?.let { setOf(it) })
        val tables = mutableListOf<Table>()
        val summary = mutableListOf<SummaryLine>()
        for (c in curs(f)) {
            val scope = s.movements.filter { it.boxId == boxId && it.currency == c }
            var bal = scope.filter { it.createdAt < f.from }.sumOf { it.amount }
            val opening = bal
            val flows = scope.filter { inRange(it.createdAt, f) }
            val rows = mutableListOf<List<Cell>>(listOf(Cell.E, Cell.E, t(L("رصيد أول المدة", "Opening balance"), true), Cell.E, Cell.E, n(bal, c, bold = true)))
            val links = mutableListOf<String?>(null)
            flows.forEach { m ->
                bal += m.amount
                rows += listOf(t(Fmt.dateTime(m.createdAt)), t(s.voucher(m.voucherId)?.number ?: ""), t(describe(m, s)),
                    if (m.amount > 0) n(m.amount, c) else Cell.E, if (m.amount < 0) n(-m.amount, c) else Cell.E, n(bal, c))
                links += R.voucher(m.voucherId)
            }
            tables += Table(curTitle(c), listOf(Col(L("التاريخ", "Date"), 1.3f), Col(L("السند", "Voucher"), 1.1f), Col(L("البيان", "Description"), 2f),
                Col(L("داخل", "In"), 1f, true), Col(L("خارج", "Out"), 1f, true), Col(L("الرصيد", "Balance"), 1.1f, true)), rows,
                total = listOf(t(L("رصيد آخر المدة", "Closing balance"), true), Cell.E, Cell.E, n(flows.filter { it.amount > 0 }.sumOf { it.amount }, c, bold = true),
                    n(-flows.filter { it.amount < 0 }.sumOf { it.amount }, c, bold = true), n(bal, c, bold = true)), links = links)
            summary += SummaryLine(curTitle(c), listOf(n(opening, c), n(bal, c, bold = true)))
        }
        return Report(ReportKind.BOX.title() + " — " + (s.box(boxId)?.displayName() ?: ""), filterText(f, s), emptyList(), tables)
    }

    // 4 -------------------------------------------------------------- expenses
    fun expenses(f: ReportFilter, s: Snapshot): Report {
        val hasPrev = f.from != Long.MIN_VALUE && f.to != Long.MAX_VALUE
        val prevFrom = if (hasPrev) f.from - (f.to - f.from) else 0L
        fun scope(from: Long, to: Long) = s.expenses.filter {
            it.createdAt >= from && it.createdAt < to && (f.boxIds == null || it.boxId in f.boxIds) &&
                (f.employeeId == null || it.employeeId == f.employeeId) && (f.categoryId == null || it.categoryId == f.categoryId)
        }
        val cur = scope(f.from, f.to)
        val prev = if (hasPrev) scope(prevFrom, f.from) else emptyList()
        val tables = mutableListOf<Table>()
        for (c in curs(f)) {
            val cats = (cur + prev).filter { it.currency == c }.map { it.categoryId }.distinct()
            if (cats.isEmpty()) continue
            val rows = cats.map { cat ->
                val a = cur.filter { it.currency == c && it.categoryId == cat }.sumOf { it.amount }
                val b = prev.filter { it.currency == c && it.categoryId == cat }.sumOf { it.amount }
                Triple(cat, a, b)
            }.sortedByDescending { it.second }
            val ta = rows.sumOf { it.second }; val tb = rows.sumOf { it.third }
            fun pct(a: Long, b: Long) = if (b == 0L) (if (a == 0L) "0%" else "—") else {
                val p = com.khazna.app.domain.Money.divRound((a - b) * 100, b)
                (if (p > 0) "+" else "") + "$p%"
            }
            val cols = mutableListOf(Col(L("الفئة", "Category"), 2f), Col(L("الفترة الحالية", "This period"), 1.3f, true))
            if (hasPrev) cols += listOf(Col(L("الفترة السابقة", "Previous period"), 1.3f, true), Col(L("التغير", "Change"), 0.8f, true))
            tables += Table(curTitle(c), cols,
                rows.map { (cat, a, b) -> listOfNotNull(t(s.category(cat)?.name ?: L("بدون فئة", "No category")), n(a, c)) + if (hasPrev) listOf(n(b, c), t(pct(a, b))) else emptyList() },
                total = listOf(t(L("المجموع", "Total"), true), n(ta, c, bold = true)) + if (hasPrev) listOf(n(tb, c, bold = true), t(pct(ta, tb), true)) else emptyList(),
            )
        }
        return Report(ReportKind.EXPENSES.title(), filterText(f, s), tables = tables,
            notes = listOf(L("تشمل المصاريف: سندات الصرف، مشتريات العهد، والرواتب (بالإجمالي). التحويلات والصرف والسلف والعهد ليست مصاريف.",
                "Expenses include payments, float purchases and salaries (gross). Transfers, exchanges, advances and floats are not expenses.")) +
                if (hasPrev) listOf(L("الفترة السابقة: ", "Previous period: ") + Fmt.date(prevFrom) + " → " + Fmt.date(f.from - 1)) else emptyList())
    }

    // 5 -------------------------------------------------------------- advances
    fun advances(f: ReportFilter, s: Snapshot): Report {
        val all = s.parties.filter { it.partyType == PartyType.ADVANCE && it.createdAt < f.to }
        if (f.employeeId != null) {
            val e = s.employee(f.employeeId)
            val mine = all.filter { it.employeeId == f.employeeId }
            val tables = mutableListOf<Table>(); val summary = mutableListOf<SummaryLine>()
            for (c in curs(f)) {
                val l = mine.filter { it.currency == c }
                if (l.isEmpty()) continue
                tables += statement(l.filter { it.createdAt >= f.from }, l.filter { it.createdAt < f.from }.sumOf { it.amount }, c, s)
                summary += SummaryLine(L("المُعطى", "Given") + " — " + Fmt.cur(c), listOf(n(l.filter { it.kind == PartyKind.ADVANCE_GIVEN }.sumOf { it.amount }, c)))
                summary += SummaryLine(L("المسدَّد نقداً", "Repaid in cash"), listOf(n(-l.filter { it.kind == PartyKind.ADVANCE_REPAID }.sumOf { it.amount }, c)))
                summary += SummaryLine(L("المخصوم من الراتب", "Deducted from salary"), listOf(n(-l.filter { it.kind == PartyKind.ADVANCE_DEDUCTED }.sumOf { it.amount }, c)))
                summary += SummaryLine(L("المتبقي", "Remaining"), listOf(n(l.sumOf { it.amount }, c, bold = true)), bold = true)
            }
            return Report(L("كشف سلف: ", "Advance statement: ") + (e?.name ?: ""), filterText(f, s), summary, tables)
        }
        val tables = mutableListOf<Table>()
        for (c in curs(f)) {
            val emps = all.filter { it.currency == c }.mapNotNull { it.employeeId }.distinct()
            if (emps.isEmpty()) continue
            val rows = emps.map { id ->
                val l = all.filter { it.employeeId == id && it.currency == c }
                listOf(t(s.employee(id)?.name ?: ""), n(l.filter { it.kind == PartyKind.ADVANCE_GIVEN }.sumOf { it.amount }, c),
                    n(-l.filter { it.kind == PartyKind.ADVANCE_REPAID }.sumOf { it.amount }, c),
                    n(-l.filter { it.kind == PartyKind.ADVANCE_DEDUCTED }.sumOf { it.amount }, c), n(l.sumOf { it.amount }, c, bold = true))
            }
            tables += Table(curTitle(c), listOf(Col(L("الموظف", "Employee"), 1.8f), Col(L("المُعطى", "Given"), 1f, true), Col(L("مسدَّد", "Repaid"), 1f, true),
                Col(L("مخصوم", "Deducted"), 1f, true), Col(L("المتبقي", "Remaining"), 1.1f, true)), rows,
                total = listOf(t(L("المجموع", "Total"), true), Cell.E, Cell.E, Cell.E, n(all.filter { it.currency == c }.sumOf { it.amount }, c, bold = true)),
                links = emps.map { R.employee(it) })
        }
        return Report(ReportKind.ADVANCES.title(), filterText(f, s), tables = tables,
            notes = listOf(L("السلفة دين على الموظف. العهدة ليست ديناً وتظهر في تقرير العهد.", "An advance is a debt; floats are not and appear in the floats report.")))
    }

    private fun statement(entries: List<PartyEntryEntity>, opening: Long, c: Currency, s: Snapshot): Table {
        var bal = opening
        val rows = mutableListOf(listOf(Cell.E, Cell.E, t(L("رصيد أول المدة", "Opening balance"), true), Cell.E, n(bal, c, bold = true)))
        val links = mutableListOf<String?>(null)
        entries.forEach { e ->
            bal += e.amount
            val v = s.voucher(e.voucherId)
            rows += listOf(t(Fmt.date(e.createdAt)), t(v?.number ?: ""), t(partyKindLabel(e.kind) + (v?.invoiceRef?.let { " · $it" } ?: "") + (v?.description?.let { " · $it" } ?: "")),
                n(e.amount, c, signed = true), n(bal, c))
            links += R.voucher(e.voucherId)
        }
        return Table(curTitle(c), listOf(Col(L("التاريخ", "Date"), 1f), Col(L("السند", "Voucher"), 1.1f), Col(L("البيان", "Description"), 2.2f),
            Col(L("المبلغ", "Amount"), 1.1f, true), Col(L("الرصيد", "Balance"), 1.1f, true)), rows,
            total = listOf(t(L("الرصيد", "Balance"), true), Cell.E, Cell.E, Cell.E, n(bal, c, bold = true)), links = links)
    }

    // 6 -------------------------------------------------------------- floats
    fun floats(f: ReportFilter, s: Snapshot): Report {
        val list = s.floats.filter { it.status != FloatStatus.VOIDED && it.issuedAt < f.to && (it.status == FloatStatus.OPEN || (it.settledAt ?: 0) >= f.from) &&
            (f.employeeId == null || it.employeeId == f.employeeId) && (f.boxIds == null || it.boxId in f.boxIds) && (f.currency == null || it.currency == f.currency) }
        val now = System.currentTimeMillis()
        val cols = listOf(Col(L("الموظف", "Employee"), 1.5f), Col(L("التاريخ", "Date"), 1f), Col(L("المبلغ", "Amount"), 1f, true),
            Col(L("المشتريات", "Purchases"), 1f, true), Col(L("المتبقي معه", "Still with him"), 1f, true), Col(L("الحالة", "Status"), 1.2f))
        fun row(fl: com.khazna.app.data.FloatEntity): List<Cell> {
            val purchases = s.expenses.filter { e -> e.voucherId == fl.settleVoucherId }.sumOf { it.amount }
            val age = ((fl.settledAt ?: now) - fl.issuedAt) / 86_400_000L
            return listOf(t(s.employee(fl.employeeId)?.name ?: ""), t(Fmt.date(fl.issuedAt)), n(fl.amount, fl.currency), n(purchases, fl.currency),
                n(s.floatBal[fl.id] ?: 0L, fl.currency),
                t(if (fl.status == FloatStatus.OPEN) L("مفتوحة منذ ", "Open ") + Fmt.days(age) else L("سُوّيت ", "Settled ") + Fmt.date(fl.settledAt ?: 0)))
        }
        val open = list.filter { it.status == FloatStatus.OPEN }
        val settled = list.filter { it.status == FloatStatus.SETTLED }
        return Report(ReportKind.FLOATS.title(), filterText(f, s),
            summary = curs(f).map { c -> SummaryLine(L("مجموع العهد المفتوحة ", "Open floats total ") + Fmt.cur(c), listOf(n(open.filter { it.currency == c }.sumOf { s.floatBal[it.id] ?: 0L }, c, bold = true))) },
            tables = listOf(
                Table(L("مفتوحة", "Open"), cols, open.map(::row), links = open.map { R.settle(it.id) }),
                Table(L("مُسوّاة", "Settled"), cols, settled.map(::row), links = settled.map { it.settleVoucherId?.let(R::voucher) }),
            ))
    }

    // 7 -------------------------------------------------------------- customers
    fun customers(f: ReportFilter, s: Snapshot): Report {
        val entries = s.parties.filter { it.partyType == PartyType.CUSTOMER && it.createdAt < f.to }
        val ids = entries.mapNotNull { it.customerId }.distinct().sortedBy { s.customer(it)?.name }
        val cs = curs(f)
        val rows = ids.map { id -> listOf(t(s.customer(id)?.name ?: ""), t(s.customer(id)?.phone ?: "")) +
            cs.map { c -> n(entries.filter { it.customerId == id && it.currency == c }.sumOf { it.amount }, c) } }
            .filter { r -> r.drop(2).any { (it as Cell.N).minor != 0L } }
        val shownIds = ids.filter { id -> cs.any { c -> entries.filter { it.customerId == id && it.currency == c }.sumOf { it.amount } != 0L } }
        return Report(ReportKind.CUSTOMERS.title(), filterText(f, s),
            tables = listOf(Table(null, listOf(Col(L("الزبون", "Customer"), 2f), Col(L("الهاتف", "Phone"), 1.2f)) +
                cs.map { Col(if (it == Currency.USD) L("الرصيد $", "Balance $") else L("الرصيد ل.ل", "Balance LBP"), 1.3f, true) }, rows,
                total = listOf(t(L("مجموع المستحق", "Total owed"), true), Cell.E) + cs.map { c ->
                    n(ids.sumOf { id -> maxOf(0L, entries.filter { it.customerId == id && it.currency == c }.sumOf { it.amount }) }, c, bold = true) },
                links = shownIds.map { R.customer(it) })),
            notes = listOf(L("الرصيد الموجب = ما على الزبون لنا. السالب = دفعة مقدمة منه.", "Positive = customer owes us. Negative = paid in advance.")))
    }

    fun customer(f: ReportFilter, s: Snapshot): Report {
        val c0 = s.customer(f.customerId)
        val mine = s.parties.filter { it.partyType == PartyType.CUSTOMER && it.customerId == f.customerId && it.createdAt < f.to }
        val tables = curs(f).mapNotNull { c ->
            val l = mine.filter { it.currency == c }
            if (l.isEmpty()) null else statement(l.filter { it.createdAt >= f.from }, l.filter { it.createdAt < f.from }.sumOf { it.amount }, c, s)
        }
        return Report(ReportKind.CUSTOMER.title() + ": " + (c0?.name ?: ""), filterText(f, s),
            summary = curs(f).map { c -> SummaryLine(L("الرصيد ", "Balance ") + Fmt.cur(c), listOf(n(mine.filter { it.currency == c }.sumOf { it.amount }, c, bold = true)), bold = true) },
            tables = tables)
    }

    // 8 -------------------------------------------------------------- petty
    fun petty(f: ReportFilter, s: Snapshot): Report {
        val boxes = s.activeBoxes.filter { it.kind == BoxKind.PETTY && (f.boxIds == null || it.id in f.boxIds) }
        val summary = mutableListOf<SummaryLine>(); val tables = mutableListOf<Table>()
        var ok = true
        for (b in boxes) {
            val c = Currency.USD
            val scope = s.movements.filter { it.boxId == b.id && it.currency == c }
            val opening = scope.filter { it.createdAt < f.from }.sumOf { it.amount }
            val flows = scope.filter { inRange(it.createdAt, f) }
            fun k(vararg ks: MoveKind) = flows.filter { it.kind in ks }.sumOf { it.amount }
            val topups = k(MoveKind.TRANSFER_IN); val sentBack = k(MoveKind.TRANSFER_OUT)
            val exp = k(MoveKind.EXPENSE_OUT); val fl = k(MoveKind.FLOAT_OUT, MoveKind.FLOAT_RETURN_IN, MoveKind.FLOAT_EXTRA_OUT)
            val other = flows.sumOf { it.amount } - topups - sentBack - exp - fl
            val closing = scope.filter { it.createdAt < f.to }.sumOf { it.amount }
            ok = ok && opening + flows.sumOf { it.amount } == closing
            summary += SummaryLine(b.displayName(), emptyList(), bold = true)
            summary += SummaryLine(L("المبلغ الثابت", "Target"), listOf(n(b.pettyTargetUsd, c)))
            summary += SummaryLine(L("رصيد أول المدة", "Opening"), listOf(n(opening, c)))
            summary += SummaryLine(L("+ تغذية من الخزنة", "+ Top-ups"), listOf(n(topups, c)))
            if (sentBack != 0L) summary += SummaryLine(L("− تحويل خارج النثرية", "− Transferred out"), listOf(n(-sentBack, c)))
            summary += SummaryLine(L("− مصاريف", "− Expenses"), listOf(n(-exp, c)))
            summary += SummaryLine(L("− عهد (صافي)", "− Floats (net)"), listOf(n(-fl, c)))
            if (other != 0L) summary += SummaryLine(L("± أخرى (فروقات، مقبوضات...)", "± Other"), listOf(n(other, c, signed = true)))
            summary += SummaryLine(L("= رصيد آخر المدة", "= Closing"), listOf(n(closing, c, bold = true)), bold = true)
            summary += SummaryLine(L("المطلوب للتغذية", "Needed to top up"), listOf(n(Ledger.topUpSuggestion(b.pettyTargetUsd, closing), c, bold = true)), bold = true)
            tables += Table(b.displayName(), listOf(Col(L("التاريخ", "Date"), 1.2f), Col(L("السند", "Voucher"), 1.1f), Col(L("البيان", "Description"), 2.2f), Col(L("المبلغ", "Amount"), 1.1f, true)),
                flows.map { m -> listOf(t(Fmt.dateTime(m.createdAt)), t(s.voucher(m.voucherId)?.number ?: ""), t(describe(m, s)), n(m.amount, c, signed = true)) },
                links = flows.map { R.voucher(it.voucherId) })
        }
        return Report(ReportKind.PETTY.title(), filterText(f, s), summary, tables, balanced = ok)
    }

    // 9 -------------------------------------------------------------- diffs
    fun diffs(f: ReportFilter, s: Snapshot): Report {
        val adj = s.vouchers.filter { it.type == VoucherType.ADJUSTMENT && inRange(it.createdAt, f) && (f.boxIds == null || it.boxId in f.boxIds) }
        val cs = curs(f)
        fun d(vId: Long, c: Currency) = s.movementsByVoucher[vId].orEmpty().filter { it.currency == c }.sumOf { it.amount }
        val rows = adj.map { v -> listOf(t(Fmt.dateTime(v.createdAt)), t(v.number), t(s.box(v.boxId)?.displayName() ?: ""), t(v.description ?: "")) + cs.map { c -> n(d(v.id, c), c, signed = true) } }
        val summary = cs.flatMap { c ->
            val all = adj.map { d(it.id, c) }
            listOf(SummaryLine(L("مجموع العجز ", "Total shortage ") + Fmt.cur(c), listOf(n(-all.filter { it < 0 }.sum(), c))),
                SummaryLine(L("مجموع الزيادة ", "Total overage ") + Fmt.cur(c), listOf(n(all.filter { it > 0 }.sum(), c))))
        }
        return Report(ReportKind.DIFFS.title(), filterText(f, s), summary,
            listOf(Table(null, listOf(Col(L("التاريخ", "Date"), 1.3f), Col(L("السند", "Voucher"), 1.1f), Col(L("الصندوق", "Box"), 1.2f), Col(L("السبب", "Reason"), 2f)) +
                cs.map { Col(Fmt.curShort(it), 1f, true) }, rows, links = adj.map { R.voucher(it.id) })))
    }

    // 10 ------------------------------------------------------------- voids & log
    fun voids(f: ReportFilter, s: Snapshot, log: List<ActivityLogEntity>): Report {
        val voided = s.vouchers.filter { it.status == VoucherStatus.VOIDED && inRange(it.createdAt, f) }
        val t1 = Table(L("السندات الملغاة", "Voided vouchers"), listOf(Col(L("التاريخ", "Date"), 1.2f), Col(L("السند", "Voucher"), 1.1f), Col(L("النوع", "Type"), 1.3f),
            Col(L("المبلغ", "Amount"), 1.1f, true), Col(L("أُلغي بـ", "Voided by"), 1.1f), Col(L("السبب", "Reason"), 1.8f)),
            voided.map { v -> listOf(t(Fmt.dateTime(v.createdAt)), t(v.number), t(v.type.label()), n(v.amount, v.currency), t(s.voucher(v.voidedById)?.number ?: ""), t(v.voidReason ?: "")) },
            links = voided.map { R.voucher(it.id) })
        val logs = log.filter { inRange(it.at, f) }.sortedByDescending { it.at }
        val t2 = Table(L("سجل النشاط", "Activity log"), listOf(Col(L("الوقت", "Time"), 1.3f), Col(L("العملية", "Action"), 1.1f), Col(L("التفاصيل", "Details"), 3f)),
            logs.map { listOf(t(Fmt.dateTime(it.at)), t(actionLabel(it.action)), t(it.details)) })
        return Report(ReportKind.VOIDS.title(), filterText(f, s), tables = listOf(t1, t2),
            notes = listOf(L("سجل النشاط لا يمكن تعديله أو حذفه من التطبيق.", "The activity log cannot be edited or deleted from the app.")))
    }
}
