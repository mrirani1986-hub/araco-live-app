package com.khazna.app.ui.screens

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.khazna.app.KhaznaApp
import com.khazna.app.data.ActivityLogEntity
import com.khazna.app.domain.Currency
import com.khazna.app.report.*
import com.khazna.app.ui.*
import com.khazna.app.ui.components.*
import com.khazna.app.ui.theme.LocalMoneyColors
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

@Composable
fun ReportsScreen() {
    val nav = LocalNav.current
    ListScreen(tr("التقارير", "Reports")) { _ ->
        val icons = mapOf(
            ReportKind.DAILY to Icons.Filled.Today, ReportKind.WHERE to Icons.Filled.TravelExplore, ReportKind.BOX to Icons.Filled.AccountBalance,
            ReportKind.EXPENSES to Icons.Filled.PieChart, ReportKind.ADVANCES to Icons.Filled.Person, ReportKind.FLOATS to Icons.Filled.Work,
            ReportKind.CUSTOMERS to Icons.Filled.Groups, ReportKind.PETTY to Icons.Filled.Wallet, ReportKind.DIFFS to Icons.Filled.Balance,
            ReportKind.VOIDS to Icons.Filled.History,
        )
        items(ReportKind.entries.filter { it != ReportKind.CUSTOMER }) { k ->
            ListItem(headlineContent = { Text(k.title()) }, leadingContent = { Icon(icons[k] ?: Icons.Filled.Description, null) },
                trailingContent = { Icon(Icons.Filled.ChevronLeft.mirrored(), null) },
                modifier = Modifier.clickable { nav.navigate(R.report(k.key)) }.heightIn(min = 56.dp))
        }
    }
}

enum class Period(val ar: String, val en: String) {
    TODAY("اليوم", "Today"), WEEK("هذا الأسبوع", "This week"), MONTH("هذا الشهر", "This month"),
    LAST_MONTH("الشهر الماضي", "Last month"), YEAR("هذه السنة", "This year"), ALL("الكل", "All time"), CUSTOM("مخصص", "Custom");
    fun label() = Lang.t(ar, en)
}

