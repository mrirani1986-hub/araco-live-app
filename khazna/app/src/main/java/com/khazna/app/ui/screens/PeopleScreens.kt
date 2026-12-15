package com.khazna.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.khazna.app.data.FloatStatus
import com.khazna.app.data.PartyKind
import com.khazna.app.data.PartyType
import com.khazna.app.domain.Currency
import com.khazna.app.domain.Money
import com.khazna.app.domain.Pair2
import com.khazna.app.ui.*
import com.khazna.app.ui.components.*

@Composable
fun PersonDialog(
    title: String, onDismiss: () -> Unit, withOpening: Boolean, withLimit: Boolean,
    initialName: String = "", initialPhone: String = "", initialLimitUsd: Long = 0, initialLimitLbp: Long = 0,
    onSave: (name: String, phone: String, a: Long, b: Long) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var phone by remember { mutableStateOf(initialPhone) }
    var usd by remember { mutableStateOf(if (initialLimitUsd > 0) Money.number(initialLimitUsd, Currency.USD).replace(",", "") else "") }
    var lbp by remember { mutableStateOf(if (initialLimitLbp > 0) initialLimitLbp.toString() else "") }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(tr("الاسم", "Name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(phone, { phone = it }, label = { Text(tr("الهاتف", "Phone")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())
                if (withOpening) Text(tr("الرصيد الافتتاحي (ما عليه لنا)", "Opening balance (what they owe)"), style = MaterialTheme.typography.labelLarge)
                if (withLimit) Text(tr("حد السلفة (اتركه فارغاً بلا حد)", "Advance limit (empty = none)"), style = MaterialTheme.typography.labelLarge)
                if (withOpening || withLimit) {
                    AmountField(usd, { usd = it }, Currency.USD, tr("بالدولار", "USD"))
                    AmountField(lbp, { lbp = it }, Currency.LBP, tr("بالليرة", "LBP"))
                }
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = {
            onSave(name, phone, Money.parse(usd, Currency.USD) ?: 0L, Money.parse(lbp, Currency.LBP) ?: 0L)
        }) { Text(tr("حفظ", "Save")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } },
    )
}

@Composable
private fun PairCell(p: Pair2, colored: Boolean = false) {
    Column(horizontalAlignment = Alignment.End) {
        if (p.usd != 0L || p.lbp == 0L) MoneyText(p.usd, Currency.USD, colored = colored)
        if (p.lbp != 0L) MoneyText(p.lbp, Currency.LBP, style = MaterialTheme.typography.bodyMedium, colored = colored)
    }
}

@Composable
fun CustomersScreen() {
    val nav = LocalNav.current
    val vm = mainVM()
    var add by remember { mutableStateOf(false) }
    var q by remember { mutableStateOf("") }
    ListScreen(tr("الزبائن", "Customers"), fab = {
        ExtendedFloatingActionButton(onClick = { add = true }, icon = { Icon(Icons.Filled.PersonAdd, null) }, text = { Text(tr("زبون جديد", "New customer")) })
    }) { s ->
        item {
            SectionCard {
                LabeledRow(tr("مجموع الديون على الزبائن", "Total owed by customers")) { PairCell(s.owedByCustomers) }
            }
        }
        item { OutlinedTextField(q, { q = it }, leadingIcon = { Icon(Icons.Filled.Search, null) }, singleLine = true,
            placeholder = { Text(tr("ابحث بالاسم أو الهاتف", "Search name or phone")) }, modifier = Modifier.fillMaxWidth()) }
        val list = s.customers.filter { q.isBlank() || it.name.contains(q, true) || (it.phone?.contains(q) == true) }
        if (list.isEmpty()) item { EmptyState(Icons.Filled.Groups, tr("لا زبائن بعد", "No customers yet"), tr("أضف زبوناً ليتابع التطبيق ما عليه.", "Add a customer so the app tracks what they owe.")) }
        items(list, key = { it.id }) { c ->
            ListItem(
                headlineContent = { Text(c.name) },
                supportingContent = { c.phone?.let { Text(it) } },
                trailingContent = { PairCell(s.customerBal[c.id] ?: Pair2.ZERO) },
                modifier = Modifier.clickable { nav.navigate(R.customer(c.id)) },
            )
        }
    }
    if (add) PersonDialog(tr("زبون جديد", "New customer"), { add = false }, withOpening = true, withLimit = false) { n, p, u, l ->
        vm.run({ id: Long -> add = false; nav.navigate(R.customer(id)) }) { addCustomer(n, p, u, l) }
    }
}

