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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import com.masrofi.app.data.SavingsGoal
import com.masrofi.app.domain.CycleMath
import com.masrofi.app.domain.GoalStatus
import com.masrofi.app.ui.MainViewModel
import com.masrofi.app.ui.components.ConfirmDialog
import com.masrofi.app.ui.components.CurrencyToggle
import com.masrofi.app.ui.components.DateChip
import com.masrofi.app.ui.components.EmptyHint
import com.masrofi.app.ui.components.NumberField
import com.masrofi.app.ui.components.money
import com.masrofi.app.ui.reports.HBar
import com.masrofi.app.ui.theme.positiveColor
import com.masrofi.app.util.Fmt

private val goalEmojis = listOf("🎯", "🚗", "🏠", "✈️", "💍", "🎓", "📱", "🏥", "🛡️", "🎁")

/** Progress line for one goal; used on the goals screen and the home card. */
@Composable
fun GoalProgress(g: GoalStatus, lang: String) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${g.goal.emoji} ${g.goal.name}", Modifier.weight(1f), maxLines = 1, fontWeight = FontWeight.SemiBold)
            Text("${(g.fraction * 100).toInt().coerceAtMost(999)}%", fontWeight = FontWeight.Bold, color = if (g.reached) positiveColor() else MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(4.dp))
        HBar(g.fraction.toFloat().coerceIn(0f, 1f), if (g.reached) positiveColor() else MaterialTheme.colorScheme.primary)
        Text(
            stringResource(R.string.goal_progress, money(g.saved, g.goal.currency), money(g.goal.target, g.goal.currency)) +
                (g.goal.deadline?.let { " · " + stringResource(R.string.goal_by, Fmt.date(it, lang)) } ?: ""),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val hint = when {
            g.reached -> stringResource(R.string.goal_reached)
            g.overdue -> stringResource(R.string.goal_overdue, money(g.left, g.goal.currency))
            g.suggestedPerMonth != null -> stringResource(R.string.goal_suggest, money(g.suggestedPerMonth, g.goal.currency))
            else -> stringResource(R.string.budget_left, money(g.left, g.goal.currency))
        }
        Text(hint, style = MaterialTheme.typography.labelMedium, color = if (g.overdue) MaterialTheme.colorScheme.error else if (g.reached) positiveColor() else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoalsScreen(vm: MainViewModel, nav: NavController) {
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val s = snap ?: return
    val settings = s.settings
    val statuses = remember(s) { s.goalStatuses() }
    val sum = remember(s) { s.current?.let { s.summary(it) } }
    var editing by remember { mutableStateOf<SavingsGoal?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf<Pair<GoalStatus, Boolean>?>(null) } // (goal, isDeposit)

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.savings_goals)) },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { editing = null; showEditor = true }) { Icon(Icons.Default.Add, stringResource(R.string.add_goal)) }
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (sum != null && sum.saved != 0.0) item {
                Text(stringResource(R.string.saved_this_cycle, money(sum.saved, settings.mainCurrency)), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (statuses.isEmpty()) item { EmptyHint(stringResource(R.string.no_goals)) }
            items(statuses, key = { it.goal.id }) { g ->
                Card(Modifier.fillMaxWidth().clickable { editing = g.goal; showEditor = true }) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        GoalProgress(g, settings.language)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { moving = g to true }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.deposit)) }
                            OutlinedButton(onClick = { moving = g to false }, enabled = g.saved > 0, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.withdraw)) }
                        }
                    }
                }
            }
        }
    }
    if (showEditor) {
        val ctx = LocalContext.current
        GoalDialog(
            existing = editing, settings = settings, onSave = { vm.saveGoal(it) },
            onDelete = { vm.deleteGoal(it, ctx.getString(R.string.goal_deleted), ctx.getString(R.string.undo)) },
            onDismiss = { showEditor = false },
        )
    }
    moving?.let { (g, isDeposit) ->
        val ctx = LocalContext.current
        MoveDialog(g, isDeposit, settings, onConfirm = { amount, currency ->
            val label = Fmt.money(amount, currency, ctx.getString(R.string.lbp_symbol))
            vm.moveToGoal(
                g.goal, if (isDeposit) amount else -amount, currency,
                ctx.getString(if (isDeposit) R.string.deposit_done else R.string.withdraw_done, label), ctx.getString(R.string.undo),
            )
        }, onDismiss = { moving = null })
    }
}

