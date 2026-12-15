package com.khazna.app.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khazna.app.domain.Currency
import com.khazna.app.domain.Money
import com.khazna.app.ui.Fmt
import com.khazna.app.ui.Lang
import com.khazna.app.ui.theme.LocalMoneyColors
import com.khazna.app.ui.tr

// ------------------------------------------------------------------ money

/** Amount with optional sign and colour. Colour is never the only signal: sign/arrow always shown. */
@Composable
fun MoneyText(
    amount: Long,
    currency: Currency,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    signed: Boolean = false,
    colored: Boolean = false,
    color: Color = Color.Unspecified,
) {
    val mc = LocalMoneyColors.current
    val c = when {
        color != Color.Unspecified -> color
        colored && amount > 0 -> mc.inColor
        colored && amount < 0 -> mc.outColor
        else -> LocalContentColor.current
    }
    Text(
        Fmt.money(amount, currency, signed),
        modifier = modifier,
        style = style.copy(textDirection = TextDirection.Ltr, fontFeatureSettings = "tnum"),
        color = c, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

/** Small round arrow: down-into-box for money in, up-out-of-box for money out. */
@Composable
fun FlowArrow(isIn: Boolean, size: Dp = 32.dp) {
    val mc = LocalMoneyColors.current
    Box(
        Modifier.size(size).clip(CircleShape).background(if (isIn) mc.inBg else mc.outBg)
            .semantics { contentDescription = if (isIn) Lang.t("داخل", "In") else Lang.t("خارج", "Out") },
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (isIn) Icons.Filled.SouthWest else Icons.Filled.NorthEast, null, tint = if (isIn) mc.inColor else mc.outColor, modifier = Modifier.size(size * 0.55f))
    }
}

@Composable
fun BalancePair(usd: Long, lbp: Long, style: TextStyle = MaterialTheme.typography.titleLarge, modifier: Modifier = Modifier, colored: Boolean = false) {
    Column(modifier) {
        MoneyText(usd, Currency.USD, style = style, colored = colored)
        MoneyText(lbp, Currency.LBP, style = style.copy(fontSize = style.fontSize * 0.82f), colored = colored,
            color = if (colored) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ------------------------------------------------------------------ layout

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KTopBar(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("رجوع", "Back")) }
        },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
    )
}

@Composable
fun SectionCard(
    title: String? = null,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(16.dp)) {
            if (title != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    trailing?.invoke()
                }
                Spacer(Modifier.height(8.dp))
            }
            content()
        }
    }
}

@Composable
fun LabeledRow(label: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, value: @Composable () -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        value()
        if (onClick != null) Icon(Icons.Filled.ChevronLeft.mirrored(), null, tint = MaterialTheme.colorScheme.outline)
    }
}