fun periodRange(p: Period, customFrom: LocalDate, customTo: LocalDate): Pair<LocalDate?, LocalDate?> {
    val today = LocalDate.now()
    return when (p) {
        Period.TODAY -> today to today
        Period.WEEK -> today.with(DayOfWeek.MONDAY) to today
        Period.MONTH -> today.withDayOfMonth(1) to today
        Period.LAST_MONTH -> today.minusMonths(1).withDayOfMonth(1) to today.withDayOfMonth(1).minusDays(1)
        Period.YEAR -> today.withDayOfYear(1) to today
        Period.ALL -> null to null
        Period.CUSTOM -> customFrom to customTo
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportScreen(kindKey: String, argStr: String) {
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val kind = ReportKind.of(kindKey)
    val args = remember(argStr) { parseArgs(argStr) }
    val s = snapshotOrNull()
    var log by remember { mutableStateOf<List<ActivityLogEntity>>(emptyList()) }
    LaunchedEffect(kind) { if (kind == ReportKind.VOIDS) log = KhaznaApp.of(ctx).db.dao().log() }

    val sessionId = args["session"]?.toLongOrNull()
    var period by remember { mutableStateOf(when {
        args["period"] == "today" -> Period.TODAY
        kind == ReportKind.DAILY -> Period.TODAY
        kind in listOf(ReportKind.CUSTOMERS, ReportKind.CUSTOMER, ReportKind.ADVANCES, ReportKind.FLOATS, ReportKind.VOIDS) -> Period.ALL
        else -> Period.MONTH
    }) }
    var customFrom by remember { mutableStateOf(LocalDate.now().minusDays(7)) }
    var customTo by remember { mutableStateOf(LocalDate.now()) }
    var boxId by remember { mutableStateOf<Long?>(args["box"]?.toLongOrNull()) }
    var currency by remember { mutableStateOf<Currency?>(null) }
    var customerId by remember { mutableStateOf(args["customer"]?.toLongOrNull()) }
    var employeeId by remember { mutableStateOf(args["employee"]?.toLongOrNull()) }
    var categoryId by remember { mutableStateOf<Long?>(null) }
    var pickDate by remember { mutableStateOf<Int?>(null) }
    var showFilters by remember { mutableStateOf(false) }

    if (s == null) return
    if (kind == ReportKind.BOX && boxId == null) boxId = s.mainBox?.id
    val (fd, td) = periodRange(period, customFrom, customTo)
    val filter = ReportFilter(
        from = fd?.let { Fmt.startOf(it) } ?: Long.MIN_VALUE, to = td?.let { Fmt.endOf(it) } ?: Long.MAX_VALUE,
        periodLabel = if (sessionId != null) "" else if (fd == null) period.label() else if (fd == td) Fmt.date(fd) else "${Fmt.date(fd)} → ${Fmt.date(td!!)}",
        boxIds = boxId?.let { setOf(it) }, currency = currency, customerId = customerId, employeeId = employeeId, categoryId = categoryId, sessionId = sessionId,
    )
    val report = remember(s, filter, log, Lang.isAr) { Reports.build(kind, filter, s, log) }

    fun export(pdf: Boolean) {
        val base = Share.safeName(kind.key + "_" + Fmt.date(System.currentTimeMillis()).replace("/", "-"))
        val f = File(Share.dir(ctx), base + if (pdf) ".pdf" else ".xlsx")
        if (pdf) ReportPdf.pdf(ctx, report, s.settings, f) else Xlsx.write(report, f, Lang.isAr)
        Share.file(ctx, f, if (pdf) "application/pdf" else "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    }

    ListScreen(kind.title(), actions = {
        if (sessionId == null) IconButton(onClick = { showFilters = !showFilters }) { Icon(Icons.Filled.FilterList, tr("التصفية", "Filters")) }
        IconButton(onClick = { export(true) }) { Icon(Icons.Filled.PictureAsPdf, tr("تصدير PDF", "Export PDF")) }
        IconButton(onClick = { export(false) }) { Icon(Icons.Filled.TableView, tr("تصدير Excel", "Export Excel")) }
    }) { _ ->
        if (args["share"] == "1") item {
            SectionCard {
                Text(tr("تم إقفال الصندوق. شارك التقرير اليومي مع المدير.", "Box closed. Share the daily report with the manager."), style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { export(true) }, Modifier.weight(1f).heightIn(min = 52.dp)) { Icon(Icons.Filled.Share, null); Spacer(Modifier.width(6.dp)); Text("PDF") }
                    OutlinedButton(onClick = { export(false) }, Modifier.weight(1f).heightIn(min = 52.dp)) { Text("Excel") }
                }
            }
        }
        if (sessionId == null) item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ChoiceChips(Period.entries.toList(), period, { it.label() }, { period = it; if (it == Period.CUSTOM) pickDate = 0 })
                if (period == Period.CUSTOM) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pickDate = 0 }, Modifier.weight(1f).heightIn(min = 48.dp)) { Text(tr("من ", "From ") + Fmt.date(customFrom)) }
                    OutlinedButton(onClick = { pickDate = 1 }, Modifier.weight(1f).heightIn(min = 48.dp)) { Text(tr("إلى ", "To ") + Fmt.date(customTo)) }
                }
                if (showFilters || boxId != null || currency != null || categoryId != null || (customerId != null && kind != ReportKind.CUSTOMER)) {
                    Text(tr("الصندوق", "Box"), style = MaterialTheme.typography.labelLarge)
                    ChoiceChips(listOf<Long?>(null) + s.activeBoxes.map { it.id }, boxId, { id -> id?.let { s.box(it)?.displayName() } ?: Lang.t("كل الصناديق", "All boxes") }, { boxId = it })
                    Text(tr("العملة", "Currency"), style = MaterialTheme.typography.labelLarge)
                    ChoiceChips(listOf<Currency?>(null, Currency.USD, Currency.LBP), currency, { it?.let(Fmt::cur) ?: Lang.t("العملتان", "Both") }, { currency = it })
                    if (kind == ReportKind.EXPENSES) {
                        Text(tr("الفئة", "Category"), style = MaterialTheme.typography.labelLarge)
                        ChoiceChips(listOf<Long?>(null) + s.categories.map { it.id }, categoryId, { id -> id?.let { s.category(it)?.name } ?: Lang.t("الكل", "All") }, { categoryId = it })
                    }
                    if (kind in listOf(ReportKind.ADVANCES, ReportKind.FLOATS, ReportKind.EXPENSES)) {
                        Text(tr("الموظف", "Employee"), style = MaterialTheme.typography.labelLarge)
                        ChoiceChips(listOf<Long?>(null) + s.employees.map { it.id }, employeeId, { id -> id?.let { s.employee(it)?.name } ?: Lang.t("الكل", "All") }, { employeeId = it })
                    }
                    if (kind in listOf(ReportKind.CUSTOMERS, ReportKind.CUSTOMER)) {
                        Text(tr("الزبون", "Customer"), style = MaterialTheme.typography.labelLarge)
                        ChoiceChips(listOf<Long?>(null) + s.customers.map { it.id }, customerId, { id -> id?.let { s.customer(it)?.name } ?: Lang.t("الكل", "All") }, { customerId = it })
                    }
                }
            }
        }
        item { ReportView(report) }
    }
    if (pickDate != null) {
        val init = if (pickDate == 0) customFrom else customTo
        val st = rememberDatePickerState(initialSelectedDateMillis = init.atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli())
        DatePickerDialog(onDismissRequest = { pickDate = null }, confirmButton = {
            TextButton(onClick = {
                st.selectedDateMillis?.let { ms ->
                    val d = java.time.Instant.ofEpochMilli(ms).atZone(ZoneId.of("UTC")).toLocalDate()
                    if (pickDate == 0) customFrom = d else customTo = d
                }
                pickDate = null
            }) { Text(tr("تم", "OK")) }
        }) { DatePicker(st) }
    }
}

