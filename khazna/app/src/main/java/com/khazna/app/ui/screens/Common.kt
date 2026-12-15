package com.khazna.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SyncAlt
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.khazna.app.data.VoucherEntity
import com.khazna.app.data.VoucherStatus
import com.khazna.app.data.VoucherType
import com.khazna.app.domain.Currency
import com.khazna.app.ui.*
import com.khazna.app.ui.components.FlowArrow
import com.khazna.app.ui.components.KTopBar
import com.khazna.app.ui.components.MoneyText
import com.khazna.app.ui.components.StatusPill

@Composable
fun mainVM(): MainVM = viewModel(viewModelStoreOwner = LocalActivityOwner.current)

@Composable
fun snapshotOrNull(): Snapshot? { val s by mainVM().snapshot.collectAsState(); return s }

/** Standard screen: top bar + scrolling list content with comfortable padding. */
@Composable
fun ListScreen(
    title: String,
    onBack: (() -> Unit)? = { },
    actions: @Composable RowScope.() -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    fab: @Composable () -> Unit = {},
    content: LazyListScope.(Snapshot) -> Unit,
) {
    val nav = LocalNav.current
    val s = snapshotOrNull()
    Scaffold(
        topBar = { KTopBar(title, onBack = onBack?.let { { nav.popBackStack(); Unit } }, actions = actions) },
        bottomBar = bottomBar, floatingActionButton = fab,
    ) { pad ->
        if (s == null) Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content(s) }
    }
}

/** Who/what a voucher is about, for list rows. */
fun voucherParty(v: VoucherEntity, s: Snapshot): String? = when {
    v.customerId != null -> s.customer(v.customerId)?.name
    v.employeeId != null -> s.employee(v.employeeId)?.name
    v.type == VoucherType.TRANSFER -> Lang.t("من ${s.box(v.boxId)?.displayName()} إلى ${s.box(v.toBoxId)?.displayName()}",
        "${s.box(v.boxId)?.displayName()} → ${s.box(v.toBoxId)?.displayName()}")
    v.payee != null -> v.payee
    v.categoryId != null -> s.category(v.categoryId)?.name
    else -> v.description
}

@Composable
fun VoucherRow(v: VoucherEntity, s: Snapshot, boxId: Long? = null, onClick: () -> Unit) {
    val net = if (boxId != null) {
        val l = s.movementsByVoucher[v.id].orEmpty().filter { it.boxId == boxId }
        l.filter { it.currency == Currency.USD }.sumOf { it.amount } to l.filter { it.currency == Currency.LBP }.sumOf { it.amount }
    } else s.voucherNet[v.id].let { (it?.usd ?: 0L) to (it?.lbp ?: 0L) }
    val primary = if (net.first != 0L) net.first to Currency.USD else if (net.second != 0L) net.second to Currency.LBP else null
    val second = if (net.first != 0L && net.second != 0L) net.second to Currency.LBP else null
    val voided = v.status == VoucherStatus.VOIDED
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 64.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            v.type == VoucherType.VOID -> Icon(Icons.Filled.Block, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.outline)
            primary == null && v.type == VoucherType.TRANSFER -> Icon(Icons.Filled.SyncAlt, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
            primary == null -> Icon(Icons.Filled.Description, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.secondary)
            else -> FlowArrow(primary.first > 0)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                v.type.label() + (voucherParty(v, s)?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                textDecoration = if (voided) TextDecoration.LineThrough else null,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${v.number} · ${Fmt.dateTime(v.createdAt)}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                if (voided) { Spacer(Modifier.width(6.dp)); StatusPill(tr("ملغى", "Voided"), false) }
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            if (primary != null) MoneyText(primary.first, primary.second, signed = true, colored = true, style = MaterialTheme.typography.titleMedium)
            else MoneyText(v.amount, v.currency, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (second != null) MoneyText(second.first, second.second, signed = true, colored = true, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