@Composable
fun CustomerScreen(id: Long) {
    val nav = LocalNav.current
    val vm = mainVM()
    var edit by remember { mutableStateOf(false) }
    val s0 = snapshotOrNull()
    ListScreen(s0?.customer(id)?.name ?: "", actions = {
        IconButton(onClick = { edit = true }) { Icon(Icons.Filled.Edit, tr("تعديل", "Edit")) }
        IconButton(onClick = { nav.navigate(R.report("customer", "customer=$id")) }) { Icon(Icons.Filled.Description, tr("كشف حساب", "Statement")) }
    }) { s ->
        val c = s.customer(id) ?: return@ListScreen
        val bal = s.customerBal[id] ?: Pair2.ZERO
        item {
            SectionCard {
                Text(tr("الرصيد (ما عليه لنا)", "Balance (owed to us)"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                MoneyText(bal.usd, Currency.USD, style = MaterialTheme.typography.displaySmall)
                MoneyText(bal.lbp, Currency.LBP, style = MaterialTheme.typography.titleLarge)
                c.phone?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { nav.navigate(R.op("receipt", person = id)) }, Modifier.weight(1f).heightIn(min = 52.dp)) { Text(tr("قبض", "Receive")) }
                    OutlinedButton(onClick = { nav.navigate(R.op("due", person = id)) }, Modifier.weight(1f).heightIn(min = 52.dp)) { Text(tr("إضافة مستحق", "Add due")) }
                }
            }
        }
        item { Text(tr("كشف الحساب", "Statement"), style = MaterialTheme.typography.titleMedium) }
        statementItems(s, s.parties.filter { it.partyType == PartyType.CUSTOMER && it.customerId == id })
    }
    val c = s0?.customer(id)
    if (edit && c != null) PersonDialog(tr("تعديل الزبون", "Edit customer"), { edit = false }, false, false, c.name, c.phone.orEmpty()) { n, p, _, _ ->
        vm.run({ _: Unit -> edit = false }) { updateCustomer(c.copy(name = n.trim(), phone = p.trim().ifBlank { null })) }
    }
}