/** On-screen rendering of a report (same model as PDF and Excel). */
@Composable
fun ReportView(r: Report) {
    val nav = LocalNav.current
    val mc = LocalMoneyColors.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (r.filters.isNotBlank()) Text(r.filters, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (r.summary.isNotEmpty()) SectionCard {
            r.summary.forEach { sl ->
                Row(Modifier.fillMaxWidth().then(if (sl.link != null) Modifier.clickable { nav.navigate(sl.link) } else Modifier).padding(vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(sl.label, Modifier.weight(1f), style = if (sl.bold) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium)
                    Column(horizontalAlignment = Alignment.End) { sl.cells.forEach { CellText(it, sl.bold) } }
                }
            }
        }
        r.balanced?.let { ok ->
            StatusPill(if (ok) tr("✓ المعادلة متوازنة", "✓ The equation balances") else tr("✗ غير متوازنة", "✗ Does not balance"), ok)
        }
        r.tables.forEach { t ->
            SectionCard(t.title) {
              // wide tables scroll sideways on narrow phones instead of squeezing the columns
              BoxWithConstraints(Modifier.fillMaxWidth()) {
                val weights = t.cols.map { it.weight }
                val wanted = (weights.sum() * 95f).dp
                Column(Modifier.horizontalScroll(rememberScrollState()).width(if (wanted > maxWidth) wanted else maxWidth)) {
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer).padding(vertical = 6.dp, horizontal = 4.dp)) {
                    t.cols.forEachIndexed { i, c ->
                        Text(c.title, Modifier.weight(weights[i]), style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            textAlign = if (c.numeric) TextAlign.End else TextAlign.Start, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
                if (t.rows.isEmpty()) Text(tr("لا توجد بيانات لهذه الفترة.", "No data for this period."), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp))
                t.rows.forEachIndexed { ri, row ->
                    val link = t.links.getOrNull(ri)
                    Row(Modifier.fillMaxWidth().then(if (link != null) Modifier.clickable { nav.navigate(link) } else Modifier)
                        .heightIn(min = 44.dp).padding(vertical = 6.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        row.forEachIndexed { i, cell -> Box(Modifier.weight(weights.getOrElse(i) { 1f }), contentAlignment = if (cell is Cell.N) Alignment.CenterEnd else Alignment.CenterStart) { CellText(cell, false) } }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                t.total?.let { tot ->
                    HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.primary)
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        tot.forEachIndexed { i, cell -> Box(Modifier.weight(weights.getOrElse(i) { 1f }), contentAlignment = if (cell is Cell.N) Alignment.CenterEnd else Alignment.CenterStart) { CellText(cell, true) } }
                    }
                }
                }
              }
            }
        }
        r.notes.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (r.signatures) Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            listOf(tr("توقيع أمين الصندوق", "Cashier signature"), tr("توقيع المدير", "Manager signature")).forEach {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(36.dp)); HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        @Suppress("UNUSED_EXPRESSION") mc
    }
}

@Composable
private fun CellText(c: Cell, bold: Boolean) {
    val style = (if (bold || (c is Cell.T && c.bold) || (c is Cell.N && c.bold)) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodySmall)
    when (c) {
        is Cell.N -> Text(c.display(), style = style.copy(textDirection = TextDirection.Ltr, fontFeatureSettings = "tnum"), maxLines = 1,
            color = if (c.signed && c.minor < 0) LocalMoneyColors.current.outColor else if (c.signed && c.minor > 0) LocalMoneyColors.current.inColor else MaterialTheme.colorScheme.onSurface)
        is Cell.T -> Text(c.text, style = style)
        Cell.E -> {}
    }
}
