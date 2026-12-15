package com.masrofi.app.ui.home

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.masrofi.app.R
import com.masrofi.app.data.Expense
import com.masrofi.app.data.Income
import com.masrofi.app.ui.MainViewModel
import com.masrofi.app.ui.Routes
import com.masrofi.app.ui.components.DualAmount
import com.masrofi.app.ui.components.EmptyHint
import com.masrofi.app.ui.components.ExpenseRow
import com.masrofi.app.ui.components.GotPaidDialog
import com.masrofi.app.ui.components.IncomeDialog
import com.masrofi.app.ui.components.IncomeRow
import com.masrofi.app.ui.components.SectionTitle
import com.masrofi.app.ui.components.SwipeRow
import com.masrofi.app.ui.components.money
import com.masrofi.app.ui.components.categoryName
import com.masrofi.app.ui.reports.HBar
import com.masrofi.app.domain.BudgetStatus
import com.masrofi.app.ui.theme.Orange
import com.masrofi.app.ui.theme.Red
import com.masrofi.app.ui.theme.positiveColor
import com.masrofi.app.ui.plans.GoalProgress
import com.masrofi.app.util.Fmt

@Composable
fun BudgetRow(b: BudgetStatus, main: String) {
    val color = when {
        b.fraction >= 0.9 -> Red
        b.fraction >= 0.75 -> Orange
        else -> MaterialTheme.colorScheme.primary
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${b.category.emoji} ${categoryName(b.category)}", Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.bodyMedium)
            Text(money(b.spent, main) + " / " + money(b.limit, main), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(4.dp))
        HBar(b.fraction.toFloat(), color)
        Text(
            if (b.left >= 0) stringResource(R.string.budget_left, money(b.left, main))
            else stringResource(R.string.budget_over, money(-b.left, main)),
            style = MaterialTheme.typography.labelSmall,
            color = if (b.left < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: MainViewModel, nav: NavController) {
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val s = snap ?: return
    val range = s.current ?: return
    val settings = s.settings
    val lang = settings.language
    val sum = remember(s) { s.summary(range) }
    val ctx = LocalContext.current

    var showPaid by remember { mutableStateOf(false) }
    var incomeEdit by remember { mutableStateOf<Income?>(null) }
    var showIncome by remember { mutableStateOf(false) }

    val recent: List<Any> = remember(s) {
        (s.expensesIn(range).map { Triple(it.day, it.createdAt, it as Any) } + s.incomesIn(range).map { Triple(it.day, it.createdAt, it as Any) })
            .sortedWith(compareByDescending<Triple<Long, Long, Any>> { it.first }.thenByDescending { it.second })
            .take(5).map { it.third }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(title = {
                Column {
                    Text(stringResource(R.string.app_name), fontWeight = FontWeight.Bold)
                    Text(
                        Fmt.shortDate(range.cycle.startDay, lang) + " – " + Fmt.shortDate(range.cycle.plannedEndDay, lang),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            })
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { nav.navigate(Routes.expense()) }) {
                Icon(Icons.Default.Add, stringResource(R.string.add_expense))
            }
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (sum.cycleEnded) item {
                Card(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).clickable { showPaid = true },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                ) {
                    Text(stringResource(R.string.cycle_ended_banner), Modifier.padding(16.dp), fontWeight = FontWeight.SemiBold)
                }
            }
            // Remaining balance + progress
            item {
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = RoundedCornerShape(24.dp)) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.remaining_balance), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        DualAmount(sum.remaining, settings, bigSize = 38, color = if (sum.remaining < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        Spacer(Modifier.height(14.dp))
                        val f = sum.usedFraction.toFloat().coerceIn(0f, 1f)
                        val barColor = when {
                            sum.usedFraction >= 0.9 -> Red
                            sum.usedFraction >= 0.75 -> Orange
                            else -> MaterialTheme.colorScheme.primary
                        }
                        LinearProgressIndicator(
                            progress = { f }, color = barColor, strokeCap = StrokeCap.Round,
                            modifier = Modifier.fillMaxWidth().height(12.dp),
                            gapSize = 0.dp, drawStopIndicator = {},
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(stringResource(R.string.spent_so_far) + ": " + money(sum.spent, settings.mainCurrency), style = MaterialTheme.typography.bodySmall)
                            Text("${(sum.usedFraction * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, color = barColor, fontWeight = FontWeight.Bold)
                        }
                        Text(
                            stringResource(R.string.income_total) + ": " + money(sum.income, settings.mainCurrency),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (sum.saved != 0.0) Text(
                            stringResource(R.string.saved_this_cycle, money(sum.saved, settings.mainCurrency)),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            // Days left + daily allowance
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Card(Modifier.weight(1f)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(R.string.days_left), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                            Text("${sum.daysLeft}", fontSize = 34.sp, fontWeight = FontWeight.Bold)
                            Text(stringResource(R.string.days), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Card(
                        Modifier.weight(1.4f),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(R.string.daily_allowance), color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodySmall)
                            DualAmount(
                                sum.dailyAllowance.coerceAtLeast(0.0), settings, bigSize = 24,
                                color = if (sum.dailyAllowance <= 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
            }
            // Bills
            item {
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clickable { nav.navigate("bills") }) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Payments, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.unpaid_bills_count, sum.unpaidBills.size), fontWeight = FontWeight.SemiBold)
                            Text(
                                stringResource(R.string.after_bills) + ": " + money(sum.afterBills, settings.mainCurrency),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (sum.afterBills < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(money(sum.unpaidTotal, settings.mainCurrency), fontWeight = FontWeight.Bold)
                    }
                }
            }
            // Recurring income still expected this cycle
            val pending = s.pendingRecurring()
            if (pending.isNotEmpty()) item {
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clickable { nav.navigate(Routes.RECURRING_INCOME) }) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Autorenew, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.expected_income), fontWeight = FontWeight.SemiBold)
                            Text(
                                stringResource(R.string.expected_income_sub, pending.size),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text("+" + money(sum.expectedIncome, settings.mainCurrency), fontWeight = FontWeight.Bold, color = positiveColor())
                    }
                }
            }
            // Debts
            val openDebts = s.debtStatuses().filter { !it.settled }
            if (openDebts.isNotEmpty()) item {
                val owe = openDebts.filter { it.debt.iOwe }.sumOf { settings.toMain(it.remaining, it.debt.currency) }
                val owed = openDebts.filter { !it.debt.iOwe }.sumOf { settings.toMain(it.remaining, it.debt.currency) }
                val overdue = openDebts.count { it.overdue }
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clickable { nav.navigate(Routes.DEBTS) }) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CreditCard, null, tint = if (overdue > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.debts), fontWeight = FontWeight.SemiBold)
                            Text(
                                listOfNotNull(
                                    if (owe > 0) stringResource(R.string.total_i_owe, money(owe, settings.mainCurrency)) else null,
                                    if (owed > 0) stringResource(R.string.total_owed_to_me, money(owed, settings.mainCurrency)) else null,
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (sum.debtDue > 0) Text(
                                stringResource(R.string.debt_due_this_cycle, money(sum.debtDue, settings.mainCurrency)),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (overdue > 0) Text(
                                stringResource(R.string.debts_overdue_count, overdue.toString()),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
            // Savings goals
            val goals = s.goalStatuses()
            if (goals.isNotEmpty()) item {
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clickable { nav.navigate(Routes.GOALS) }) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.savings_goals), fontWeight = FontWeight.SemiBold)
                        goals.sortedBy { it.reached }.take(3).forEach { g -> GoalProgress(g, lang) }
                    }
                }
            }
            // Budgets per category
            if (sum.budgets.isNotEmpty()) item {
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clickable { nav.navigate(Routes.CATEGORIES) }) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.budgets), fontWeight = FontWeight.SemiBold)
                        sum.budgets.forEach { b -> BudgetRow(b, settings.mainCurrency) }
                    }
                }
            }
            // Today
            item {
                val over = sum.overAllowanceToday
                Card(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    colors = if (over) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer) else CardDefaults.cardColors(),
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (over) Icons.Default.Warning else Icons.Default.Savings, null, tint = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Text(stringResource(R.string.today_spending), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            Text(money(sum.todaySpent, settings.mainCurrency), fontWeight = FontWeight.Bold)
                        }
                        if (over) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                stringResource(R.string.over_allowance_warning, money(sum.todayDiscretionary - sum.dailyAllowance.coerceAtLeast(0.0), settings.mainCurrency)),
                                color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilledTonalButton(onClick = { showPaid = true }, modifier = Modifier.weight(1f).height(52.dp)) { Text(stringResource(R.string.got_paid)) }
                    FilledTonalButton(onClick = { incomeEdit = null; showIncome = true }, modifier = Modifier.weight(1f).height(52.dp)) { Text(stringResource(R.string.add_income)) }
                }
            }
            item { SectionTitle(stringResource(R.string.recent_transactions)) }
            if (recent.isEmpty()) item { EmptyHint(stringResource(R.string.no_transactions)) }
            items(recent, key = { if (it is Expense) "e${it.id}" else "i${(it as Income).id}" }) { t ->
                when (t) {
                    is Expense -> SwipeRow(
                        onEdit = { nav.navigate(Routes.expense(t.id)) },
                        onDelete = { vm.deleteExpense(t, ctx.getString(R.string.expense_deleted), ctx.getString(R.string.undo)) },
                    ) { ExpenseRow(t, s.category(t.categoryId), settings, lang) { nav.navigate(Routes.expense(t.id)) } }
                    is Income -> SwipeRow(
                        onEdit = { incomeEdit = t; showIncome = true },
                        onDelete = { vm.deleteIncome(t, ctx.getString(R.string.income_deleted), ctx.getString(R.string.undo)) },
                    ) { IncomeRow(t, settings, lang) { incomeEdit = t; showIncome = true } }
                }
            }
        }
    }

    if (showPaid) {
        GotPaidDialog(
            settings = settings, currentStart = range.cycle.startDay, leftover = sum.remaining,
            onConfirm = { d, amt, cur, carry -> vm.startNewCycle(d, amt, cur, carry) },
            onDismiss = { showPaid = false },
        )
    }
    if (showIncome) {
        IncomeDialog(incomeEdit, settings, onSave = { vm.saveIncome(it) }, onDismiss = { showIncome = false })
    }
}
