package com.khazna.app.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.khazna.app.data.BoxKind
import com.khazna.app.data.Settings
import com.khazna.app.domain.Currency
import com.khazna.app.domain.Money
import com.khazna.app.security.Pins
import com.khazna.app.ui.AppLock
import com.khazna.app.ui.Lang
import com.khazna.app.ui.components.*
import com.khazna.app.ui.tr
import java.io.File

/** Saves a picked logo as filesDir/logo.png and returns its relative path. */
fun saveLogo(ctx: android.content.Context, uri: android.net.Uri): String? {
    val rel = Photos.import(ctx) { ctx.contentResolver.openInputStream(uri) } ?: return null
    val src = File(ctx.filesDir, rel)
    val name = "logo_${System.currentTimeMillis()}.jpg"
    ctx.filesDir.listFiles()?.filter { it.name.startsWith("logo") }?.forEach { it.delete() }
    val dst = File(ctx.filesDir, name)
    src.copyTo(dst, overwrite = true); src.delete()
    return name
}

@Composable
fun PinField(value: String, onValue: (String) -> Unit, label: String, isError: Boolean = false) {
    OutlinedTextField(value, { v -> if (v.length <= 8 && v.all(Char::isDigit)) onValue(v) }, label = { Text(label) }, singleLine = true, isError = isError,
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = Modifier.fillMaxWidth())
}

