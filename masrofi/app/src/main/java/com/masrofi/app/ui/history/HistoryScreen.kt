package com.masrofi.app.ui.history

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.masrofi.app.data.Category
import com.masrofi.app.data.Currency
import com.masrofi.app.data.Expense
import com.masrofi.app.data.Income
import com.masrofi.app.ui.MainViewModel
import com.masrofi.app.ui.Routes
import com.masrofi.app.ui.components.Dropdown
import com.masrofi.app.ui.components.EmptyHint
import com.masrofi.app.ui.components.ExpenseRow
import com.masrofi.app.ui.components.IncomeDialog
import com.masrofi.app.ui.components.IncomeRow
import com.masrofi.app.ui.components.SwipeRow
import com.masrofi.app.ui.components.categoryName
import com.masrofi.app.ui.components.money
import com.masrofi.app.ui.reports.cycleLabel
import com.masrofi.app.ui.theme.positiveColor
import com.masrofi.app.util.Fmt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(vm: MainViewModel, nav: NavController) {
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val s = snap ?: return
    val settings = s.settings
    val lang = settings.language
    val ctx = LocalContext.current

    // -1 = all cycles
    var cycleId by rememberSaveable { mutableLongStateOf(s.current?.cycle?.id ?: -1L) }
    var query by rememberSaveable { mutableStateOf("") }
    var currency by rememberSaveable { mutableStateOf<String?>(null) }
    var categoryId by rememberSaveable { mutableLongStateOf(-1L) }
    var incomeEdit by remember { mutableStateOf<Income?>(null) }

    val range = s.rangeOf(cycleId)
    val cycleOptions: List<Long> = listOf(-1L) + s.ranges.reversed().map { it.cycle.id }
    val allLabel = stringResource(R.string.all)

    val filtered: List<Any> = remember(s, cycleId, query, currency, categoryId) {
        val q = query.trim().lowercase()
        val exps = (if (range == null) s.expenses else s.expensesIn(range)).filter { e ->
            (currency == null || e.currency == currency) &&
                (categoryId == -1L || e.categoryId == categoryId) &&
                (q.isEmpty() || e.note.lowercase().contains(q) || (s.category(e.categoryId)?.let { categoryName(ctx, it).lowercase().contains(q) } ?: false))
        }
        val incs = if (categoryId != -1L) emptyList() else (if (range == null) s.incomes else s.incomesIn(range)).filter { i ->
            (currency == null || i.currency == currency) && (q.isEmpty() || i.note.lowercase().contains(q))
        }
        (exps.map { Triple(it.day, it.createdAt, it as Any) } + incs.map { Triple(it.day, it.createdAt, it as Any) })
            .sortedWith(compareByDescending<Triple<Long, Long, Any>> { it.first }.thenByDescending { it.second })
            .map { it.third }
    }
    val spent = filtered.filterIsInstance<Expense>().sumOf { settings.toMain(it.amount, it.currency) }
    val earned = filtered.filterIsInstance<Income>().sumOf { settings.toMain(it.amount, it.currency) }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tab_history)) },
                actions = {
                    IconButton(onClick = { vm.exportCsv(range, ctx.getString(R.string.share_csv)) }) {
                        Icon(Icons.Default.Share, stringResource(R.string.export_csv))
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { nav.navigate(Routes.expense()) }) { Icon(Icons.Default.Add, stringResource(R.string.add_expense)) }
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Dropdown(
                        label = stringResource(R.string.cycle), options = cycleOptions, selected = cycleId,
                        display = { id -> s.rangeOf(id)?.let { cycleLabel(it, lang) } ?: stringResource(R.string.all_cycles) },
                        onSelect = { cycleId = it }, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(stringResource(R.string.search_notes)) },
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, null) } },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilterChip(currency == null, { currency = null }, label = { Text(allLabel) })
                        FilterChip(currency == Currency.USD, { currency = Currency.USD }, label = { Text("USD") })
                        FilterChip(currency == Currency.LBP, { currency = Currency.LBP }, label = { Text(stringResource(R.string.lbp)) })
                    }
                    val catOptions: List<Category?> = listOf<Category?>(null) + s.categories
                    Dropdown(
                        label = stringResource(R.string.category), options = catOptions,
                        selected = s.categories.firstOrNull { it.id == categoryId },
                        display = { c -> if (c == null) allLabel else "${c.emoji}  ${categoryName(c)}" },
                        onSelect = { categoryId = it?.id ?: -1L }, modifier = Modifier.fillMaxWidth(),
                    )
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(stringResource(R.string.spent) + ": " + money(spent, settings.mainCurrency), Modifier.weight(1f), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                        if (earned != 0.0) Text(stringResource(R.string.income_total) + ": " + money(earned, settings.mainCurrency), color = positiveColor(), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (filtered.isEmpty()) item { EmptyHint(stringResource(R.string.no_results)) }
            var lastDay: Long? = null
            filtered.forEach { t ->
                val day = if (t is Expense) t.day else (t as Income).day
                if (day != lastDay) {
                    lastDay = day
                    item(key = "d$day") {
                        val dayTotal = filtered.filterIsInstance<Expense>().filter { it.day == day }.sumOf { settings.toMain(it.amount, it.currency) }
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
                            Text(Fmt.dayName(day, lang), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            if (dayTotal > 0) Text(money(dayTotal, settings.mainCurrency), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                when (t) {
                    is Expense -> item(key = "e${t.id}") {
                        SwipeRow(
                            onEdit = { nav.navigate(Routes.expense(t.id)) },
                            onDelete = { vm.deleteExpense(t, ctx.getString(R.string.expense_deleted), ctx.getString(R.string.undo)) },
                        ) { ExpenseRow(t, s.category(t.categoryId), settings, lang) { nav.navigate(Routes.expense(t.id)) } }
                    }
                    is Income -> item(key = "i${t.id}") {
                        SwipeRow(
                            onEdit = { incomeEdit = t },
                            onDelete = { vm.deleteIncome(t, ctx.getString(R.string.income_deleted), ctx.getString(R.string.undo)) },
                        ) { IncomeRow(t, settings, lang) { incomeEdit = t } }
                    }
                }
            }
        }
    }
    incomeEdit?.let { IncomeDialog(it, settings, onSave = { i -> vm.saveIncome(i) }, onDismiss = { incomeEdit = null }) }
}

