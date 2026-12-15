package com.masrofi.app.ui.plans

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.masrofi.app.data.RecurringIncome
import com.masrofi.app.ui.MainViewModel
import com.masrofi.app.ui.components.ConfirmDialog
import com.masrofi.app.ui.components.CurrencyToggle
import com.masrofi.app.ui.components.EmptyHint
import com.masrofi.app.ui.components.NumberField
import com.masrofi.app.ui.components.money
import com.masrofi.app.ui.theme.positiveColor
import com.masrofi.app.util.Fmt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecurringIncomeScreen(vm: MainViewModel, nav: NavController) {
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val s = snap ?: return
    val range = s.current
    val settings = s.settings
    val ctx = LocalContext.current
    var editing by remember { mutableStateOf<RecurringIncome?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.recurring_income)) },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { editing = null; showEditor = true }) { Icon(Icons.Default.Add, stringResource(R.string.add_recurring_income)) }
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (s.recurringIncomes.isEmpty()) item { EmptyHint(stringResource(R.string.no_recurring_income)) }
            items(s.recurringIncomes, key = { it.id }) { ri ->
                val received = range?.let { s.receivedIn(ri, it) }
                val expected = range?.let { s.expectedDate(ri, it).toEpochDay() }
                Card(Modifier.fillMaxWidth().clickable { editing = ri; showEditor = true }) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("🔁 " + ri.name, fontWeight = FontWeight.SemiBold)
                            val sub = listOfNotNull(
                                stringResource(R.string.monthly_on_day, ri.dayOfMonth),
                                if (!ri.active) stringResource(R.string.paused) else if (ri.autoAdd) stringResource(R.string.auto_added) else null,
                            ).joinToString(" · ")
                            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (ri.active && range != null) {
                                Text(
                                    if (received != null) stringResource(R.string.received_on, Fmt.shortDate(received.day, settings.language))
                                    else stringResource(R.string.expected_on, Fmt.shortDate(expected!!, settings.language)),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (received != null) positiveColor() else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("+" + money(ri.amount, ri.currency), fontWeight = FontWeight.Bold, color = positiveColor())
                            if (ri.active && range != null) {
                                if (received != null) Icon(Icons.Default.CheckCircle, null, tint = positiveColor())
                                else FilledTonalButton(onClick = {
                                    vm.receiveRecurring(ri, ctx.getString(R.string.income_received_msg, Fmt.money(ri.amount, ri.currency, ctx.getString(R.string.lbp_symbol))))
                                }) { Text(stringResource(R.string.received)) }
                            }
                        }
                    }
                }
            }
        }
    }
    if (showEditor) {
        RecurringIncomeDialog(
            existing = editing, settings = settings,
            onSave = { vm.saveRecurring(it) }, onDelete = { vm.deleteRecurring(it) }, onDismiss = { showEditor = false },
        )
    }
}

@Composable
private fun RecurringIncomeDialog(
    existing: RecurringIncome?, settings: AppSettings,
    onSave: (RecurringIncome) -> Unit, onDelete: (RecurringIncome) -> Unit, onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var amount by remember { mutableStateOf(existing?.let { Fmt.number(it.amount, it.currency).replace(",", "") } ?: "") }
    var currency by remember { mutableStateOf(existing?.currency ?: settings.mainCurrency) }
    var day by remember { mutableStateOf((existing?.dayOfMonth ?: settings.payday).toString()) }
    var autoAdd by remember { mutableStateOf(existing?.autoAdd ?: true) }
    var active by remember { mutableStateOf(existing?.active ?: true) }
    var confirmDelete by remember { mutableStateOf(false) }
    val value = Fmt.parse(amount)
    val dom = day.toIntOrNull()?.takeIf { it in 1..31 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (existing == null) R.string.add_recurring_income else R.string.edit_recurring_income)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.income_name_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                NumberField(amount, { amount = it }, stringResource(R.string.amount), Modifier.fillMaxWidth())
                CurrencyToggle(currency, { currency = it }, Modifier.fillMaxWidth())
                NumberField(day, { day = it.filter(Char::isDigit).take(2) }, stringResource(R.string.day_of_month), Modifier.fillMaxWidth(), decimal = false)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.auto_add))
                        Text(stringResource(R.string.auto_add_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(autoAdd, { autoAdd = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.income_active), Modifier.weight(1f))
                    Switch(active, { active = it })
                }
                if (existing != null) {
                    TextButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && value != null && value > 0 && dom != null, onClick = {
                val base = existing ?: RecurringIncome(name = "", amount = 0.0, currency = currency, dayOfMonth = 1)
                onSave(base.copy(name = name.trim(), amount = value!!, currency = currency, dayOfMonth = dom!!, autoAdd = autoAdd, active = active))
                onDismiss()
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
    if (confirmDelete && existing != null) {
        ConfirmDialog(
            stringResource(R.string.delete_recurring_q), stringResource(R.string.delete_recurring_text), stringResource(R.string.delete),
            onConfirm = { onDelete(existing); onDismiss() }, onDismiss = { confirmDelete = false },
        )
    }
}