/** Running-balance statement rows for a list of party entries (one running balance per currency). */
fun androidx.compose.foundation.lazy.LazyListScope.statementItems(s: Snapshot, entries: List<com.khazna.app.data.PartyEntryEntity>) {
    if (entries.isEmpty()) { item { EmptyState(Icons.Filled.ReceiptLong, Lang.t("لا قيود بعد", "No entries yet")) }; return }
    val running = HashMap<Currency, Long>()
    val rows = entries.map { e -> running[e.currency] = (running[e.currency] ?: 0L) + e.amount; e to running[e.currency]!! }.reversed()
    items(rows, key = { it.first.id }) { (e, run) ->
        val nav = LocalNav.current
        val v = s.voucher(e.voucherId)
        Row(Modifier.fillMaxWidth().clickable { nav.navigate(R.voucher(e.voucherId)) }.heightIn(min = 60.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(partyKindLabel(e.kind) + (v?.invoiceRef?.let { " · $it" } ?: ""), style = MaterialTheme.typography.titleSmall)
                Text("${v?.number ?: ""} · ${Fmt.date(e.createdAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(horizontalAlignment = Alignment.End) {
                MoneyText(e.amount, e.currency, signed = true, style = MaterialTheme.typography.titleSmall)
                Text(tr("الرصيد ", "Bal ") + Fmt.money(run, e.currency), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

fun partyKindLabel(k: PartyKind) = when (k) {
    PartyKind.OPENING -> Lang.t("رصيد افتتاحي", "Opening balance")
    PartyKind.DUE -> Lang.t("مبلغ مستحق", "Amount due")
    PartyKind.PAYMENT -> Lang.t("دفعة", "Payment")
    PartyKind.ADVANCE_GIVEN -> Lang.t("سلفة", "Advance")
    PartyKind.ADVANCE_REPAID -> Lang.t("سداد نقدي", "Repaid in cash")
    PartyKind.ADVANCE_DEDUCTED -> Lang.t("خصم من الراتب", "Deducted from salary")
    PartyKind.FLOAT_GIVEN -> Lang.t("عهدة مُسلّمة", "Float given")
    PartyKind.FLOAT_PURCHASES -> Lang.t("مشتريات العهدة", "Float purchases")
    PartyKind.FLOAT_RETURNED -> Lang.t("مُعاد إلى الصندوق", "Returned to box")
    PartyKind.FLOAT_EXTRA_PAID -> Lang.t("فرق مدفوع للموظف", "Extra paid to employee")
}

@Composable
fun EmployeesScreen() {
    val nav = LocalNav.current
    val vm = mainVM()
    var add by remember { mutableStateOf(false) }
    ListScreen(tr("الموظفون", "Employees"), fab = {
        ExtendedFloatingActionButton(onClick = { add = true }, icon = { Icon(Icons.Filled.PersonAdd, null) }, text = { Text(tr("موظف جديد", "New employee")) })
    }) { s ->
        item {
            SectionCard {
                LabeledRow(tr("سلف متبقية", "Outstanding advances"), onClick = { nav.navigate(R.report("advances")) }) { PairCell(s.advancesTotal) }
                LabeledRow(tr("عهد مفتوحة", "Open floats"), onClick = { nav.navigate(R.FLOATS) }) { PairCell(s.floatsTotal) }
            }
        }
        if (s.employees.isEmpty()) item { EmptyState(Icons.Filled.Badge, tr("لا موظفين بعد", "No employees yet"), tr("أضف الموظفين لتسجيل السلف والعهد.", "Add employees to record advances and floats.")) }
        items(s.employees, key = { it.id }) { e ->
            ListItem(
                headlineContent = { Text(e.name) },
                supportingContent = {
                    val f = s.floatBalByEmployee[e.id] ?: Pair2.ZERO
                    if (f.usd != 0L || f.lbp != 0L) Text(tr("عهدة: ", "Float: ") + Fmt.money(if (f.usd != 0L) f.usd else f.lbp, if (f.usd != 0L) Currency.USD else Currency.LBP))
                },
                trailingContent = { PairCell(s.advanceBal[e.id] ?: Pair2.ZERO) },
                modifier = Modifier.clickable { nav.navigate(R.employee(e.id)) },
            )
        }
    }
    if (add) PersonDialog(tr("موظف جديد", "New employee"), { add = false }, withOpening = false, withLimit = true) { n, p, u, l ->
        vm.run({ id: Long -> add = false; nav.navigate(R.employee(id)) }) { addEmployee(n, p, u, l) }
    }
}

@Composable
fun EmployeeScreen(id: Long) {
    val nav = LocalNav.current
    val vm = mainVM()
    var edit by remember { mutableStateOf(false) }
    val s0 = snapshotOrNull()
    ListScreen(s0?.employee(id)?.name ?: "", actions = {
        IconButton(onClick = { edit = true }) { Icon(Icons.Filled.Edit, tr("تعديل", "Edit")) }
        IconButton(onClick = { nav.navigate(R.report("advances", "employee=$id")) }) { Icon(Icons.Filled.Description, tr("كشف", "Statement")) }
    }) { s ->
        val e = s.employee(id) ?: return@ListScreen
        val adv = s.parties.filter { it.partyType == PartyType.ADVANCE && it.employeeId == id }
        item {
            SectionCard(tr("السلف", "Advances")) {
                for (c in Currency.entries) {
                    val l = adv.filter { it.currency == c }
                    if (l.isEmpty() && c == Currency.LBP) continue
                    val given = l.filter { it.kind == PartyKind.ADVANCE_GIVEN }.sumOf { it.amount }
                    val repaid = -l.filter { it.kind == PartyKind.ADVANCE_REPAID }.sumOf { it.amount }
                    val deducted = -l.filter { it.kind == PartyKind.ADVANCE_DEDUCTED }.sumOf { it.amount }
                    LabeledRow(tr("المُعطى", "Given")) { MoneyText(given, c) }
                    LabeledRow(tr("المسدَّد نقداً", "Repaid in cash")) { MoneyText(repaid, c) }
                    LabeledRow(tr("المخصوم من الراتب", "Deducted from salary")) { MoneyText(deducted, c) }
                    LabeledRow(tr("المتبقي", "Remaining")) { MoneyText(given - repaid - deducted, c, style = MaterialTheme.typography.titleLarge) }
                    val lim = if (c == Currency.USD) e.advanceLimitUsd else e.advanceLimitLbp
                    if (lim > 0) LabeledRow(tr("الحد", "Limit")) { MoneyText(lim, c) }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { nav.navigate(R.op("advance", person = id)) }, Modifier.weight(1f).heightIn(min = 52.dp)) { Text(tr("سلفة", "Advance")) }
                    OutlinedButton(onClick = { nav.navigate(R.op("repay", person = id)) }, Modifier.weight(1f).heightIn(min = 52.dp)) { Text(tr("سداد", "Repay")) }
                    OutlinedButton(onClick = { nav.navigate(R.op("deduct", person = id)) }, Modifier.weight(1f).heightIn(min = 52.dp)) { Text(tr("خصم", "Deduct")) }
                }
                TextButton(onClick = { nav.navigate(R.op("salary", person = id)) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("دفع راتب مع خصم السلفة", "Pay salary with deduction")) }
            }
        }
        val floats = s.floats.filter { it.employeeId == id && it.status != FloatStatus.VOIDED }
        item {
            SectionCard(tr("العهد", "Work floats"), trailing = { TextButton(onClick = { nav.navigate(R.op("float", person = id)) }) { Text(tr("عهدة جديدة", "New float")) } }) {
                if (floats.isEmpty()) Text(tr("لا عهد.", "No floats."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                floats.forEach { f -> FloatRow(s, f) }
            }
        }
        item { Text(tr("حركة السلف", "Advance entries"), style = MaterialTheme.typography.titleMedium) }
        statementItems(s, adv)
    }
    val e = s0?.employee(id)
    if (edit && e != null) PersonDialog(tr("تعديل الموظف", "Edit employee"), { edit = false }, false, true, e.name, e.phone.orEmpty(), e.advanceLimitUsd, e.advanceLimitLbp) { n, p, u, l ->
        vm.run({ _: Unit -> edit = false }) { updateEmployee(e.copy(name = n.trim(), phone = p.trim().ifBlank { null }, advanceLimitUsd = u, advanceLimitLbp = l)) }
    }
}

@Composable
fun FloatRow(s: Snapshot, f: com.khazna.app.data.FloatEntity) {
    val nav = LocalNav.current
    val open = f.status == FloatStatus.OPEN
    val age = ((f.settledAt ?: System.currentTimeMillis()) - f.issuedAt) / 86_400_000L
    Row(Modifier.fillMaxWidth().clickable { if (open) nav.navigate(R.settle(f.id)) else f.settleVoucherId?.let { nav.navigate(R.voucher(it)) } }
        .heightIn(min = 60.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text((s.employee(f.employeeId)?.name ?: "") + (f.description?.let { " · $it" } ?: ""), style = MaterialTheme.typography.titleSmall)
            Text(Fmt.date(f.issuedAt) + " · " + Fmt.days(age), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(horizontalAlignment = Alignment.End) {
            MoneyText(if (open) s.floatBal[f.id] ?: f.amount else f.amount, f.currency)
            StatusPill(if (open) tr("مفتوحة — تسوية", "Open — settle") else tr("مُسوّاة", "Settled"),
                if (open) (if (age > s.settings.floatAlertDays) false else null) else true)
        }
    }
}

@Composable
fun FloatsScreen() {
    val nav = LocalNav.current
    ListScreen(tr("العهد", "Work floats"), fab = {
        ExtendedFloatingActionButton(onClick = { nav.navigate(R.op("float")) }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text(tr("عهدة جديدة", "New float")) })
    }) { s ->
        val open = s.floats.filter { it.status == FloatStatus.OPEN }
        val settled = s.floats.filter { it.status == FloatStatus.SETTLED }
        item { Text(tr("مفتوحة", "Open"), style = MaterialTheme.typography.titleMedium) }
        if (open.isEmpty()) item { Text(tr("لا عهد مفتوحة.", "No open floats."), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(open, key = { it.id }) { FloatRow(s, it) }
        item { Text(tr("مُسوّاة", "Settled"), style = MaterialTheme.typography.titleMedium) }
        items(settled.take(50), key = { "s${it.id}" }) { FloatRow(s, it) }
    }
}
