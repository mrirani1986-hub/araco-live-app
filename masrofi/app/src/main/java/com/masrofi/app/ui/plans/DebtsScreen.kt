package com.masrofi.app.ui.plans

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.masrofi.app.R
import com.masrofi.app.data.AppSettings
import com.masrofi.app.data.Debt
import com.masrofi.app.data.DebtDirection
import com.masrofi.app.data.DebtPayment
import com.masrofi.app.domain.CycleMath
import com.masrofi.app.domain.DebtStatus
import com.masrofi.app.domain.Snapshot
import com.masrofi.app.ui.MainViewModel
import com.masrofi.app.ui.components.ConfirmDialog
import com.masrofi.app.ui.components.CurrencyToggle
import com.masrofi.app.ui.components.DateChip
import com.masrofi.app.ui.components.EmptyHint
import com.masrofi.app.ui.components.NumberField
import com.masrofi.app.ui.components.SectionTitle
import com.masrofi.app.ui.components.money
import com.masrofi.app.ui.reports.HBar
import com.masrofi.app.ui.theme.positiveColor
import com.masrofi.app.util.Fmt

/** Short status line: settled, overdue, next installment / due date. */
@Composable
fun debtStatusLine(st: DebtStatus, lang: String): String? = when {
    st.settled -> stringResource(R.string.debt_settled)
    st.overdue -> stringResource(R.string.debt_overdue, Fmt.date(st.nextDue!!, lang))
    st.nextDue != null -> stringResource(R.string.debt_due_on, Fmt.date(st.nextDue, lang))
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebtsScreen(vm: MainViewModel, nav: NavController) {
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val s = snap ?: return
    val settings = s.settings
    val ctx = LocalContext.current
    val statuses = remember(s) { s.debtStatuses() }
    val open = statuses.filter { !it.settled }
    val settled = statuses.filter { it.settled }
    var editing by remember { mutableStateOf<Debt?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var paying by remember { mutableStateOf<DebtStatus?>(null) }
    var deletingPayment by remember { mutableStateOf<DebtPayment?>(null) }
    var showSettled by remember { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.debts)) },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { editing = null; showEditor = true }) { Icon(Icons.Default.Add, stringResource(R.string.add_debt)) }
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (statuses.isEmpty()) item { EmptyHint(stringResource(R.string.no_debts)) }
            if (open.isNotEmpty()) item { DebtTotals(open, settings) }
            listOf(true, false).forEach { iOwe ->
                val list = open.filter { it.debt.iOwe == iOwe }
                if (list.isNotEmpty()) {
                    item { SectionTitle(stringResource(if (iOwe) R.string.i_owe else R.string.owed_to_me), Modifier.padding(top = 4.dp)) }
                    items(list, key = { it.debt.id }) { st ->
                        DebtCard(st, s, onEdit = { editing = st.debt; showEditor = true }, onPay = { paying = st }, onDeletePayment = { deletingPayment = it })
                    }
                }
            }
            if (settled.isNotEmpty()) {
                item {
                    Row(Modifier.fillMaxWidth().clickable { showSettled = !showSettled }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle(stringResource(R.string.settled_debts) + " (${settled.size})", Modifier.weight(1f))
                        Icon(if (showSettled) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                    }
                }
                if (showSettled) items(settled, key = { it.debt.id }) { st ->
                    DebtCard(st, s, onEdit = { editing = st.debt; showEditor = true }, onPay = null, onDeletePayment = { deletingPayment = it })
                }
            }
        }
    }

    if (showEditor) {
        DebtDialog(
            existing = editing, settings = settings,
            onSave = { d, record -> vm.saveDebt(d, if (record) ctx.getString(if (d.iOwe) R.string.opening_note_owe else R.string.opening_note_owed, d.person) else null) },
            onDelete = { vm.deleteDebt(it, ctx.getString(R.string.debt_deleted), ctx.getString(R.string.undo)) },
            onDismiss = { showEditor = false },
        )
    }
    paying?.let { st ->
        PaymentDialog(st, settings, onConfirm = { amount, currency, day, record ->
            val note = ctx.getString(if (st.debt.iOwe) R.string.payment_note_owe else R.string.payment_note_owed, st.debt.person)
            vm.addDebtPayment(st.debt, amount, currency, day, record, note, ctx.getString(R.string.payment_saved))
        }, onDismiss = { paying = null })
    }
    deletingPayment?.let { p ->
        ConfirmDialog(
            stringResource(R.string.delete_payment_q), stringResource(R.string.delete_payment_text), stringResource(R.string.delete),
            onConfirm = { vm.deleteDebtPayment(p) }, onDismiss = { deletingPayment = null },
        )
    }
}

