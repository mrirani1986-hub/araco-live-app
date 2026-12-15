package com.masrofi.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.CurrencyExchange
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.masrofi.app.BuildConfigHelper
import com.masrofi.app.R
import com.masrofi.app.data.Currency
import com.masrofi.app.domain.CycleMath
import com.masrofi.app.ui.MainViewModel
import com.masrofi.app.ui.Routes
import com.masrofi.app.ui.components.ConfirmDialog
import com.masrofi.app.ui.components.CurrencyToggle
import com.masrofi.app.ui.components.NumberField
import com.masrofi.app.ui.components.SectionTitle
import com.masrofi.app.ui.components.currencyName
import com.masrofi.app.ui.components.money
import com.masrofi.app.util.Fmt
import com.masrofi.app.util.Pin
import java.time.LocalDate

private enum class Dlg { NONE, LANGUAGE, MAIN_CURRENCY, RATE, SALARY, PAYDAY, DAYS_BEFORE, HOUR, PIN_SET, PIN_DISABLE, RESTORE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: MainViewModel, nav: NavController, onLanguageChanged: () -> Unit) {
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val s = snap ?: return
    val st = s.settings
    val ctx = LocalContext.current
    var dlg by remember { mutableStateOf(Dlg.NONE) }
    val biometricAvailable = remember {
        BiometricManager.from(ctx).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
    }

    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.backup(uri, ctx.getString(R.string.backup_ok), ctx.getString(R.string.backup_fail))
    }
    var pendingRestore by remember { mutableStateOf<android.net.Uri?>(null) }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { pendingRestore = uri; dlg = Dlg.RESTORE }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = { TopAppBar(title = { Text(stringResource(R.string.tab_settings)) }) },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(bottom = 32.dp)) {
            item { SectionTitle(stringResource(R.string.general)) }
            item { Item(Icons.Default.Language, stringResource(R.string.language), if (st.language == "en") "English" else "العربية") { dlg = Dlg.LANGUAGE } }
            item { Item(Icons.Default.AttachMoney, stringResource(R.string.main_currency), currencyName(st.mainCurrency)) { dlg = Dlg.MAIN_CURRENCY } }
            item { Item(Icons.Default.CurrencyExchange, stringResource(R.string.exchange_rate), "1 USD = ${Fmt.number(st.rate, Currency.LBP)} " + stringResource(R.string.lbp_symbol)) { dlg = Dlg.RATE } }
            item { Item(Icons.Default.Category, stringResource(R.string.categories), stringResource(R.string.categories_sub)) { nav.navigate(Routes.CATEGORIES) } }

            item { HorizontalDivider(); SectionTitle(stringResource(R.string.salary_cycle)) }
            item { Item(Icons.Default.Payments, stringResource(R.string.salary), money(st.salaryAmount, st.salaryCurrency)) { dlg = Dlg.SALARY } }
            item { Item(Icons.Default.CalendarMonth, stringResource(R.string.payday), stringResource(R.string.payday_value, st.payday)) { dlg = Dlg.PAYDAY } }

            item { HorizontalDivider(); SectionTitle(stringResource(R.string.plans_section)) }
            item { Item(Icons.Default.Autorenew, stringResource(R.string.recurring_income), stringResource(R.string.recurring_income_sub)) { nav.navigate(Routes.RECURRING_INCOME) } }
            item { Item(Icons.Default.Savings, stringResource(R.string.savings_goals), stringResource(R.string.savings_goals_sub)) { nav.navigate(Routes.GOALS) } }
            item { Item(Icons.Default.CreditCard, stringResource(R.string.debts), stringResource(R.string.debts_sub)) { nav.navigate(Routes.DEBTS) } }

            item { HorizontalDivider(); SectionTitle(stringResource(R.string.notifications)) }
            item { SwitchItem(Icons.Default.Notifications, stringResource(R.string.bill_reminders), st.notificationsEnabled) { v -> vm.updateSettings { it.copy(notificationsEnabled = v) } } }
            if (st.notificationsEnabled) {
                item { SwitchItem(Icons.Default.Today, stringResource(R.string.notify_due_day), st.notifyOnDueDay) { v -> vm.updateSettings { it.copy(notifyOnDueDay = v) } } }
                item {
                    Item(
                        Icons.Default.CalendarMonth, stringResource(R.string.notify_before),
                        if (st.notifyDaysBefore == 0) stringResource(R.string.off) else stringResource(R.string.days_before_value, st.notifyDaysBefore),
                    ) { dlg = Dlg.DAYS_BEFORE }
                }
                item { Item(Icons.Default.Schedule, stringResource(R.string.notify_time), "%02d:00".format(st.notifyHour)) { dlg = Dlg.HOUR } }
            }

            item { HorizontalDivider(); SectionTitle(stringResource(R.string.security)) }
            item {
                SwitchItem(Icons.Default.Lock, stringResource(R.string.app_lock), st.lockEnabled) { v ->
                    dlg = if (v) Dlg.PIN_SET else Dlg.PIN_DISABLE
                }
            }
            if (st.lockEnabled) {
                item { Item(Icons.Default.Password, stringResource(R.string.change_pin), null) { dlg = Dlg.PIN_SET } }
                if (biometricAvailable) item {
                    SwitchItem(Icons.Default.Fingerprint, stringResource(R.string.use_fingerprint), st.biometricEnabled) { v -> vm.updateSettings { it.copy(biometricEnabled = v) } }
                }
            }

            item { HorizontalDivider(); SectionTitle(stringResource(R.string.widget_section)) }
            item { SwitchItem(Icons.Default.VisibilityOff, stringResource(R.string.widget_hide_amounts), st.widgetHideAmounts) { v -> vm.updateSettings { it.copy(widgetHideAmounts = v) } } }

            item { HorizontalDivider(); SectionTitle(stringResource(R.string.data)) }
            item { Item(Icons.Default.TableChart, stringResource(R.string.export_cycle_csv), null) { vm.exportCsv(s.current, ctx.getString(R.string.share_csv)) } }
            item { Item(Icons.Default.TableChart, stringResource(R.string.export_all_csv), null) { vm.exportCsv(null, ctx.getString(R.string.share_csv)) } }
            item { Item(Icons.Default.Backup, stringResource(R.string.backup), stringResource(R.string.backup_sub)) { backupLauncher.launch("masrofi_backup_${LocalDate.now()}.zip") } }
            item { Item(Icons.Default.Restore, stringResource(R.string.restore), stringResource(R.string.restore_sub)) { restoreLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) } }

            item { HorizontalDivider(); Item(Icons.Default.Info, stringResource(R.string.app_name), stringResource(R.string.version, BuildConfigHelper.versionName(ctx))) {} }
        }
    }

    when (dlg) {
        Dlg.NONE -> {}
        Dlg.LANGUAGE -> ChoiceDialog(
            stringResource(R.string.language), listOf("ar" to "العربية", "en" to "English"), st.language,
            onPick = { v -> if (v != st.language) { vm.updateSettings { it.copy(language = v) }; onLanguageChanged() } },
            onDismiss = { dlg = Dlg.NONE },
        )
        Dlg.MAIN_CURRENCY -> ChoiceDialog(
            stringResource(R.string.main_currency), listOf(Currency.USD to stringResource(R.string.usd), Currency.LBP to stringResource(R.string.lbp)), st.mainCurrency,
            onPick = { v -> vm.updateSettings { it.copy(mainCurrency = v) } }, onDismiss = { dlg = Dlg.NONE },
        )
        Dlg.RATE -> NumberDialog(stringResource(R.string.exchange_rate), stringResource(R.string.rate_hint), Fmt.number(st.rate, Currency.LBP).replace(",", ""),
            valid = { it > 0 }, onSave = { v -> vm.updateSettings { it.copy(rate = v) } }, onDismiss = { dlg = Dlg.NONE })
        Dlg.SALARY -> SalaryDialog(st.salaryAmount, st.salaryCurrency, onSave = { a, c -> vm.updateSettings { it.copy(salaryAmount = a, salaryCurrency = c) } }, onDismiss = { dlg = Dlg.NONE })
        Dlg.PAYDAY -> NumberDialog(stringResource(R.string.payday), stringResource(R.string.payday_hint), st.payday.toString(), decimal = false,
            valid = { it >= 1 && it <= 31 && it % 1.0 == 0.0 },
            onSave = { v ->
                val day = v.toInt()
                vm.updateSettings { it.copy(payday = day) }
                s.current?.let { r ->
                    val end = CycleMath.plannedEnd(LocalDate.ofEpochDay(r.cycle.startDay), day)
                    vm.updateCycle(r.cycle.copy(plannedEndDay = end.toEpochDay()))
                }
            }, onDismiss = { dlg = Dlg.NONE })
        Dlg.DAYS_BEFORE -> ChoiceDialog(
            stringResource(R.string.notify_before),
            listOf(0 to stringResource(R.string.off)) + (1..3).map { it to stringResource(R.string.days_before_value, it) }, st.notifyDaysBefore,
            onPick = { v -> vm.updateSettings { it.copy(notifyDaysBefore = v) } }, onDismiss = { dlg = Dlg.NONE },
        )
        Dlg.HOUR -> ChoiceDialog(
            stringResource(R.string.notify_time), (6..22).map { it to "%02d:00".format(it) }, st.notifyHour,
            onPick = { v -> vm.updateSettings { it.copy(notifyHour = v) } }, onDismiss = { dlg = Dlg.NONE },
        )
        Dlg.PIN_SET -> PinSetupDialog(onSave = { pin ->
            val salt = Pin.newSalt()
            vm.updateSettings { it.copy(lockEnabled = true, pinSalt = salt, pinHash = Pin.hash(pin, salt), pinLength = pin.length) }
        }, onDismiss = { dlg = Dlg.NONE })
        Dlg.PIN_DISABLE -> ConfirmDialog(
            stringResource(R.string.disable_lock_q), stringResource(R.string.disable_lock_text), stringResource(R.string.disable),
            onConfirm = { vm.updateSettings { it.copy(lockEnabled = false, biometricEnabled = false, pinHash = "", pinSalt = "") } },
            onDismiss = { dlg = Dlg.NONE },
        )
        Dlg.RESTORE -> ConfirmDialog(
            stringResource(R.string.restore_q), stringResource(R.string.restore_text), stringResource(R.string.restore),
            onConfirm = {
                pendingRestore?.let { uri ->
                    val oldLang = st.language
                    vm.restore(uri, ctx.getString(R.string.restore_ok), ctx.getString(R.string.restore_fail)) {
                        if (vm.repo.settings.current.language != oldLang) onLanguageChanged()
                    }
                }
            },
            onDismiss = { dlg = Dlg.NONE },
        )
    }
}

