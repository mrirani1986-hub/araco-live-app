package com.masrofi.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.masrofi.app.R
import com.masrofi.app.data.AppSettings
import com.masrofi.app.data.Category
import com.masrofi.app.data.Currency
import com.masrofi.app.data.Expense
import com.masrofi.app.data.Income
import com.masrofi.app.data.IncomeType
import com.masrofi.app.ui.theme.positiveColor
import com.masrofi.app.util.Fmt
import kotlinx.coroutines.launch

/** Main-currency amount, with the other currency smaller underneath. */
@Composable
fun DualAmount(
    amountMain: Double,
    settings: AppSettings,
    bigSize: Int = 34,
    color: Color = MaterialTheme.colorScheme.onSurface,
    horizontalAlignment: Alignment.Horizontal = Alignment.CenterHorizontally,
) {
    Column(horizontalAlignment = horizontalAlignment) {
        Text(
            money(amountMain, settings.mainCurrency),
            fontSize = bigSize.sp, fontWeight = FontWeight.Bold, color = color, maxLines = 1,
        )
        Text(
            money(settings.convert(amountMain, settings.mainCurrency, settings.otherCurrency), settings.otherCurrency),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
        )
    }
}

@Composable
fun CategoryBadge(c: Category?, size: Int = 40) {
    val color = Color(c?.color ?: 0xFF78909C)
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(color.copy(alpha = 0.22f)),
        contentAlignment = Alignment.Center,
    ) { Text(c?.emoji ?: "📦", fontSize = (size * 0.5).sp) }
}

@Composable
fun CurrencyToggle(selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val options = listOf(Currency.USD, Currency.LBP)
    SingleChoiceSegmentedButtonRow(modifier) {
        options.forEachIndexed { i, c ->
            SegmentedButton(
                selected = selected == c,
                onClick = { onSelect(c) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
            ) { Text(if (c == Currency.USD) "$ USD" else stringResource(R.string.lbp)) }
        }
    }
}

/** Swipe start->end to edit, end->start to delete. */
@Composable
fun SwipeRow(onEdit: () -> Unit, onDelete: () -> Unit, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val state = rememberSwipeToDismissBoxState()
    SwipeToDismissBox(
        state = state,
        backgroundContent = {
            val dir = state.dismissDirection
            val (bg, icon, align) = when (dir) {
                SwipeToDismissBoxValue.StartToEnd -> Triple(MaterialTheme.colorScheme.primaryContainer, Icons.Default.Edit, Alignment.CenterStart)
                SwipeToDismissBoxValue.EndToStart -> Triple(MaterialTheme.colorScheme.errorContainer, Icons.Default.Delete, Alignment.CenterEnd)
                else -> Triple(Color.Transparent, null, Alignment.Center)
            }
            Box(Modifier.fillMaxSize().background(bg).padding(horizontal = 24.dp), contentAlignment = align) {
                if (icon != null) Icon(icon, null)
            }
        },
        onDismiss = { value ->
            when (value) {
                SwipeToDismissBoxValue.StartToEnd -> { onEdit(); scope.launch { state.reset() } }
                SwipeToDismissBoxValue.EndToStart -> onDelete()
                else -> {}
            }
        },
    ) { Box(Modifier.background(MaterialTheme.colorScheme.surface)) { content() } }
}


@Composable
fun ExpenseRow(e: Expense, cat: Category?, settings: AppSettings, lang: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CategoryBadge(cat)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(categoryName(cat), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (e.receiptPath != null) {
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Default.Image, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (e.billId != null) {
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.AutoMirrored.Filled.ReceiptLong, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val sub = listOfNotNull(Fmt.shortDate(e.day, lang), e.note.takeIf { it.isNotBlank() }).joinToString(" · ")
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("-" + money(e.amount, e.currency), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
            if (e.currency != settings.mainCurrency) {
                Text(
                    money(settings.toMain(e.amount, e.currency), settings.mainCurrency),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun incomeTypeLabel(type: String) = stringResource(
    when (type) {
        IncomeType.SALARY -> R.string.income_salary
        IncomeType.CARRY -> R.string.income_carry
        else -> R.string.income_extra
    }
)

@Composable
fun IncomeRow(i: Income, settings: AppSettings, lang: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(positiveColor().copy(alpha = 0.2f)),
            contentAlignment = Alignment.Center,
        ) { Text(if (i.type == IncomeType.SALARY) "💵" else if (i.type == IncomeType.CARRY) "↪️" else if (i.recurringId != null) "🔁" else "➕", fontSize = 20.sp) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(incomeTypeLabel(i.type), fontWeight = FontWeight.SemiBold)
            val sub = listOfNotNull(Fmt.shortDate(i.day, lang), i.note.takeIf { it.isNotBlank() }).joinToString(" · ")
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("+" + money(i.amount, i.currency), fontWeight = FontWeight.SemiBold, color = positiveColor())
            if (i.currency != settings.mainCurrency) {
                Text(money(settings.toMain(i.amount, i.currency), settings.mainCurrency), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
fun NumberField(
    value: String, onValueChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, decimal: Boolean = true,
) {
    OutlinedTextField(
        value = value, onValueChange = onValueChange, label = { Text(label) }, singleLine = true, modifier = modifier,
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
    )
}

@Composable
fun <T> Dropdown(
    label: String, options: List<T>, selected: T, display: @Composable (T) -> String, onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedTextField(
            value = display(selected), onValueChange = {}, readOnly = true, label = { Text(label) }, singleLine = true,
            trailingIcon = { Icon(Icons.Default.ArrowDropDown, null) },
            modifier = Modifier.fillMaxWidth(),
        )
        Box(Modifier.matchParentSize().clickable { expanded = true })
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { o ->
                DropdownMenuItem(text = { Text(display(o)) }, onClick = { onSelect(o); expanded = false })
            }
        }
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { onConfirm(); onDismiss() }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun EmptyHint(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

val SpacedBy8 = Arrangement.spacedBy(8.dp)

/** Snackbar host for screens shown outside the main scaffold (setup). */
@Composable
fun SnackbarFallback(vm: com.masrofi.app.ui.MainViewModel) {
    androidx.compose.material3.SnackbarHost(vm.snackbar)
}
