package com.khazna.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.khazna.app.data.BoxKind
import com.khazna.app.data.SessionStatus
import com.khazna.app.domain.CountLine
import com.khazna.app.domain.Currency
import com.khazna.app.domain.Ledger
import com.khazna.app.domain.Money
import com.khazna.app.ui.*
import com.khazna.app.ui.components.*
import com.khazna.app.ui.theme.LocalMoneyColors

@Composable
fun BoxDetailScreen(boxId: Long) {
    val nav = LocalNav.current
    val vm = mainVM()
    var reopenFor by remember { mutableStateOf<Long?>(null) }
    var reopenReason by remember { mutableStateOf<String?>(null) }
    val s0 = snapshotOrNull()
    ListScreen(s0?.box(boxId)?.displayName() ?: "") { s ->
        val box = s.box(boxId) ?: return@ListScreen
        val bal = s.balance(boxId)
        val session = s.openSessions[boxId]
        item {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("الرصيد الذي يجب أن يكون في الصندوق", "Cash that should be in the box"), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    if (session != null) StatusPill(tr("مفتوح", "Open"), true) else StatusPill(tr("مقفل", "Closed"), null)
                }
                Spacer(Modifier.height(6.dp))
                MoneyText(bal.usd, Currency.USD, style = MaterialTheme.typography.displaySmall)
                MoneyText(bal.lbp, Currency.LBP, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Text(
                    if (session != null) tr("مفتوح منذ ", "Open since ") + Fmt.dateTime(session.openedAt)
                    else tr("افتح الصندوق قبل تسجيل أي حركة.", "Open the box before entering any movement."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                if (session != null) PrimaryButton(tr("إقفال الصندوق", "Close box"), { nav.navigate(R.close(boxId)) }, icon = Icons.Filled.Lock)
                else PrimaryButton(tr("فتح الصندوق", "Open box"), { nav.navigate(R.open(boxId)) }, icon = Icons.Filled.LockOpen)
            }
        }
        if (box.kind == BoxKind.PETTY) item {
            val suggestion = Ledger.topUpSuggestion(box.pettyTargetUsd, bal.usd)
            SectionCard(tr("النثرية", "Petty cash")) {
                LabeledRow(tr("المبلغ الثابت", "Target amount")) { MoneyText(box.pettyTargetUsd, Currency.USD) }
                LabeledRow(tr("المطلوب لإعادة التغذية", "Needed to top up")) { MoneyText(suggestion, Currency.USD) }
                if (suggestion > 0) OutlinedButton(onClick = { nav.navigate(R.op("topup", box = boxId)) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(Icons.Filled.Autorenew, null); Spacer(Modifier.width(6.dp)); Text(tr("تغذية النثرية", "Top up petty cash"))
                }
            }
        }
        val sessions = s.sessions.filter { it.boxId == boxId }.take(10)
        if (sessions.isNotEmpty()) item {
            SectionCard(tr("الجلسات", "Sessions")) {
                sessions.forEachIndexed { i, se ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(Fmt.dateTime(se.openedAt) + (se.closedAt?.let { " → " + Fmt.time(it) } ?: ""), style = MaterialTheme.typography.bodyMedium)
                            if (se.status == SessionStatus.CLOSED) {
                                val d = (se.closeCountedUsd ?: 0) - (se.closeExpectedUsd ?: 0)
                                val dl = (se.closeCountedLbp ?: 0) - (se.closeExpectedLbp ?: 0)
                                Text(diffLabel(d, dl), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (se.reopenCount > 0) Text(tr("أُعيد فتحها ${se.reopenCount} مرة", "Reopened ${se.reopenCount}×"), style = MaterialTheme.typography.bodySmall, color = LocalMoneyColors.current.warn)
                        }
                        if (se.status == SessionStatus.CLOSED) {
                            IconButton(onClick = { nav.navigate(R.report("daily", "session=${se.id}")) }) { Icon(Icons.Filled.Description, tr("التقرير اليومي", "Daily report")) }
                            if (i == 0 && session == null) IconButton(onClick = { reopenFor = se.id }) { Icon(Icons.Filled.LockReset, tr("إعادة فتح", "Reopen")) }
                        } else StatusPill(tr("مفتوحة", "Open"), true)
                    }
                    if (i < sessions.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
        item { Text(tr("حركات الصندوق", "Box movements"), style = MaterialTheme.typography.titleMedium) }
        val vs = s.vouchers.filter { v -> s.movementsByVoucher[v.id].orEmpty().any { it.boxId == boxId } }.reversed().take(100)
        if (vs.isEmpty()) item { EmptyState(Icons.Filled.Inbox, tr("لا حركات بعد", "No movements yet")) }
        items(vs, key = { it.id }) { v -> VoucherRow(v, s, boxId) { nav.navigate(R.voucher(v.id)) } }
    }
    val st = s0
    if (reopenFor != null && reopenReason == null) TextInputDialog(
        title = tr("إعادة فتح الجلسة", "Reopen session"), label = tr("السبب", "Reason"), confirm = tr("متابعة", "Continue"),
        body = tr("ستُسجَّل إعادة الفتح في سجل النشاط وتحتاج رمز المدير.", "Reopening is logged and needs the manager PIN."),
        onConfirm = { reopenReason = it }, onDismiss = { reopenFor = null },
    )
    if (reopenFor != null && reopenReason != null && st != null) ManagerPinDialog(
        st.settings.map["mgr_hash"], tr("إعادة فتح جلسة مقفلة", "Reopen a locked session"),
        onOk = { val id = reopenFor!!; val r = reopenReason!!; reopenFor = null; reopenReason = null; vm.run { reopenSession(id, r, true) } },
        onDismiss = { reopenFor = null; reopenReason = null },
    )
}

fun diffLabel(usd: Long, lbp: Long): String {
    if (usd == 0L && lbp == 0L) return Lang.t("مطابق", "Match")
    val parts = mutableListOf<String>()
    for ((a, c) in listOf(usd to Currency.USD, lbp to Currency.LBP)) {
        if (a < 0) parts += Lang.t("عجز ", "Short ") + Fmt.money(-a, c)
        if (a > 0) parts += Lang.t("زيادة ", "Over ") + Fmt.money(a, c)
    }
    return parts.joinToString(" · ")
}

/** Open or close a box: count by denomination (or enter totals), see expected vs counted, explain any difference. */
@Composable
fun CountScreen(boxId: Long, closing: Boolean) {
    val nav = LocalNav.current
    val vm = mainVM()
    val s = snapshotOrNull() ?: return
    val box = s.box(boxId) ?: return
    val busy by vm.busy.collectAsState()
    val bal = s.balance(boxId)
    var byDenom by rememberSaveable { mutableStateOf(closing) }
    val qty = remember { mutableStateMapOf<String, String>() }
    var totalUsd by rememberSaveable { mutableStateOf(if (closing) "" else Money.number(bal.usd, Currency.USD).replace(",", "")) }
    var totalLbp by rememberSaveable { mutableStateOf(if (closing) "" else bal.lbp.toString()) }
    var note by rememberSaveable { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var noteError by remember { mutableStateOf(false) }

    fun counted(c: Currency): Long = if (byDenom) s.settings.denominations(c).sumOf { d -> d * (qty["${c.name}$d"]?.toLongOrNull() ?: 0L) }
    else Money.parse(if (c == Currency.USD) totalUsd else totalLbp, c) ?: 0L
    val cUsd = counted(Currency.USD); val cLbp = counted(Currency.LBP)
    val dUsd = cUsd - bal.usd; val dLbp = cLbp - bal.lbp
    val hasDiff = dUsd != 0L || dLbp != 0L

    Scaffold(topBar = {
        KTopBar((if (closing) tr("إقفال ", "Close ") else tr("فتح ", "Open ")) + box.displayName(), onBack = { nav.popBackStack() })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionCard(if (closing) tr("المتوقع حسب الحركات", "Expected from movements") else tr("المتوقع (آخر جرد عند الإقفال)", "Expected (last closing count)")) {
                BalancePair(bal.usd, bal.lbp)
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(byDenom, { byDenom = true }, SegmentedButtonDefaults.itemShape(0, 2), Modifier.heightIn(min = 48.dp)) { Text(tr("عدّ بالفئات", "Count notes")) }
                SegmentedButton(!byDenom, { byDenom = false }, SegmentedButtonDefaults.itemShape(1, 2), Modifier.heightIn(min = 48.dp)) { Text(tr("إدخال المجموع", "Enter total")) }
            }
            if (!byDenom && !closing) InfoBanner(tr("إذا كان المبلغ الموجود مطابقاً، اضغط \"فتح\" مباشرة.", "If the cash matches, just tap Open."))
            for (c in Currency.entries) {
                SectionCard(if (c == Currency.USD) tr("دولار أميركي", "US dollars") else tr("ليرة لبنانية", "Lebanese pounds")) {
                    if (byDenom) {
                        s.settings.denominations(c).forEach { d ->
                            val k = "${c.name}$d"
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                Text(Money.format(d, c, Lang.isAr).replace(".00", ""), modifier = Modifier.width(120.dp),
                                    style = MaterialTheme.typography.titleSmall.copy(textDirection = TextDirection.Ltr))
                                Text("×", modifier = Modifier.padding(horizontal = 8.dp))
                                OutlinedTextField(
                                    qty[k] ?: "", { v -> if (v.length <= 6 && v.all(Char::isDigit)) qty[k] = v },
                                    singleLine = true, modifier = Modifier.width(96.dp),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    textStyle = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Ltr),
                                )
                                Spacer(Modifier.weight(1f))
                                MoneyText(d * (qty[k]?.toLongOrNull() ?: 0L), c, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                        HorizontalDivider(Modifier.padding(vertical = 6.dp))
                    } else {
                        AmountField(if (c == Currency.USD) totalUsd else totalLbp, { if (c == Currency.USD) totalUsd = it else totalLbp = it },
                            c, tr("المبلغ المعدود", "Counted amount"))
                    }
                    val diff = if (c == Currency.USD) dUsd else dLbp
                    LabeledRow(tr("المعدود", "Counted")) { MoneyText(counted(c), c, style = MaterialTheme.typography.titleLarge) }
                    LabeledRow(tr("الفرق", "Difference")) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            MoneyText(diff, c, signed = true, colored = true)
                            Spacer(Modifier.width(8.dp))
                            StatusPill(when { diff == 0L -> tr("مطابق", "Match"); diff < 0 -> tr("عجز", "Short"); else -> tr("زيادة", "Over") },
                                if (diff == 0L) true else if (diff < 0) false else null)
                        }
                    }
                }
            }
            if (hasDiff) {
                OutlinedTextField(note, { note = it; noteError = false }, label = { Text(tr("سبب الفرق (إلزامي)", "Reason for the difference (required)")) },
                    isError = noteError, supportingText = { if (noteError) Text(tr("اكتب سبب الفرق قبل الحفظ.", "Write the reason before saving.")) },
                    modifier = Modifier.fillMaxWidth(), minLines = 2)
                InfoBanner(tr("سيُسجَّل الفرق كحركة مستقلة ليبدأ الرصيد من المبلغ المعدود فعلاً.",
                    "The difference is posted as its own movement so the balance matches the real count."), warn = true)
            }
            PrimaryButton(if (closing) tr("إقفال الصندوق", "Close box") else tr("فتح الصندوق", "Open box"), {
                if (hasDiff && note.isBlank()) noteError = true else confirm = true
            }, icon = if (closing) Icons.Filled.Lock else Icons.Filled.LockOpen)
            Spacer(Modifier.height(24.dp))
        }
    }
    if (confirm) ConfirmSheet(
        title = if (closing) tr("تأكيد الإقفال", "Confirm closing") else tr("تأكيد الفتح", "Confirm opening"),
        rows = listOf(
            ConfirmRow(tr("الصندوق", "Box"), box.displayName()),
            ConfirmRow(tr("المعدود بالدولار", "Counted USD"), Fmt.money(cUsd, Currency.USD), true, ltr = true),
            ConfirmRow(tr("المعدود بالليرة", "Counted LBP"), Fmt.money(cLbp, Currency.LBP), ltr = true),
            ConfirmRow(tr("النتيجة", "Result"), diffLabel(dUsd, dLbp)),
        ),
        warning = if (closing) tr("بعد الإقفال تُقفل الجلسة ولا يمكن فتحها إلا برمز المدير.", "After closing, only the manager PIN can reopen the session.") else null,
        busy = busy, onDismiss = { confirm = false },
        onConfirm = {
            val counts = if (byDenom) Currency.entries.flatMap { c -> s.settings.denominations(c).mapNotNull { d ->
                qty["${c.name}$d"]?.toLongOrNull()?.takeIf { it > 0 }?.let { CountLine(c, d, it) } } } else emptyList()
            if (closing) vm.run({ r: com.khazna.app.domain.CloseResult -> confirm = false; nav.popBackStack(); nav.navigate(R.report("daily", "session=${r.session.id}&share=1")) }) {
                closeSession(boxId, cUsd, cLbp, note, counts)
            } else vm.run({ _: Any -> confirm = false; nav.popBackStack() }) { openSession(boxId, cUsd, cLbp, note, counts) }
        },
    )
}
