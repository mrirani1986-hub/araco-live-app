package com.masrofi.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.masrofi.app.R
import com.masrofi.app.data.AppSettings
import com.masrofi.app.data.Currency
import com.masrofi.app.data.Income
import com.masrofi.app.data.IncomeType
import com.masrofi.app.domain.CycleMath
import com.masrofi.app.util.Fmt
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateChip(day: Long, lang: String, minDay: Long? = null, onChange: (Long) -> Unit) {
    var show by remember { mutableStateOf(false) }
    AssistChip(
        onClick = { show = true },
        label = { Text(if (day == CycleMath.today()) stringResource(R.string.today) + " · " + Fmt.shortDate(day, lang) else Fmt.date(day, lang)) },
        leadingIcon = { Icon(Icons.Default.CalendarMonth, null) },
    )
    if (show) {
        val state = rememberDatePickerState(initialSelectedDateMillis = day * 86_400_000L)
        DatePickerDialog(
            onDismissRequest = { show = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let {
                        val d = Math.floorDiv(it, 86_400_000L)
                        if (minDay == null || d >= minDay) onChange(d)
                    }
                    show = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { show = false }) { Text(stringResource(R.string.cancel)) } },
        ) { DatePicker(state) }
    }
}

/** Add or edit an extra income entry (bonus, side income...). */
@Composable
fun IncomeDialog(existing: Income?, settings: AppSettings, onSave: (Income) -> Unit, onDismiss: () -> Unit) {
    var amount by remember { mutableStateOf(existing?.let { Fmt.number(it.amount, it.currency).replace(",", "") } ?: "") }
    var currency by remember { mutableStateOf(existing?.currency ?: settings.mainCurrency) }
    var note by remember { mutableStateOf(existing?.note ?: "") }
    var day by remember { mutableLongStateOf(existing?.day ?: CycleMath.today()) }
    val value = Fmt.parse(amount)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (existing == null) R.string.add_income else R.string.edit_income)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(amount, { amount = it }, stringResource(R.string.amount), Modifier.fillMaxWidth())
                CurrencyToggle(currency, { currency = it }, Modifier.fillMaxWidth())
                OutlinedTextField(note, { note = it }, label = { Text(stringResource(R.string.income_note_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                DateChip(day, settings.language) { day = it }
            }
        },
        confirmButton = {
            TextButton(enabled = value != null && value != 0.0, onClick = {
                val base = existing ?: Income(amount = 0.0, currency = currency, type = IncomeType.EXTRA, day = day)
                onSave(base.copy(amount = value ?: 0.0, currency = currency, note = note.trim(), day = day))
                onDismiss()
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** "I got paid": start a new cycle. */
@Composable
fun GotPaidDialog(
    settings: AppSettings,
    currentStart: Long,
    leftover: Double,
    onConfirm: (LocalDate, Double, String, Double?) -> Unit,
    onDismiss: () -> Unit,
) {
    var amount by remember { mutableStateOf(if (settings.salaryAmount > 0) Fmt.number(settings.salaryAmount, settings.salaryCurrency).replace(",", "") else "") }
    var currency by remember { mutableStateOf(settings.salaryCurrency) }
    var carry by remember { mutableStateOf(leftover > 0) }
    val minDay = currentStart + 1
    var day by remember { mutableLongStateOf(maxOf(CycleMath.today(), minDay)) }
    val value = Fmt.parse(amount) ?: 0.0
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.got_paid)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.got_paid_text), style = MaterialTheme.typography.bodyMedium)
                NumberField(amount, { amount = it }, stringResource(R.string.salary_amount), Modifier.fillMaxWidth())
                CurrencyToggle(currency, { currency = it }, Modifier.fillMaxWidth())
                Text(stringResource(R.string.cycle_start_date), style = MaterialTheme.typography.labelLarge)
                DateChip(day, settings.language, minDay = minDay) { day = it }
                Row(Modifier.fillMaxWidth().clickable { carry = !carry }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(carry, { carry = it })
                    Column {
                        Text(stringResource(R.string.carry_over))
                        Text(
                            money(leftover, settings.mainCurrency),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (leftover < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onConfirm(LocalDate.ofEpochDay(day), value, currency, if (carry) leftover else null)
                onDismiss()
            }) { Text(stringResource(R.string.start_cycle)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun currencyName(c: String) = if (c == Currency.USD) stringResource(R.string.usd) else stringResource(R.string.lbp)