@Composable
private fun DebtTotals(open: List<DebtStatus>, settings: AppSettings) {
    val owe = open.filter { it.debt.iOwe }.sumOf { settings.toMain(it.remaining, it.debt.currency) }
    val owed = open.filter { !it.debt.iOwe }.sumOf { settings.toMain(it.remaining, it.debt.currency) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(Modifier.weight(1f), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.i_owe), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                Text(money(owe, settings.mainCurrency), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
        Card(Modifier.weight(1f), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.owed_to_me), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Text(money(owed, settings.mainCurrency), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
    }
}

@Composable
private fun DebtCard(st: DebtStatus, s: Snapshot, onEdit: () -> Unit, onPay: (() -> Unit)?, onDeletePayment: (DebtPayment) -> Unit) {
    val d = st.debt
    val lang = s.settings.language
    var expanded by remember { mutableStateOf(false) }
    val accent = if (d.iOwe) MaterialTheme.colorScheme.error else positiveColor()
    Card(Modifier.fillMaxWidth().clickable(onClick = onEdit)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text((if (d.iOwe) "🔴 " else "🟢 ") + d.person, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    if (d.note.isNotBlank()) Text(d.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(stringResource(R.string.debt_remaining), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(money(st.remaining, d.currency), fontWeight = FontWeight.Bold, color = if (st.settled) MaterialTheme.colorScheme.onSurfaceVariant else accent)
                }
            }
            HBar(st.fraction.toFloat(), if (st.settled) positiveColor() else MaterialTheme.colorScheme.primary)
            Text(
                stringResource(R.string.debt_paid_of, money(st.paid, d.currency), money(d.amount, d.currency)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (d.hasInstallments && !st.settled) Text(
                stringResource(R.string.debt_installment_info, money(d.installment!!, d.currency), d.installmentDay.toString()),
                style = MaterialTheme.typography.bodySmall,
            )
            debtStatusLine(st, lang)?.let {
                Text(
                    it, style = MaterialTheme.typography.labelLarge,
                    color = when { st.settled -> positiveColor(); st.overdue -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.onSurfaceVariant },
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onPay != null) FilledTonalButton(onClick = onPay, modifier = Modifier.weight(1f)) {
                    Text(stringResource(if (d.iOwe) R.string.pay_debt else R.string.receive_debt))
                }
                OutlinedButton(onClick = { expanded = !expanded }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.debt_history))
                    Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                }
            }
            if (expanded) {
                val pays = s.paymentsOf(d)
                if (pays.isEmpty()) Text(stringResource(R.string.debt_no_payments), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                pays.forEach { p ->
                    val (amt, cur) = s.paymentValue(p)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(Fmt.date(p.day, lang), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Text(money(amt, cur), fontWeight = FontWeight.SemiBold)
                        IconButton(onClick = { onDeletePayment(p) }) { Icon(Icons.Default.Close, stringResource(R.string.delete)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PaymentDialog(st: DebtStatus, settings: AppSettings, onConfirm: (Double, String, Long, Boolean) -> Unit, onDismiss: () -> Unit) {
    val d = st.debt
    val suggested = (if (st.dueThisCycle > 0) st.dueThisCycle else if (d.hasInstallments) minOf(d.installment!!, st.remaining) else st.remaining)
    var amount by remember { mutableStateOf(Fmt.number(suggested, d.currency).replace(",", "")) }
    var currency by remember { mutableStateOf(d.currency) }
    var day by remember { mutableLongStateOf(CycleMath.today()) }
    var record by remember { mutableStateOf(true) }
    val value = Fmt.parse(amount)
    val tooMuch = value != null && settings.convert(value, currency, d.currency) > st.remaining + 0.005 + (if (d.currency == com.masrofi.app.data.Currency.LBP) 1.0 else 0.0)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (d.iOwe) R.string.pay_debt_title else R.string.receive_debt_title, d.person)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(amount, { amount = it }, stringResource(R.string.amount), Modifier.fillMaxWidth())
                if (tooMuch) Text(stringResource(R.string.payment_too_much, money(st.remaining, d.currency)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                CurrencyToggle(currency, { currency = it }, Modifier.fillMaxWidth())
                DateChip(day, settings.language) { day = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.record_payment))
                        Text(
                            stringResource(if (d.iOwe) R.string.record_payment_owe_hint else R.string.record_payment_owed_hint),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(record, { record = it })
                }
            }
        },
        confirmButton = {
            TextButton(enabled = value != null && value > 0 && !tooMuch, onClick = { onConfirm(value!!, currency, day, record); onDismiss() }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun DebtDialog(existing: Debt?, settings: AppSettings, onSave: (Debt, Boolean) -> Unit, onDelete: (Debt) -> Unit, onDismiss: () -> Unit) {
    var direction by remember { mutableStateOf(existing?.direction ?: DebtDirection.I_OWE) }
    var person by remember { mutableStateOf(existing?.person ?: "") }
    var amount by remember { mutableStateOf(existing?.let { Fmt.number(it.amount, it.currency).replace(",", "") } ?: "") }
    var currency by remember { mutableStateOf(existing?.currency ?: settings.mainCurrency) }
    var start by remember { mutableLongStateOf(existing?.startDay ?: CycleMath.today()) }
    var due by remember { mutableStateOf(existing?.dueDate) }
    var installments by remember { mutableStateOf(existing?.hasInstallments ?: false) }
    var instAmount by remember { mutableStateOf(existing?.installment?.let { Fmt.number(it, existing.currency).replace(",", "") } ?: "") }
    var instDay by remember { mutableStateOf((existing?.installmentDay ?: settings.payday).toString()) }
    var reminders by remember { mutableStateOf(existing?.reminders ?: true) }
    var note by remember { mutableStateOf(existing?.note ?: "") }
    var record by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val value = Fmt.parse(amount)
    val inst = Fmt.parse(instAmount)
    val dom = instDay.toIntOrNull()?.takeIf { it in 1..31 }
    val valid = person.isNotBlank() && value != null && value > 0 && (!installments || (inst != null && inst > 0 && dom != null))
    val iOwe = direction == DebtDirection.I_OWE
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (existing == null) R.string.add_debt else R.string.edit_debt)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(iOwe, { direction = DebtDirection.I_OWE }, label = { Text(stringResource(R.string.i_owe_long)) })
                    FilterChip(!iOwe, { direction = DebtDirection.OWED_TO_ME }, label = { Text(stringResource(R.string.owed_to_me_long)) })
                }
                OutlinedTextField(person, { person = it }, label = { Text(stringResource(R.string.debt_person)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                NumberField(amount, { amount = it }, stringResource(R.string.debt_amount), Modifier.fillMaxWidth())
                CurrencyToggle(currency, { currency = it }, Modifier.fillMaxWidth())
                Text(stringResource(R.string.debt_start), style = MaterialTheme.typography.labelLarge)
                DateChip(start, settings.language) { start = it }
                Text(stringResource(R.string.debt_due), style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val dd = due
                    if (dd == null) OutlinedButton(onClick = { due = CycleMath.today() + 30 }) { Text(stringResource(R.string.set_deadline)) }
                    else {
                        DateChip(dd, settings.language) { due = it }
                        TextButton(onClick = { due = null }) { Text(stringResource(R.string.no_deadline)) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.monthly_installments), Modifier.weight(1f))
                    Switch(installments, { installments = it })
                }
                if (installments) {
                    NumberField(instAmount, { instAmount = it }, stringResource(R.string.installment_amount), Modifier.fillMaxWidth())
                    NumberField(instDay, { instDay = it.filter(Char::isDigit).take(2) }, stringResource(R.string.installment_day), Modifier.fillMaxWidth(), decimal = false)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.debt_reminders), Modifier.weight(1f))
                    Switch(reminders, { reminders = it })
                }
                OutlinedTextField(note, { note = it }, label = { Text(stringResource(R.string.debt_note_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (existing == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(if (iOwe) R.string.record_opening_owe else R.string.record_opening_owed))
                            Text(stringResource(R.string.record_opening_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(record, { record = it })
                    }
                } else {
                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                val base = existing ?: Debt(person = "", direction = direction, amount = 0.0, currency = currency, startDay = start)
                onSave(
                    base.copy(
                        person = person.trim(), direction = direction, amount = value!!, currency = currency, startDay = start, dueDate = due,
                        installment = if (installments) inst else null, installmentDay = if (installments) dom else null,
                        reminders = reminders, note = note.trim(),
                    ),
                    record,
                )
                onDismiss()
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
    if (confirmDelete && existing != null) {
        ConfirmDialog(
            stringResource(R.string.delete_debt_q), stringResource(R.string.delete_debt_text), stringResource(R.string.delete),
            onConfirm = { onDelete(existing); onDismiss() }, onDismiss = { confirmDelete = false },
        )
    }
}