@Composable
private fun MoveDialog(g: GoalStatus, isDeposit: Boolean, settings: AppSettings, onConfirm: (Double, String) -> Unit, onDismiss: () -> Unit) {
    val suggested = if (isDeposit) g.suggestedPerMonth?.takeIf { it > 0 } else g.saved
    var amount by remember { mutableStateOf(suggested?.let { Fmt.number(it, g.goal.currency).replace(",", "") } ?: "") }
    var currency by remember { mutableStateOf(g.goal.currency) }
    val value = Fmt.parse(amount)
    // A withdrawal can't take out more than the goal holds.
    val tooMuch = !isDeposit && value != null && settings.convert(value, currency, g.goal.currency) > g.saved + 0.005
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (isDeposit) R.string.deposit_title else R.string.withdraw_title, g.goal.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(amount, { amount = it }, stringResource(R.string.amount), Modifier.fillMaxWidth())
                CurrencyToggle(currency, { currency = it }, Modifier.fillMaxWidth())
                Text(
                    if (isDeposit) stringResource(R.string.deposit_hint) else stringResource(R.string.withdraw_hint, money(g.saved, g.goal.currency)),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (tooMuch) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = value != null && value > 0 && !tooMuch, onClick = { onConfirm(value!!, currency); onDismiss() }) {
                Text(stringResource(if (isDeposit) R.string.deposit else R.string.withdraw))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun GoalDialog(existing: SavingsGoal?, settings: AppSettings, onSave: (SavingsGoal) -> Unit, onDelete: (SavingsGoal) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var emoji by remember { mutableStateOf(existing?.emoji ?: goalEmojis.first()) }
    var target by remember { mutableStateOf(existing?.let { Fmt.number(it.target, it.currency).replace(",", "") } ?: "") }
    var currency by remember { mutableStateOf(existing?.currency ?: settings.mainCurrency) }
    var deadline by remember { mutableStateOf(existing?.deadline) }
    var confirmDelete by remember { mutableStateOf(false) }
    val value = Fmt.parse(target)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (existing == null) R.string.add_goal else R.string.edit_goal)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.goal_name_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth().horizontalScrollRow(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    goalEmojis.forEach { e -> FilterChip(selected = e == emoji, onClick = { emoji = e }, label = { Text(e) }) }
                }
                NumberField(target, { target = it }, stringResource(R.string.goal_target), Modifier.fillMaxWidth())
                CurrencyToggle(currency, { currency = it }, Modifier.fillMaxWidth())
                Text(stringResource(R.string.goal_deadline), style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val d = deadline
                    if (d == null) {
                        OutlinedButton(onClick = { deadline = CycleMath.today() + 365 }) { Text(stringResource(R.string.set_deadline)) }
                    } else {
                        DateChip(d, settings.language, minDay = CycleMath.today()) { deadline = it }
                        TextButton(onClick = { deadline = null }) { Text(stringResource(R.string.no_deadline)) }
                    }
                }
                if (existing != null) {
                    TextButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && value != null && value > 0, onClick = {
                val base = existing ?: SavingsGoal(name = "", target = 0.0, currency = currency)
                onSave(base.copy(name = name.trim(), emoji = emoji, target = value!!, currency = currency, deadline = deadline))
                onDismiss()
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
    if (confirmDelete && existing != null) {
        ConfirmDialog(
            stringResource(R.string.delete_goal_q), stringResource(R.string.delete_goal_text), stringResource(R.string.delete),
            onConfirm = { onDelete(existing); onDismiss() }, onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun Modifier.horizontalScrollRow(): Modifier = this.then(Modifier.horizontalScroll(rememberScrollState()))