/** Short first-run setup: company, PINs, exchange rate, opening cash. No demo data. */
@Composable
fun SetupScreen() {
    val vm = mainVM()
    val ctx = LocalContext.current
    val s = snapshotOrNull() ?: return
    val busy by vm.busy.collectAsState()
    var step by rememberSaveable { mutableIntStateOf(0) }
    var company by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    var logo by rememberSaveable { mutableStateOf<String?>(null) }
    var pin1 by rememberSaveable { mutableStateOf("") }; var pin2 by rememberSaveable { mutableStateOf("") }
    var mgr1 by rememberSaveable { mutableStateOf("") }; var mgr2 by rememberSaveable { mutableStateOf("") }
    var rate by rememberSaveable { mutableStateOf(Settings.DEFAULT_RATE.toString()) }
    val opening = remember { mutableStateMapOf<String, String>() }
    var pettyTarget by rememberSaveable { mutableStateOf("200") }
    var problem by remember { mutableStateOf<String?>(null) }
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val pickLogo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) logo = saveLogo(ctx, uri) }

    fun check(): String? = when (step) {
        0 -> if (company.isBlank()) Lang.t("اكتب اسم الشركة.", "Enter the company name.") else null
        1 -> when {
            !Pins.valid(pin1) -> Lang.t("رمز الدخول من 4 إلى 8 أرقام.", "The PIN must be 4–8 digits.")
            pin1 != pin2 -> Lang.t("رمزا الدخول غير متطابقين.", "The two PINs do not match.")
            !Pins.valid(mgr1) -> Lang.t("رمز المدير من 4 إلى 8 أرقام.", "The manager PIN must be 4–8 digits.")
            mgr1 != mgr2 -> Lang.t("رمزا المدير غير متطابقين.", "The two manager PINs do not match.")
            mgr1 == pin1 -> Lang.t("اجعل رمز المدير مختلفاً عن رمز الدخول.", "Make the manager PIN different from the app PIN.")
            else -> null
        }
        2 -> if ((rate.toLongOrNull() ?: 0) <= 0) Lang.t("أدخل سعر صرف صحيح.", "Enter a valid rate.") else null
        else -> null
    }

    Scaffold(topBar = { KTopBar(tr("إعداد الخزنة", "Set up Khazna") + "  ${step + 1}/4", onBack = if (step > 0) ({ step -= 1 }) else null, actions = {
        TextButton(onClick = { Lang.setArabic(!Lang.isAr) }) { Text(if (Lang.isAr) "English" else "العربية") }
    }) }, bottomBar = {
        Surface(tonalElevation = 3.dp) {
            Column(Modifier.padding(16.dp)) {
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 8.dp)) }
                PrimaryButton(if (step < 3) tr("التالي", "Next") else tr("ابدأ العمل", "Start"), enabled = !busy, onClick = {
                    problem = check()
                    if (problem != null) return@PrimaryButton
                    if (step < 3) { step++; return@PrimaryButton }
                    val boxes = s.activeBoxes
                    vm.run({ _: Unit ->
                        AppLock.unlock()
                        if (Build.VERSION.SDK_INT >= 33) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }) {
                        putSetting(Settings.COMPANY_NAME, company.trim())
                        putSetting(Settings.COMPANY_PHONE, phone.trim())
                        logo?.let { putSetting(Settings.LOGO_PATH, it) }
                        putSetting(Settings.PIN_HASH, Pins.hash(pin1))
                        putSetting(Settings.MGR_HASH, Pins.hash(mgr1))
                        setRate(rate.toLong(), managerOk = true)
                        boxes.forEach { b ->
                            if (b.kind == BoxKind.PETTY) updateBox(b.copy(pettyTargetUsd = Money.parse(pettyTarget, Currency.USD) ?: 0L))
                            setOpeningBalance("setup-${b.id}", b.id,
                                Money.parse(opening["${b.id}USD"] ?: "", Currency.USD) ?: 0L,
                                Money.parse(opening["${b.id}LBP"] ?: "", Currency.LBP) ?: 0L)
                        }
                        putSetting(Settings.SETUP_DONE, "1")
                    }
                })
            }
        }
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when (step) {
                0 -> {
                    Text(tr("أهلاً بك. أربع خطوات قصيرة ثم تبدأ.", "Welcome. Four short steps and you're ready."), style = MaterialTheme.typography.titleLarge)
                    OutlinedTextField(company, { company = it }, label = { Text(tr("اسم الشركة", "Company name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(phone, { phone = it }, label = { Text(tr("الهاتف (يظهر على السندات)", "Phone (printed on vouchers)")) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val bmp = remember(logo) { logo?.let { Photos.thumbnail(ctx, it, 200) } }
                        if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.size(64.dp))
                        Spacer(Modifier.width(12.dp))
                        OutlinedButton(onClick = { pickLogo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Filled.Image, null); Spacer(Modifier.width(6.dp)); Text(if (logo == null) tr("اختر الشعار (اختياري)", "Choose logo (optional)") else tr("تغيير الشعار", "Change logo"))
                        }
                    }
                }
                1 -> {
                    Text(tr("رموز الحماية", "Security PINs"), style = MaterialTheme.typography.titleLarge)
                    Text(tr("رمز الدخول يفتح التطبيق. رمز المدير مطلوب لإلغاء سند من يوم مقفل، إعادة فتح صندوق، تجاوز حد السلفة، تغيير سعر الصرف، واستعادة نسخة.",
                        "The app PIN opens the app. The manager PIN is needed to void from a closed day, reopen a box, exceed an advance limit, change the rate, and restore a backup."),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    PinField(pin1, { pin1 = it }, tr("رمز الدخول (4–8 أرقام)", "App PIN (4–8 digits)"))
                    PinField(pin2, { pin2 = it }, tr("أعد رمز الدخول", "Repeat app PIN"), isError = pin2.isNotEmpty() && pin2 != pin1)
                    HorizontalDivider()
                    PinField(mgr1, { mgr1 = it }, tr("رمز المدير", "Manager PIN"))
                    PinField(mgr2, { mgr2 = it }, tr("أعد رمز المدير", "Repeat manager PIN"), isError = mgr2.isNotEmpty() && mgr2 != mgr1)
                }
                2 -> {
                    Text(tr("سعر الصرف", "Exchange rate"), style = MaterialTheme.typography.titleLarge)
                    OutlinedTextField(rate, { v -> if (v.all(Char::isDigit) && v.length < 9) rate = v }, label = { Text(tr("ليرة لبنانية لكل 1 دولار", "LBP per 1 USD")) },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                    InfoBanner(tr("يُحفظ السعر مع كل سند، فتغييره لاحقاً لا يغيّر السندات القديمة.", "The rate is saved on every voucher; changing it later never changes old records."))
                }
                3 -> {
                    Text(tr("النقد الموجود الآن", "Cash on hand now"), style = MaterialTheme.typography.titleLarge)
                    Text(tr("عدّ النقد في كل صندوق وأدخله. اتركه فارغاً إذا كان صفراً.", "Count the cash in each box and enter it. Leave empty if zero."),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    s.activeBoxes.forEach { b ->
                        SectionCard(b.name) {
                            AmountField(opening["${b.id}USD"] ?: "", { opening["${b.id}USD"] = it }, Currency.USD, tr("دولار", "USD"))
                            Spacer(Modifier.height(8.dp))
                            AmountField(opening["${b.id}LBP"] ?: "", { opening["${b.id}LBP"] = it }, Currency.LBP, tr("ليرة", "LBP"))
                            if (b.kind == BoxKind.PETTY) { Spacer(Modifier.height(8.dp)); AmountField(pettyTarget, { pettyTarget = it }, Currency.USD, tr("المبلغ الثابت للنثرية", "Petty cash target")) }
                        }
                    }
                    InfoBanner(tr("بعد البدء افتح كل صندوق من الشاشة الرئيسية لتبدأ تسجيل الحركات.", "After starting, open each box from the home screen to begin recording."))
                }
            }
        }
    }
}
