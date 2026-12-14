package com.masrofi.app.ui.reports

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.masrofi.app.R
import com.masrofi.app.domain.CycleMath
import com.masrofi.app.domain.CycleRange
import com.masrofi.app.ui.MainViewModel
import com.masrofi.app.ui.components.CategoryBadge
import com.masrofi.app.ui.components.Dropdown
import com.masrofi.app.ui.components.EmptyHint
import com.masrofi.app.ui.components.categoryName
import com.masrofi.app.ui.components.money
import com.masrofi.app.ui.theme.Red
import com.masrofi.app.ui.theme.positiveColor
import com.masrofi.app.util.Fmt
import java.time.LocalDate

@Composable
fun cycleLabel(r: CycleRange, lang: String): String =
    Fmt.shortDate(r.cycle.startDay, lang) + " – " + Fmt.date(r.displayEnd, lang)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportsScreen(vm: MainViewModel) {
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val s = snap ?: return
    if (s.ranges.isEmpty()) return
    val settings = s.settings
    val lang = settings.language
    val main = settings.mainCurrency
    var selectedId by rememberSaveable { mutableLongStateOf(s.current!!.cycle.id) }
    val range = s.rangeOf(selectedId) ?: s.current!!
    val sum = remember(s, range) { s.summary(range) }
    val idx = s.ranges.indexOf(range)
    val prev = s.ranges.getOrNull(idx - 1)
    val prevSum = remember(s, prev) { prev?.let { s.summary(it) } }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = { TopAppBar(title = { Text(stringResource(R.string.tab_reports)) }) },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Dropdown(
                label = stringResource(R.string.cycle), options = s.ranges.reversed(), selected = range,
                display = { cycleLabel(it, lang) }, onSelect = { selectedId = it.cycle.id }, modifier = Modifier.fillMaxWidth(),
            )
            // Totals
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(16.dp)) {
                    Stat(stringResource(R.string.income_total), money(sum.income, main), Modifier.weight(1f))
                    Stat(stringResource(R.string.spent), money(sum.spent, main), Modifier.weight(1f))
                    Stat(stringResource(R.string.remaining), money(sum.remaining, main), Modifier.weight(1f))
                }
            }
            // Donut by category
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.by_category), style = MaterialTheme.typography.titleMedium, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(12.dp))
                    if (sum.byCategory.isEmpty()) EmptyHint(stringResource(R.string.no_expenses_cycle))
                    else {
                        Donut(sum.byCategory.map { (id, v) -> v to Color(s.category(id)?.color ?: 0xFF78909C) }) {
                            Text(stringResource(R.string.spent), style = MaterialTheme.typography.bodySmall)
                            BigNumber(money(sum.spent, main))
                        }
                        Spacer(Modifier.height(12.dp))
                        sum.byCategory.forEach { (id, v) ->
                            val c = s.category(id)
                            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(12.dp).clip(CircleShape).background(Color(c?.color ?: 0xFF78909C)))
                                Spacer(Modifier.width(8.dp))
                                Text("${c?.emoji ?: ""} ${categoryName(c)}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${(v / sum.spent * 100).toInt()}%", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(8.dp))
                                Text(money(v, main), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
            // Daily bars
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(stringResource(R.string.per_day), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(12.dp))
                    val today = CycleMath.today()
                    val start = range.cycle.startDay
                    val end = range.displayEnd
                    val days = (start..maxOf(start, end)).toList()
                    val values = days.map { sum.byDay[it] ?: 0.0 }
                    val labelDays = if (days.size <= 1) days else listOf(days.first(), days[days.size / 2], days.last())
                    DayBars(
                        values = values,
                        labels = labelDays.map { LocalDate.ofEpochDay(it).dayOfMonth.toString() },
                        highlight = days.indexOf(today).takeIf { it >= 0 },
                        reference = if (range.isCurrent) sum.dailyAllowance.takeIf { it > 0 } else null,
                    )
                    if (range.isCurrent && sum.dailyAllowance > 0) {
                        Text(
                            "- - " + stringResource(R.string.daily_allowance) + ": " + money(sum.dailyAllowance, main),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error,
                        )
                    }
                    val active = values.count { it > 0 }
                    if (active > 0) Text(
                        stringResource(R.string.avg_per_day) + ": " + money(sum.spent / days.count { it <= today }.coerceAtLeast(1), main),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // Top 5
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.top5), style = MaterialTheme.typography.titleMedium)
                    if (sum.byCategory.isEmpty()) EmptyHint(stringResource(R.string.no_expenses_cycle))
                    val top = sum.byCategory.take(5)
                    val max = top.firstOrNull()?.second ?: 1.0
                    top.forEachIndexed { i, (id, v) ->
                        val c = s.category(id)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}", Modifier.width(20.dp), fontWeight = FontWeight.Bold)
                            CategoryBadge(c, 34)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Row {
                                    Text(categoryName(c), Modifier.weight(1f), maxLines = 1)
                                    Text(money(v, main), fontWeight = FontWeight.SemiBold)
                                }
                                Spacer(Modifier.height(4.dp))
                                HBar((v / max).toFloat(), Color(c?.color ?: 0xFF78909C))
                            }
                        }
                    }
                }
            }
            // Compare cycles (totals)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.compare_cycles), style = MaterialTheme.typography.titleMedium)
                    val recent = s.ranges.takeLast(6).reversed()
                    val totals = recent.map { it to s.summary(it).spent }
                    val max = totals.maxOfOrNull { it.second }?.coerceAtLeast(1.0) ?: 1.0
                    totals.forEach { (r, total) ->
                        Column {
                            Row {
                                Text(
                                    cycleLabel(r, lang), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (r == range) FontWeight.Bold else FontWeight.Normal,
                                )
                                Text(money(total, main), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.height(4.dp))
                            HBar((total / max).toFloat(), if (r == range) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                        }
                    }
                }
            }
            // Per category vs previous cycle
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(stringResource(R.string.vs_previous), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    if (prevSum == null) EmptyHint(stringResource(R.string.no_previous_cycle))
                    else {
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(stringResource(R.string.category), Modifier.weight(1.4f), style = MaterialTheme.typography.labelMedium)
                            Text(stringResource(R.string.this_cycle), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                            Text(stringResource(R.string.previous_cycle), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                            Text("±", Modifier.weight(0.6f), style = MaterialTheme.typography.labelMedium)
                        }
                        HorizontalDivider()
                        val cur = sum.byCategory.toMap()
                        val old = prevSum.byCategory.toMap()
                        val ids = (cur.keys + old.keys).sortedByDescending { maxOf(cur[it] ?: 0.0, old[it] ?: 0.0) }
                        (ids.map { Triple(s.category(it), cur[it] ?: 0.0, old[it] ?: 0.0) } +
                            listOf(Triple(null, sum.spent, prevSum.spent))).forEachIndexed { i, (c, a, b) ->
                            val total = i == ids.size
                            if (total) HorizontalDivider()
                            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (total) stringResource(R.string.total) else "${c?.emoji ?: ""} ${categoryName(c)}",
                                    Modifier.weight(1.4f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (total) FontWeight.Bold else FontWeight.Normal, style = MaterialTheme.typography.bodySmall,
                                )
                                Text(money(a, main), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                Text(money(b, main), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                val pct = if (b > 0) ((a - b) / b * 100).toInt() else null
                                Text(
                                    pct?.let { (if (it > 0) "+" else "") + "$it%" } ?: "—",
                                    Modifier.weight(0.6f), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
                                    color = when {
                                        pct == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                        pct > 0 -> Red
                                        else -> positiveColor()
                                    },
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
