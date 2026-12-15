package com.khazna.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.khazna.app.data.BoxKind
import com.khazna.app.domain.Currency
import com.khazna.app.domain.Ledger
import com.khazna.app.domain.Pair2
import com.khazna.app.ui.*
import com.khazna.app.ui.components.*
import java.time.LocalDate

data class Alert(val text: String, val route: String?)

fun alertsFor(s: Snapshot, now: Long = System.currentTimeMillis()): List<Alert> {
    val out = mutableListOf<Alert>()
    val today = Fmt.startOf(Fmt.localDate(now))
    s.openSessions.values.filter { it.openedAt < today }.forEach { se ->
        val b = s.box(se.boxId)
        out += Alert(Lang.t("الصندوق \"${b?.displayName()}\" لم يُقفل منذ ${Fmt.date(se.openedAt)}. أقفله وعدّ النقد.",
            "\"${b?.displayName()}\" was not closed since ${Fmt.date(se.openedAt)}. Close it and count the cash."), R.close(se.boxId))
    }
    val days = s.settings.floatAlertDays
    s.openFloats.filter { (now - it.issuedAt) / 86_400_000L > days }.forEach { f ->
        val age = (now - f.issuedAt) / 86_400_000L
        out += Alert(Lang.t("عهدة ${s.employee(f.employeeId)?.name} مفتوحة منذ ${Fmt.days(age)}. اطلب التسوية.",
            "${s.employee(f.employeeId)?.name}'s float has been open ${Fmt.days(age)}. Ask for settlement."), R.settle(f.id))
    }
    s.pettyBoxes.forEach { b ->
        val bal = s.balance(b.id).usd
        if (b.pettyTargetUsd > 0 && bal * 100 < b.pettyTargetUsd * s.settings.pettyLowPercent)
            out += Alert(Lang.t("النثرية منخفضة: ${Fmt.money(bal, Currency.USD)} من ${Fmt.money(b.pettyTargetUsd, Currency.USD)}. قم بالتغذية.",
                "Petty cash is low: ${Fmt.money(bal, Currency.USD)} of ${Fmt.money(b.pettyTargetUsd, Currency.USD)}. Top it up."), R.op("topup", box = b.id))
    }
    if (s.vouchers.isNotEmpty() && now - s.settings.lastBackupAt > 7 * 86_400_000L)
        out += Alert(Lang.t("لم تُؤخذ نسخة احتياطية منذ أكثر من 7 أيام. خذ نسخة الآن.", "No backup in over 7 days. Back up now."), R.SET_BACKUP)
    return out
}

@Composable
fun HomeScreen() {
    val nav = LocalNav.current
    val s = snapshotOrNull()
    Scaffold(
        topBar = {
            KTopBar(s?.settings?.companyName?.ifBlank { null } ?: tr("الخزنة", "Khazna"), actions = {
                IconButton(onClick = { nav.navigate(R.vouchers()) }) { Icon(Icons.Filled.ReceiptLong, tr("كل الحركات", "All movements")) }
            })
        },
        bottomBar = { HomeBottomBar() },
    ) { pad ->
        if (s == null) { Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return@Scaffold }
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            alertsFor(s).forEach { a -> item { InfoBanner(a.text, Icons.Filled.WarningAmber, warn = true, onClick = a.route?.let { { nav.navigate(it) } }) } }
            item { BoxCards(s) }
            item { QuickActions() }
            item { WhereIsMoney(s) }
            item { TodayCard(s) }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("آخر الحركات", "Latest movements"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { nav.navigate(R.vouchers()) }) { Text(tr("عرض الكل", "See all")) }
                }
            }
            val last = s.vouchers.takeLast(10).reversed()
            if (last.isEmpty()) item {
                EmptyState(Icons.Filled.Inbox, tr("لا حركات بعد", "No movements yet"),
                    tr("افتح الصندوق ثم سجّل أول سند قبض أو صرف.", "Open a box, then record your first receipt or payment."))
            }
            items(last, key = { it.id }) { v -> VoucherRow(v, s) { nav.navigate(R.voucher(v.id)) } }
        }
    }
}