/** ChevronLeft in RTL points "forward"; in LTR use ChevronRight. */
@Composable
fun ImageVector.mirrored(): ImageVector = if (LocalLayoutDirection.current == LayoutDirection.Rtl) Icons.Filled.ChevronLeft else Icons.Filled.ChevronRight

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String? = null, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
            Icon(icon, null, modifier = Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (body != null) {
            Spacer(Modifier.height(6.dp))
            Text(body, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (action != null) { Spacer(Modifier.height(16.dp)); action() }
    }
}

@Composable
fun StatusPill(text: String, positive: Boolean?, modifier: Modifier = Modifier) {
    val mc = LocalMoneyColors.current
    val (bg, fg) = when (positive) {
        true -> mc.inBg to mc.inColor
        false -> mc.outBg to mc.outColor
        null -> mc.warnBg to mc.warn
    }
    Text(text, modifier = modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 10.dp, vertical = 3.dp),
        color = fg, style = MaterialTheme.typography.labelMedium)
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null) {
    Button(onClick = onClick, enabled = enabled, modifier = modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(14.dp)) {
        if (icon != null) { Icon(icon, null); Spacer(Modifier.width(8.dp)) }
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

// ------------------------------------------------------------------ amount entry

/** Appends a key to a raw amount string, respecting the currency's decimals. */
fun keypadInput(raw: String, key: String, currency: Currency): String {
    val next = when (key) {
        "⌫" -> raw.dropLast(1)
        "." -> if (currency.minorDigits == 0 || raw.contains('.')) raw else (raw.ifEmpty { "0" } + ".")
        "000" -> if (raw.isEmpty()) raw else raw + "000"
        else -> if (raw == "0") key else raw + key
    }
    val dot = next.indexOf('.')
    if (dot >= 0 && next.length - dot - 1 > currency.minorDigits) return raw
    if (next.replace(".", "").length > 13) return raw
    return next
}

/** Groups the integer part of a raw amount for display: "1234.5" → "1,234.5". */
fun displayRaw(raw: String): String {
    if (raw.isEmpty()) return "0"
    val parts = raw.split('.')
    val p = Money.number(parts[0].ifEmpty { "0" }.toLong(), Currency.LBP)
    return if (parts.size > 1) p + "." + parts[1] else p
}

@Composable
fun CurrencyToggle(selected: Currency, onSelect: (Currency) -> Unit, modifier: Modifier = Modifier) {
    SingleChoiceSegmentedButtonRow(modifier) {
        Currency.entries.forEachIndexed { i, c ->
            SegmentedButton(
                selected = selected == c, onClick = { onSelect(c) },
                shape = SegmentedButtonDefaults.itemShape(i, Currency.entries.size),
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(if (c == Currency.USD) "USD $" else tr("ل.ل", "LBP"), style = MaterialTheme.typography.labelLarge) }
        }
    }
}

/** The big amount display with the currency toggle beside it. */
@Composable
fun AmountDisplay(raw: String, currency: Currency, onCurrency: ((Currency) -> Unit)?, label: String, error: String? = null) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                displayRaw(raw), modifier = Modifier.weight(1f).semantics { contentDescription = label },
                style = MaterialTheme.typography.displayMedium.copy(
                    textDirection = TextDirection.Ltr, fontFeatureSettings = "tnum",
                    fontSize = if (displayRaw(raw).length > 9) 34.sp else 44.sp,
                ),
                maxLines = 1, color = if (raw.isEmpty()) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                // the figure sits at the reading start: right in Arabic, left in English
                textAlign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextAlign.Right else TextAlign.Left,
            )
            if (onCurrency != null) CurrencyToggle(currency, onCurrency)
            else Text(Fmt.curShort(currency), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AmountKeypad(raw: String, currency: Currency, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf(if (currency.minorDigits == 0) "000" else ".", "0", "⌫"))
    // Phone keypads read left-to-right even in Arabic.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { key ->
                        Surface(
                            modifier = Modifier.weight(1f).height(58.dp).clip(RoundedCornerShape(14.dp))
                                .combinedClickable(
                                    onClick = { onChange(keypadInput(raw, key, currency)) },
                                    onLongClick = { if (key == "⌫") onChange("") },
                                )
                                .semantics { contentDescription = if (key == "⌫") Lang.t("مسح", "Delete") else key },
                            color = if (key == "⌫") MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (key == "⌫") Icon(Icons.Filled.Backspace, null)
                                else Text(key, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Medium))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A compact amount text field (system keyboard) for secondary amounts. */
@Composable
fun AmountField(value: String, onValue: (String) -> Unit, currency: Currency, label: String, modifier: Modifier = Modifier, isError: Boolean = false) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> if (v.isEmpty() || Money.parse(v, currency) != null) onValue(v) },
        label = { Text(label) },
        suffix = { Text(Fmt.curShort(currency)) },
        singleLine = true, isError = isError,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        textStyle = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Ltr, fontFeatureSettings = "tnum"),
        modifier = modifier.fillMaxWidth(),
    )
}

