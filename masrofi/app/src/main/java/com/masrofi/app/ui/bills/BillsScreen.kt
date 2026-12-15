package com.masrofi.app.ui.bills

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import com.masrofi.app.R
import com.masrofi.app.data.AppSettings
import com.masrofi.app.data.Bill
import com.masrofi.app.data.Category
import com.masrofi.app.domain.CycleMath
import com.masrofi.app.ui.MainViewModel
import com.masrofi.app.ui.components.CategoryBadge
import com.masrofi.app.ui.components.ConfirmDialog
import com.masrofi.app.ui.components.CurrencyToggle
import com.masrofi.app.ui.components.Dropdown
import com.masrofi.app.ui.components.EmptyHint
import com.masrofi.app.ui.components.NumberField
import com.masrofi.app.ui.components.DateChip
import com.masrofi.app.ui.components.SectionTitle
import com.masrofi.app.domain.CycleRange
import com.masrofi.app.domain.Snapshot
import java.time.LocalDate
import androidx.compose.material.icons.filled.Event
import com.masrofi.app.ui.components.SwipeRow
import com.masrofi.app.ui.components.categoryName
import com.masrofi.app.ui.components.money
import com.masrofi.app.ui.theme.positiveColor
import com.masrofi.app.util.Fmt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BillsScreen(vm: MainViewModel) {
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val s = snap ?: return
    val range = s.current ?: return
    val settings = s.settings
    val ctx = LocalContext.current
    val today = CycleMath.today()
    val sum = remember(s) { s.summary(range) }

    var editing by remember { mutableStateOf<Bill?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var undoPaymentOf by remember { mutableLongStateOf(0L) }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = { TopAppBar(title = { Text(stringResource(R.string.fixed_bills)) }) },
        floatingActionButton = {
            FloatingActionButton(onClick = { editing = null; showEditor = true }) { Icon(Icons.Default.Add, stringResource(R.string.add_bill)) }
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                Card(Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.unpaid_total), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(money(sum.unpaidTotal, settings.mainCurrency), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(stringResource(R.string.after_bills), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                            Text(
                                money(sum.afterBills, settings.mainCurrency), fontWeight = FontWeight.SemiBold,
                                color = if (sum.afterBills < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
            // Bills split into: this cycle, upcoming one-time bills, and one-time bills paid in earlier cycles.
            val upcoming = s.upcomingBills()
            val paidEarlier = s.bills.filter { b ->
                !b.isRecurring && s.paymentOf(b, range.cycle.id)?.let { it.cycleId != range.cycle.id } == true
            }
            val thisCycle = s.bills.filter { it !in upcoming && it !in paidEarlier }
                .sortedWith(compareBy<Bill> { !it.active }.thenBy { s.dueDate(it, range) })

            if (s.bills.isEmpty()) item { EmptyHint(stringResource(R.string.no_bills)) }
            if (thisCycle.isNotEmpty()) item { SectionTitle(stringResource(R.string.bills_this_cycle)) }
            items(thisCycle, key = { it.id }) { b ->
                BillRow(b, s, range, today, vm, onEdit = { editing = b; showEditor = true }, onUnpay = { undoPaymentOf = it })
            }
            if (upcoming.isNotEmpty() || s.bills.any { it.isRecurring && it.active }) item {
                Card(Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Event, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.next_cycle_bills), fontWeight = FontWeight.SemiBold)
                            Text(stringResource(R.string.next_cycle_bills_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(money(s.nextCycleBillsTotal(), settings.mainCurrency), fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (upcoming.isNotEmpty()) item { SectionTitle(stringResource(R.string.upcoming_bills)) }
            items(upcoming, key = { it.id }) { b ->
                BillRow(b, s, range, today, vm, onEdit = { editing = b; showEditor = true }, onUnpay = { undoPaymentOf = it })
            }
            if (paidEarlier.isNotEmpty()) item { SectionTitle(stringResource(R.string.paid_earlier)) }
            items(paidEarlier, key = { it.id }) { b ->
                BillRow(b, s, range, today, vm, onEdit = { editing = b; showEditor = true }, onUnpay = { undoPaymentOf = it })
            }
        }
    }

    if (showEditor) {
        val initialDue = editing?.let { s.dueDate(it, range).toEpochDay() } ?: today
        BillDialog(editing, initialDue, s.categories, settings, onSave = { vm.saveBill(it) }, onDismiss = { showEditor = false })
    }
    if (undoPaymentOf != 0L) {
        ConfirmDialog(
            title = stringResource(R.string.unpay_q), text = stringResource(R.string.unpay_text), confirm = stringResource(R.string.unpay),
            onConfirm = { vm.unpayBill(undoPaymentOf) }, onDismiss = { undoPaymentOf = 0L },
        )
    }
}

@Composable
private fun BillRow(
    b: Bill, s: Snapshot, range: CycleRange, today: Long, vm: MainViewModel,
    onEdit: () -> Unit, onUnpay: (Long) -> Unit,
) {
    val ctx = LocalContext.current
    val lang = s.settings.language
    val payment = s.paymentOf(b, range.cycle.id)
    val due = s.dueDate(b, range).toEpochDay()
    SwipeRow(
        onEdit = onEdit,
        onDelete = { vm.deleteBill(b, ctx.getString(R.string.bill_deleted), ctx.getString(R.string.undo)) },
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onEdit).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CategoryBadge(s.category(b.categoryId))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(b.name, fontWeight = FontWeight.SemiBold)
                Text(money(b.amount, b.currency), style = MaterialTheme.typography.bodyMedium)
                val overdue = payment == null && due < today && b.active
                val repeat = stringResource(if (b.isRecurring) R.string.monthly else R.string.one_time)
                Text(
                    if (!b.active) stringResource(R.string.bill_inactive)
                    else stringResource(R.string.due_on, Fmt.date(due, lang)) + " · " + repeat,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when {
                payment != null -> AssistChip(
                    onClick = { onUnpay(payment.expenseId) },
                    label = { Text(stringResource(R.string.paid)) },
                    leadingIcon = { Icon(Icons.Default.Check, null, tint = positiveColor()) },
                    colors = AssistChipDefaults.assistChipColors(labelColor = positiveColor()),
                )
                b.active -> Button(onClick = { vm.payBill(b, range.cycle.id) }, modifier = Modifier.height(44.dp)) {
                    Text(stringResource(R.string.mark_paid))
                }
            }
        }
    }
}

@Composable
private fun BillDialog(existing: Bill?, initialDue: Long, categories: List<Category>, settings: AppSettings, onSave: (Bill) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var amount by remember { mutableStateOf(existing?.let { Fmt.number(it.amount, it.currency).replace(",", "") } ?: "") }
    var currency by remember { mutableStateOf(existing?.currency ?: settings.mainCurrency) }
    var category by remember { mutableStateOf(categories.firstOrNull { it.id == existing?.categoryId } ?: categories.firstOrNull { it.key == "electricity" } ?: categories.first()) }
    var dueDay by remember { mutableLongStateOf(initialDue) }
    var recurring by remember { mutableStateOf(existing?.isRecurring ?: true) }
    var active by remember { mutableStateOf(existing?.active ?: true) }
    val value = Fmt.parse(amount)
    val valid = name.isNotBlank() && value != null && value > 0
    val dayOfMonth = LocalDate.ofEpochDay(dueDay).dayOfMonth
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (existing == null) R.string.add_bill else R.string.edit_bill)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.bill_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                NumberField(amount, { amount = it }, stringResource(R.string.amount), Modifier.fillMaxWidth())
                CurrencyToggle(currency, { currency = it }, Modifier.fillMaxWidth())
                Dropdown(
                    label = stringResource(R.string.category), options = categories, selected = category,
                    display = { "${it.emoji}  ${categoryName(it)}" }, onSelect = { category = it },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.due_date), style = MaterialTheme.typography.labelLarge)
                DateChip(dueDay, settings.language) { dueDay = it }
                Row(Modifier.fillMaxWidth().clickable { recurring = !recurring }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.repeats_monthly))
                        Text(
                            if (recurring) stringResource(R.string.repeats_monthly_on, dayOfMonth) else stringResource(R.string.one_time_hint),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(recurring, { recurring = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.bill_active), Modifier.weight(1f))
                    Switch(active, { active = it })
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                val b = (existing ?: Bill(name = "", amount = 0.0, currency = currency, categoryId = category.id, dueDay = 1))
                    .copy(
                        name = name.trim(), amount = value!!, currency = currency, categoryId = category.id,
                        dueDay = dayOfMonth, dueDate = if (recurring) null else dueDay, active = active,
                    )
                onSave(b); onDismiss()
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