@Composable
fun HomeBottomBar() {
    val nav = LocalNav.current
    NavigationBar {
        listOf(
            Triple(Icons.Filled.Home, tr("الرئيسية", "Home"), R.HOME),
            Triple(Icons.Filled.Groups, tr("الزبائن", "Customers"), R.CUSTOMERS),
            Triple(Icons.Filled.Badge, tr("الموظفون", "Employees"), R.EMPLOYEES),
            Triple(Icons.Filled.Assessment, tr("التقارير", "Reports"), R.REPORTS),
            Triple(Icons.Filled.Settings, tr("الإعدادات", "Settings"), R.SETTINGS),
        ).forEach { (icon, label, route) ->
            NavigationBarItem(
                selected = route == R.HOME, onClick = { if (route != R.HOME) nav.navigate(route) },
                icon = { Icon(icon, null) }, label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

@Composable
private fun BoxCards(s: Snapshot) {
    val nav = LocalNav.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        s.activeBoxes.forEach { b ->
            val bal = s.balance(b.id)
            val open = s.isOpen(b.id)
            Surface(
                onClick = { nav.navigate(R.box(b.id)) },
                shape = RoundedCornerShape(18.dp),
                color = if (b.kind == BoxKind.MAIN) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerLowest,
                contentColor = if (b.kind == BoxKind.MAIN) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                border = if (b.kind == BoxKind.MAIN) null else androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (b.kind == BoxKind.PETTY) Icons.Filled.Wallet else Icons.Filled.AccountBalance, null)
                        Spacer(Modifier.width(8.dp))
                        Text(b.displayName(), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Icon(if (open) Icons.Filled.LockOpen else Icons.Filled.Lock, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (open) tr("مفتوح", "Open") else tr("مقفل", "Closed"), style = MaterialTheme.typography.labelLarge)
                    }
                    Spacer(Modifier.height(8.dp))
                    MoneyText(bal.usd, Currency.USD, style = MaterialTheme.typography.displaySmall)
                    MoneyText(bal.lbp, Currency.LBP, style = MaterialTheme.typography.titleLarge)
                }
            }
        }
    }
}

@Composable
private fun QuickActions() {
    val nav = LocalNav.current
    var more by remember { mutableStateOf(false) }
    val main = listOf(
        Triple(Icons.Filled.Download, tr("قبض", "Receive"), "receipt"),
        Triple(Icons.Filled.Upload, tr("صرف", "Pay"), "payment"),
        Triple(Icons.Filled.Person, tr("سلفة", "Advance"), "advance"),
        Triple(Icons.Filled.Work, tr("عهدة", "Float"), "float"),
        Triple(Icons.Filled.SyncAlt, tr("تحويل", "Transfer"), "transfer"),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            main.forEach { (icon, label, op) -> ActionTile(icon, label, Modifier.weight(1f)) { nav.navigate(R.op(op)) } }
        }
        OutlinedButton(onClick = { more = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Icon(Icons.Filled.MoreHoriz, null); Spacer(Modifier.width(6.dp)); Text(tr("عمليات أخرى", "More operations"))
        }
    }
    if (more) MoreOpsSheet { more = false }
}

@Composable
fun ActionTile(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = modifier.height(88.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center, modifier = Modifier.padding(4.dp)) {
            Icon(icon, null, Modifier.size(28.dp))
            Spacer(Modifier.height(6.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoreOpsSheet(onDismiss: () -> Unit) {
    val nav = LocalNav.current
    val items = listOf(
        Triple(Icons.Filled.Undo, tr("سداد سلفة نقداً", "Advance repaid in cash"), R.op("repay")),
        Triple(Icons.Filled.RemoveCircleOutline, tr("خصم سلفة من الراتب", "Deduct advance from salary"), R.op("deduct")),
        Triple(Icons.Filled.Payments, tr("دفع راتب مع خصم سلفة", "Pay salary with deduction"), R.op("salary")),
        Triple(Icons.Filled.Autorenew, tr("تغذية النثرية", "Top up petty cash"), R.op("topup")),
        Triple(Icons.Filled.CurrencyExchange, tr("صرف عملة", "Currency exchange"), R.op("exchange")),
        Triple(Icons.Filled.AccountBalance, tr("إيداع في البنك", "Bank deposit"), R.op("bank")),
        Triple(Icons.Filled.Handshake, tr("تسليم للإدارة", "Handover to owner"), R.op("handover")),
        Triple(Icons.Filled.PostAdd, tr("إضافة مبلغ مستحق على زبون", "Add amount due"), R.op("due")),
        Triple(Icons.Filled.Work, tr("العهد المفتوحة", "Open floats"), R.FLOATS),
    )
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(bottom = 24.dp)) {
            items.forEach { (icon, label, route) ->
                ListItem(
                    headlineContent = { Text(label) }, leadingContent = { Icon(icon, null) },
                    modifier = Modifier.clickable { onDismiss(); nav.navigate(route) }.heightIn(min = 56.dp),
                )
            }
        }
    }
}

@Composable
private fun WhereIsMoney(s: Snapshot) {
    val nav = LocalNav.current
    val mainIds = s.activeBoxes.filter { it.kind != BoxKind.PETTY }
    val rows = buildList {
        mainIds.forEach { b -> add(Triple(b.displayName(), s.balance(b.id), R.box(b.id))) }
        s.pettyBoxes.forEach { b -> add(Triple(b.displayName(), s.balance(b.id), R.box(b.id))) }
        add(Triple(Lang.t("سلف لدى الموظفين", "Advances with employees"), s.advancesTotal, R.report("advances")))
        add(Triple(Lang.t("عهد مفتوحة لدى الموظفين", "Open floats with employees"), s.floatsTotal, R.FLOATS))
        add(Triple(Lang.t("ديون على الزبائن", "Owed by customers"), s.owedByCustomers, R.report("customers")))
    }
    val total = rows.fold(Pair2.ZERO) { a, r -> a + r.second }
    SectionCard(tr("وين المصاري؟", "Where is the money?")) {
        rows.forEachIndexed { i, (label, p, route) ->
            Row(Modifier.fillMaxWidth().clickable { nav.navigate(route) }.heightIn(min = 56.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    MoneyText(p.usd, Currency.USD, style = MaterialTheme.typography.titleMedium)
                    if (p.lbp != 0L) MoneyText(p.lbp, Currency.LBP, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.Filled.ChevronLeft.mirrored(), null, tint = MaterialTheme.colorScheme.outline)
            }
            if (i < rows.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        HorizontalDivider(thickness = 2.dp)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("المجموع", "Total"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                MoneyText(total.usd, Currency.USD, style = MaterialTheme.typography.titleLarge)
                MoneyText(total.lbp, Currency.LBP, style = MaterialTheme.typography.bodyLarge)
            }
        }
        val approx = total.usd + com.khazna.app.domain.Money.lbpToUsdCents(total.lbp, s.settings.rate)
        Text(tr("إجمالي تقريبي بالدولار: ", "Approximate total in USD: ") + Fmt.money(approx, Currency.USD) +
            tr(" (بسعر ${com.khazna.app.domain.Money.number(s.settings.rate, Currency.LBP)})", " (at ${com.khazna.app.domain.Money.number(s.settings.rate, Currency.LBP)})"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun TodayCard(s: Snapshot) {
    val today = LocalDate.now()
    val from = Fmt.startOf(today); val to = Fmt.endOf(today)
    val nav = LocalNav.current
    SectionCard(tr("اليوم", "Today"), trailing = { TextButton(onClick = { nav.navigate(R.report("where", "period=today")) }) { Text(tr("التفاصيل", "Details")) } }) {
        Row {
            Text("", Modifier.weight(1f))
            Text(tr("داخل", "In"), Modifier.weight(1.2f), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End)
            Text(tr("خارج", "Out"), Modifier.weight(1.2f), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End)
            Text(tr("الصافي", "Net"), Modifier.weight(1.2f), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End)
        }
        Currency.entries.forEach { c ->
            val (i, o) = Ledger.inOut(s.movements, c, from, to)
            Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(Fmt.cur(c), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Box(Modifier.weight(1.2f), contentAlignment = Alignment.CenterEnd) { MoneyText(i, c, signed = true, colored = true, style = MaterialTheme.typography.bodyMedium) }
                Box(Modifier.weight(1.2f), contentAlignment = Alignment.CenterEnd) { MoneyText(-o, c, signed = true, colored = true, style = MaterialTheme.typography.bodyMedium) }
                Box(Modifier.weight(1.2f), contentAlignment = Alignment.CenterEnd) { MoneyText(i - o, c, signed = true, style = MaterialTheme.typography.titleSmall) }
            }
        }
    }
}