// ------------------------------------------------------------------ choices

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChoiceChips(items: List<T>, selected: T?, label: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEach { item ->
            FilterChip(
                selected = item == selected, onClick = { onSelect(item) },
                label = { Text(label(item), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = if (item == selected) ({ Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) }) else null,
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
    }
}

/** Search + recent-first chips. [onAdd] adds a new person with the typed name. */
@Composable
fun <T> PersonPicker(
    items: List<T>,
    selected: T?,
    name: (T) -> String,
    onSelect: (T) -> Unit,
    label: String,
    onAdd: ((String) -> Unit)? = null,
    subtitle: ((T) -> String?)? = null,
) {
    var q by remember { mutableStateOf("") }
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        if (items.size > 6 || onAdd != null) {
            OutlinedTextField(
                q, { q = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                placeholder = { Text(tr("ابحث بالاسم أو أضف جديداً", "Search or add new")) },
            )
            Spacer(Modifier.height(6.dp))
        }
        val filtered = items.filter { q.isBlank() || name(it).contains(q.trim(), ignoreCase = true) }.take(8)
        ChoiceChips(filtered, selected, { p -> name(p) + (subtitle?.invoke(p)?.let { " · $it" } ?: "") }, onSelect)
        if (onAdd != null && q.isNotBlank() && items.none { name(it).equals(q.trim(), true) }) {
            TextButton(onClick = { onAdd(q.trim()); q = "" }, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Filled.PersonAdd, null); Spacer(Modifier.width(6.dp))
                Text(tr("إضافة \"${q.trim()}\"", "Add \"${q.trim()}\""))
            }
        }
        if (filtered.isEmpty() && onAdd == null) Text(tr("لا يوجد أحد بعد. أضفه من القائمة.", "Nobody yet. Add from the list."),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ------------------------------------------------------------------ confirmation

data class ConfirmRow(val label: String, val value: String, val emphasis: Boolean = false, val ltr: Boolean = false)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmSheet(title: String, rows: List<ConfirmRow>, busy: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit, warning: String? = null) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, sheetState = state) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(12.dp))
            rows.forEach { r ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(r.label, modifier = Modifier.weight(0.45f), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        r.value, modifier = Modifier.weight(0.55f),
                        style = (if (r.emphasis) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium)
                            .copy(textDirection = if (r.ltr) TextDirection.Ltr else TextDirection.Content, fontFeatureSettings = "tnum"),
                        textAlign = TextAlign.End,
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            if (warning != null) {
                Spacer(Modifier.height(8.dp))
                Text(warning, color = LocalMoneyColors.current.warn, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.weight(1f).height(56.dp), shape = RoundedCornerShape(14.dp)) {
                    Text(tr("تعديل", "Edit"))
                }
                Button(onClick = onConfirm, enabled = !busy, modifier = Modifier.weight(1.6f).height(56.dp), shape = RoundedCornerShape(14.dp)) {
                    if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    else { Icon(Icons.Filled.Check, null); Spacer(Modifier.width(6.dp)); Text(tr("تأكيد وحفظ", "Confirm & save"), style = MaterialTheme.typography.titleMedium) }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ PIN

@Composable
fun PinPad(onComplete: (String) -> Unit, error: String?, minLength: Int = 4, maxLength: Int = 8, title: String, modifier: Modifier = Modifier) {
    var pin by remember { mutableStateOf("") }
    LaunchedEffect(error) { if (error != null) pin = "" }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.heightIn(min = 20.dp)) {
            repeat(maxOf(pin.length, minLength)) { i ->
                Box(Modifier.size(16.dp).clip(CircleShape).then(
                    if (i < pin.length) Modifier.background(MaterialTheme.colorScheme.primary)
                    else Modifier.border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(error ?: " ", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        val keys = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", "✓"))
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Column(Modifier.widthIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                keys.forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { k ->
                            val enabled = k != "✓" || pin.length >= minLength
                            FilledTonalButton(
                                onClick = {
                                    when (k) {
                                        "⌫" -> pin = pin.dropLast(1)
                                        "✓" -> onComplete(pin)
                                        else -> if (pin.length < maxLength) pin += k
                                    }
                                },
                                enabled = enabled,
                                modifier = Modifier.weight(1f).height(60.dp),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                when (k) {
                                    "⌫" -> Icon(Icons.Filled.Backspace, tr("مسح", "Delete"))
                                    "✓" -> Icon(Icons.Filled.Check, tr("تأكيد", "OK"))
                                    else -> Text(k, style = MaterialTheme.typography.headlineSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TextInputDialog(
    title: String, label: String, confirm: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit,
    initial: String = "", password: Boolean = false, keyboard: KeyboardType = KeyboardType.Text, body: String? = null,
) {
    var v by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                if (body != null) { Text(body); Spacer(Modifier.height(8.dp)) }
                OutlinedTextField(v, { v = it }, label = { Text(label) }, singleLine = !password && keyboard != KeyboardType.Text || password,
                    visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboard), modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(v) }, enabled = v.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } },
    )
}

@Composable
fun InfoBanner(text: String, icon: ImageVector = Icons.Filled.Info, warn: Boolean = false, onClick: (() -> Unit)? = null) {
    val mc = LocalMoneyColors.current
    Surface(
        color = if (warn) mc.warnBg else MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Row(Modifier.padding(12.dp).heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (warn) mc.warn else MaterialTheme.colorScheme.onSecondaryContainer)
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
                color = if (warn) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSecondaryContainer)
            if (onClick != null) Icon(Icons.Filled.ChevronLeft.mirrored(), null)
        }
    }
}
