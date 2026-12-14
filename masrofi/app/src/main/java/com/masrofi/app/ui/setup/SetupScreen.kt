package com.masrofi.app.ui.setup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.masrofi.app.R
import com.masrofi.app.data.Currency
import com.masrofi.app.ui.MainViewModel
import com.masrofi.app.ui.components.CurrencyToggle
import com.masrofi.app.ui.components.NumberField
import com.masrofi.app.ui.components.SnackbarFallback
import com.masrofi.app.util.Fmt

@Composable
fun SetupScreen(vm: MainViewModel, onLanguageChanged: () -> Unit) {
    val ctx = LocalContext.current
    val st = vm.repo.settings.current
    var salary by rememberSaveable { mutableStateOf("") }
    var salaryCurrency by rememberSaveable { mutableStateOf(Currency.USD) }
    var payday by rememberSaveable { mutableStateOf("1") }
    var main by rememberSaveable { mutableStateOf(Currency.USD) }
    var rate by rememberSaveable { mutableStateOf("89500") }
    val salaryV = Fmt.parse(salary)
    val paydayV = payday.toIntOrNull()
    val rateV = Fmt.parse(rate)
    val valid = salaryV != null && salaryV > 0 && paydayV != null && paydayV in 1..31 && rateV != null && rateV > 0

    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.restore(uri, ctx.getString(R.string.restore_ok), ctx.getString(R.string.restore_fail)) {
            if (vm.repo.settings.current.language != st.language) onLanguageChanged()
        }
    }

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("💰", fontSize = 56.sp)
            Text(stringResource(R.string.welcome), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(stringResource(R.string.welcome_text), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)

            val langs = listOf("ar" to "العربية", "en" to "English")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                langs.forEachIndexed { i, (code, label) ->
                    SegmentedButton(
                        selected = st.language == code,
                        onClick = { if (st.language != code) { vm.updateSettings { it.copy(language = code) }; onLanguageChanged() } },
                        shape = SegmentedButtonDefaults.itemShape(i, langs.size),
                    ) { Text(label) }
                }
            }

            NumberField(salary, { salary = it }, stringResource(R.string.monthly_salary), Modifier.fillMaxWidth())
            CurrencyToggle(salaryCurrency, { salaryCurrency = it }, Modifier.fillMaxWidth())
            NumberField(payday, { payday = it.filter(Char::isDigit).take(2) }, stringResource(R.string.payday_hint), Modifier.fillMaxWidth(), decimal = false)
            Text(stringResource(R.string.main_currency), style = MaterialTheme.typography.labelLarge, modifier = Modifier.fillMaxWidth())
            CurrencyToggle(main, { main = it }, Modifier.fillMaxWidth())
            NumberField(rate, { rate = it }, stringResource(R.string.rate_hint), Modifier.fillMaxWidth())

            Spacer(Modifier.height(8.dp))
            Button(
                enabled = valid,
                onClick = {
                    vm.completeSetup(
                        st.copy(
                            salaryAmount = salaryV!!, salaryCurrency = salaryCurrency, payday = paydayV!!,
                            mainCurrency = main, rate = rateV!!, lastCurrency = main,
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text(stringResource(R.string.start), fontSize = 18.sp) }
            TextButton(onClick = { restore.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }) {
                Text(stringResource(R.string.restore_from_backup))
            }
            SnackbarFallback(vm)
        }
    }
}