@Composable
private fun Item(icon: ImageVector, title: String, subtitle: String?, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        leadingContent = { Icon(icon, null) },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun SwitchItem(icon: ImageVector, title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        leadingContent = { Icon(icon, null) },
        trailingContent = { Switch(checked, onChange) },
        modifier = Modifier.clickable { onChange(!checked) },
    )
}

@Composable
fun <T> ChoiceDialog(title: String, options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn {
                options.forEach { (v, label) ->
                    item {
                        ListItem(
                            headlineContent = { Text(label) },
                            leadingContent = { RadioButton(v == selected, null) },
                            modifier = Modifier.clickable { onPick(v); onDismiss() },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun NumberDialog(
    title: String, hint: String, initial: String, decimal: Boolean = true,
    valid: (Double) -> Boolean, onSave: (Double) -> Unit, onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    val v = Fmt.parse(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { NumberField(text, { text = it }, hint, Modifier.fillMaxWidth(), decimal) },
        confirmButton = { TextButton(enabled = v != null && valid(v), onClick = { onSave(v!!); onDismiss() }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun SalaryDialog(amount: Double, currency: String, onSave: (Double, String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(if (amount > 0) Fmt.number(amount, currency).replace(",", "") else "") }
    var cur by remember { mutableStateOf(currency) }
    val v = Fmt.parse(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.salary)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(text, { text = it }, stringResource(R.string.salary_amount), Modifier.fillMaxWidth())
                CurrencyToggle(cur, { cur = it }, Modifier.fillMaxWidth())
                Text(stringResource(R.string.salary_note), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = v != null && v >= 0, onClick = { onSave(v!!, cur); onDismiss() }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun PinSetupDialog(onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val ok = pin.length in 4..8 && pin == confirm
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.set_pin)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.Start) {
                Text(stringResource(R.string.pin_hint))
                OutlinedTextField(
                    pin, { pin = it.filter(Char::isDigit).take(8) }, label = { Text(stringResource(R.string.pin)) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )
                OutlinedTextField(
                    confirm, { confirm = it.filter(Char::isDigit).take(8) }, label = { Text(stringResource(R.string.confirm_pin)) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    isError = confirm.isNotEmpty() && confirm != pin,
                )
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onSave(pin); onDismiss() }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
