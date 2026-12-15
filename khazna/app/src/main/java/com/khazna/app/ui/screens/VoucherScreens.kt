package com.khazna.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.khazna.app.data.SessionStatus
import com.khazna.app.data.VoucherEntity
import com.khazna.app.data.VoucherStatus
import com.khazna.app.data.VoucherType
import com.khazna.app.domain.Currency
import com.khazna.app.domain.Money
import com.khazna.app.domain.WhereKey
import com.khazna.app.report.Share
import com.khazna.app.report.VoucherPrint
import com.khazna.app.ui.*
import com.khazna.app.ui.components.*
import com.khazna.app.ui.theme.LocalMoneyColors
import java.util.UUID

fun isClosedDay(v: VoucherEntity, s: Snapshot): Boolean {
    val sids = (s.movementsByVoucher[v.id].orEmpty().mapNotNull { it.sessionId } + listOfNotNull(v.sessionId)).distinct()
    if (sids.isEmpty()) return Fmt.localDate(v.createdAt).isBefore(java.time.LocalDate.now())
    return sids.any { id -> s.sessions.firstOrNull { it.id == id }?.status == SessionStatus.CLOSED }
}

@Composable
fun VoucherScreen(id: Long, fresh: Boolean) {
    val nav = LocalNav.current
    val vm = mainVM()
    val ctx = LocalContext.current
    var voidReason by remember { mutableStateOf<String?>(null) }
    var askReason by remember { mutableStateOf(false) }
    var askManager by remember { mutableStateOf(false) }
    val voidKey = remember { UUID.randomUUID().toString() }
    val s0 = snapshotOrNull()
    ListScreen(tr("السند", "Voucher"), actions = {
        val v = s0?.voucher(id)
        if (v != null) {
            IconButton(onClick = { Share.file(ctx, VoucherPrint.pdf(ctx, v, s0), "application/pdf") }) { Icon(Icons.Filled.PictureAsPdf, tr("مشاركة PDF", "Share PDF")) }
            IconButton(onClick = { Share.file(ctx, VoucherPrint.png(ctx, v, s0), "image/png") }) { Icon(Icons.Filled.Image, tr("مشاركة كصورة", "Share as image")) }
        }
    }) { s ->
        val v = s.voucher(id) ?: return@ListScreen
        val mc = LocalMoneyColors
        if (fresh) item { InfoBanner(tr("تم الحفظ برقم ${v.number}. يمكنك مشاركته على واتساب.", "Saved as ${v.number}. You can share it on WhatsApp."), Icons.Filled.CheckCircle) }
        item {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(v.type.label(), style = MaterialTheme.typography.titleLarge)
                        Text(v.number, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (v.status == VoucherStatus.VOIDED) StatusPill(tr("ملغى", "Voided"), false)
                }
                Spacer(Modifier.height(10.dp))
                MoneyText(v.amount, v.currency, style = MaterialTheme.typography.displaySmall)
                if (v.amount2 != null && v.currency2 != null && v.amount2 != 0L) MoneyText(v.amount2, v.currency2, style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(Fmt.dateTime(v.createdAt), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            SectionCard(tr("التفاصيل", "Details")) {
                s.box(v.boxId)?.let { LabeledRow(if (v.toBoxId != null) tr("من صندوق", "From box") else tr("الصندوق", "Box")) { Text(it.displayName()) } }
                s.box(v.toBoxId)?.let { LabeledRow(tr("إلى صندوق", "To box")) { Text(it.displayName()) } }
                s.customer(v.customerId)?.let { c -> LabeledRow(tr("الزبون", "Customer"), onClick = { nav.navigate(R.customer(c.id)) }) { Text(c.name) } }
                s.employee(v.employeeId)?.let { e -> LabeledRow(tr("الموظف", "Employee"), onClick = { nav.navigate(R.employee(e.id)) }) { Text(e.name) } }
                v.payee?.let { LabeledRow(tr("الطرف", "Party")) { Text(it) } }
                s.category(v.categoryId)?.let { LabeledRow(tr("الفئة", "Category")) { Text(it.name) } }
                v.invoiceRef?.let { LabeledRow(tr("رقم الفاتورة", "Invoice")) { Text(it) } }
                v.description?.let { LabeledRow(tr("البيان", "Description")) { Text(it) } }
                LabeledRow(tr("سعر الصرف المحفوظ", "Saved rate")) { Text(Money.number(v.rate, Currency.LBP)) }
                v.voidReason?.let { LabeledRow(tr("سبب الإلغاء", "Void reason")) { Text(it) } }
                v.voidedById?.let { vid -> s.voucher(vid)?.let { vv -> LabeledRow(tr("أُلغي بالسند", "Voided by"), onClick = { nav.navigate(R.voucher(vv.id)) }) { Text(vv.number) } } }
                v.voidOfId?.let { oid -> s.voucher(oid)?.let { ov -> LabeledRow(tr("يلغي السند", "Voids"), onClick = { nav.navigate(R.voucher(ov.id)) }) { Text(ov.number) } } }
            }
        }
        val moves = s.movementsByVoucher[v.id].orEmpty()
        if (moves.isNotEmpty()) item {
            SectionCard(tr("حركة النقد", "Cash movement")) {
                moves.forEach { m ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        FlowArrow(m.amount > 0, 28.dp); Spacer(Modifier.width(10.dp))
                        Text(s.box(m.boxId)?.displayName() ?: "", modifier = Modifier.weight(1f))
                        MoneyText(m.amount, m.currency, signed = true, colored = true)
                    }
                }
            }
        } else item { InfoBanner(tr("قيد بدون نقد: لم يدخل أو يخرج أي مبلغ من الصناديق.", "Cashless entry: no cash entered or left any box.")) }
        val lines = s.expenses.filter { it.voucherId == v.id }
        if (lines.isNotEmpty() && v.type == VoucherType.FLOAT_SETTLE) item {
            SectionCard(tr("المشتريات", "Purchases")) {
                lines.forEach { l -> LabeledRow((s.category(l.categoryId)?.name ?: tr("بدون فئة", "No category")) + (l.description?.let { " · $it" } ?: "")) { MoneyText(l.amount, l.currency) } }
            }
        }
        val photos = (listOfNotNull(v.photoPath) + lines.mapNotNull { it.photoPath }).distinct()
        photos.forEach { p -> item {
            val bmp = remember(p) { Photos.thumbnail(ctx, p, 800) }
            if (bmp != null) Image(bmp.asImageBitmap(), null, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)))
        } }
        val voidable = v.status == VoucherStatus.ACTIVE && v.type !in listOf(VoucherType.VOID, VoucherType.ADJUSTMENT, VoucherType.OPENING)
        if (voidable) item {
            OutlinedButton(onClick = { askReason = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                Icon(Icons.Filled.Block, null); Spacer(Modifier.width(6.dp)); Text(tr("إلغاء السند", "Void voucher"))
            }
            Text(tr("لا يُحذف أي سند. الإلغاء يُنشئ سنداً معاكساً ويبقى الاثنان ظاهرين ومرتبطين.",
                "Nothing is deleted. Voiding creates an opposite voucher; both stay visible and linked."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        }
    }
    val s = s0 ?: return
    val v = s.voucher(id) ?: return
    fun doVoid(managerOk: Boolean) {
        val r = voidReason ?: return
        vm.run({ vv: VoucherEntity -> voidReason = null; nav.popBackStack(); nav.navigate(R.voucher(vv.id, true)) }) { void(voidKey, v.id, r, managerOk) }
    }
    if (askReason) TextInputDialog(
        title = tr("إلغاء ${v.number}", "Void ${v.number}"), label = tr("سبب الإلغاء", "Reason"), confirm = tr("إلغاء السند", "Void"),
        body = if (isClosedDay(v, s)) tr("هذا السند من يوم مقفل، سيُطلب رمز المدير.", "This voucher is from a closed day; the manager PIN is needed.") else null,
        onDismiss = { askReason = false },
        onConfirm = { r -> askReason = false; voidReason = r; if (isClosedDay(v, s)) askManager = true else doVoid(false) },
    )
    if (askManager) ManagerPinDialog(s.settings.map["mgr_hash"], tr("إلغاء سند من يوم مقفل", "Void a voucher from a closed day"),
        onOk = { askManager = false; doVoid(true) }, onDismiss = { askManager = false; voidReason = null })
}

/** Parses "k=v&k=v" route arguments. */
fun parseArgs(a: String): Map<String, String> = a.split('&').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()

@Composable
fun VouchersScreen(filter: String) {
    val nav = LocalNav.current
    val args = remember(filter) { parseArgs(filter) }
    var q by remember { mutableStateOf("") }
    var type by remember { mutableStateOf<VoucherType?>(null) }
    val where = args["where"]?.let { k -> WhereKey.entries.firstOrNull { it.name == k } }
    val from = args["from"]?.toLongOrNull() ?: Long.MIN_VALUE
    val to = args["to"]?.toLongOrNull() ?: Long.MAX_VALUE
    val boxes = args["boxes"]?.split(',')?.mapNotNull { it.toLongOrNull() }?.toSet()
    val cur = args["cur"]?.let { Currency.valueOf(it) }
    ListScreen(where?.label(Lang.isAr) ?: tr("كل الحركات", "All movements")) { s ->
        item {
            OutlinedTextField(q, { q = it }, leadingIcon = { Icon(Icons.Filled.Search, null) }, singleLine = true,
                placeholder = { Text(tr("رقم السند أو الاسم", "Voucher number or name")) }, modifier = Modifier.fillMaxWidth())
        }
        if (where == null) item {
            val types = s.vouchers.map { it.type }.distinct()
            ChoiceChips(types, type, { it.label() }, { t -> type = if (type == t) null else t })
        }
        var list = s.vouchers.reversed().filter { it.createdAt in from until to }
        if (where != null) {
            val ids = s.movements.filter { m -> m.kind in where.kinds && m.createdAt in from until to && (boxes == null || m.boxId in boxes) && (cur == null || m.currency == cur) }
                .map { it.voucherId }.toMutableSet()
            if (where == WhereKey.EXPENSES || where == WhereKey.FLOATS) ids += s.expenses.filter { it.source == com.khazna.app.data.ExpenseSource.FLOAT && it.createdAt in from until to && (cur == null || it.currency == cur) }.map { it.voucherId }
            list = list.filter { it.id in ids }
        }
        if (type != null) list = list.filter { it.type == type }
        if (q.isNotBlank()) list = list.filter { v -> v.number.contains(q, true) || (voucherParty(v, s)?.contains(q, true) == true) || (v.description?.contains(q, true) == true) }
        if (list.isEmpty()) item { EmptyState(Icons.Filled.SearchOff, tr("لا نتائج", "No results")) }
        items(list, key = { it.id }) { v -> VoucherRow(v, s) { nav.navigate(R.voucher(v.id)) } }
    }
}
