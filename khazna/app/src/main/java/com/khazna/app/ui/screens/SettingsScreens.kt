package com.khazna.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.khazna.app.BuildConfig
import com.khazna.app.KhaznaApp
import com.khazna.app.backup.Backup
import com.khazna.app.data.ActivityLogEntity
import com.khazna.app.data.BoxEntity
import com.khazna.app.data.BoxKind
import com.khazna.app.data.CategoryEntity
import com.khazna.app.data.KhaznaDatabase
import com.khazna.app.data.SessionStatus
import com.khazna.app.data.Settings
import com.khazna.app.domain.Currency
import com.khazna.app.domain.KhaznaException
import com.khazna.app.domain.Money
import com.khazna.app.report.Share
import com.khazna.app.security.Pins
import com.khazna.app.ui.*
import com.khazna.app.ui.components.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@Composable
private fun SettingRow(icon: ImageVector, title: String, value: String? = null, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) }, supportingContent = value?.let { { Text(it) } },
        leadingContent = { Icon(icon, null) }, trailingContent = { Icon(Icons.Filled.ChevronLeft.mirrored(), null) },
        modifier = Modifier.clickable(onClick = onClick).heightIn(min = 56.dp),
    )
}

@Composable
fun SettingsScreen() {
    val nav = LocalNav.current
    val vm = mainVM()
    var editRate by remember { mutableStateOf(false) }
    var rateOk by remember { mutableStateOf(false) }
    var denomFor by remember { mutableStateOf<Currency?>(null) }
    var reminder by remember { mutableStateOf(false) }
    val s0 = snapshotOrNull()
    ListScreen(tr("الإعدادات", "Settings")) { s ->
        item { SectionCard {
            SettingRow(Icons.Filled.Business, tr("الشركة والشعار", "Company & logo"), s.settings.companyName) { nav.navigate(R.SET_COMPANY) }
            SettingRow(Icons.Filled.CurrencyExchange, tr("سعر الصرف", "Exchange rate"), Money.number(s.settings.rate, Currency.LBP) + tr(" ل.ل للدولار", " LBP per USD")) { editRate = true }
            SettingRow(Icons.Filled.Payments, tr("فئات العملة للعدّ ($)", "Count denominations ($)"), s.settings.denominations(Currency.USD).joinToString(", ") { Money.number(it, Currency.USD, true) }) { denomFor = Currency.USD }
            SettingRow(Icons.Filled.Payments, tr("فئات العملة للعدّ (ل.ل)", "Count denominations (LBP)"), s.settings.denominations(Currency.LBP).joinToString(", ") { Money.number(it, Currency.LBP) }) { denomFor = Currency.LBP }
            SettingRow(Icons.Filled.Category, tr("فئات المصاريف", "Expense categories"), "${s.categories.count { it.active }}") { nav.navigate(R.SET_CATEGORIES) }
            SettingRow(Icons.Filled.AccountBalance, tr("الصناديق والنثرية", "Boxes & petty cash"), "${s.activeBoxes.size}") { nav.navigate(R.SET_BOXES) }
            SettingRow(Icons.Filled.Alarm, tr("تذكير الإقفال", "Closing reminder"), s.settings.reminderTime) { reminder = true }
        } }
        item { SectionCard {
            SettingRow(Icons.Filled.Security, tr("الأمان والرموز", "Security & PINs"), tr("قفل تلقائي بعد ${s.settings.autoLockMinutes} دقائق", "Auto-lock after ${s.settings.autoLockMinutes} min")) { nav.navigate(R.SET_SECURITY) }
            SettingRow(Icons.Filled.Backup, tr("النسخ الاحتياطي والاستعادة", "Backup & restore"),
                if (s.settings.lastBackupAt > 0) tr("آخر نسخة: ", "Last: ") + Fmt.dateTime(s.settings.lastBackupAt) else tr("لم تُؤخذ نسخة بعد", "No backup yet")) { nav.navigate(R.SET_BACKUP) }
            SettingRow(Icons.Filled.History, tr("سجل النشاط", "Activity log")) { nav.navigate(R.LOG) }
        } }
        item { SectionCard(tr("العرض", "Display")) {
            Text(tr("اللغة", "Language"), style = MaterialTheme.typography.labelLarge)
            ChoiceChips(listOf(true, false), Lang.isAr, { if (it) "العربية" else "English" }, { Lang.setArabic(it) })
            Spacer(Modifier.height(8.dp))
            Text(tr("المظهر", "Theme"), style = MaterialTheme.typography.labelLarge)
            ChoiceChips(listOf("system", "light", "dark"), Lang.theme, { when (it) { "light" -> Lang.t("فاتح", "Light"); "dark" -> Lang.t("داكن", "Dark"); else -> Lang.t("حسب الجهاز", "System") } }, { Lang.setThemeMode(it) })
        } }
        item {
            Text(tr("الخزنة ${BuildConfig.VERSION_NAME} · يعمل بدون إنترنت · الخط IBM Plex Sans Arabic (رخصة OFL)", "Khazna ${BuildConfig.VERSION_NAME} · works offline · font IBM Plex Sans Arabic (OFL)"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    val s = s0 ?: return
    if (editRate && !rateOk) ManagerPinDialog(s.settings.map[Settings.MGR_HASH], tr("تغيير سعر الصرف", "Change exchange rate"), { rateOk = true }, { editRate = false })
    if (editRate && rateOk) TextInputDialog(tr("سعر الصرف الجديد", "New exchange rate"), tr("ليرة لكل 1 دولار", "LBP per 1 USD"), tr("حفظ", "Save"),
        initial = s.settings.rate.toString(), keyboard = KeyboardType.Number,
        body = tr("السندات القديمة تحتفظ بسعرها.", "Old vouchers keep their own rate."),
        onConfirm = { v -> vm.run({ _: Unit -> editRate = false; rateOk = false }) { setRate(v.trim().toLongOrNull() ?: 0, true) } },
        onDismiss = { editRate = false; rateOk = false })
    denomFor?.let { c ->
        TextInputDialog(tr("فئات العملة", "Denominations"), tr("مفصولة بفواصل", "Comma separated"), tr("حفظ", "Save"),
            initial = s.settings.denominations(c).joinToString(",") { (it / c.factor).toString() }, keyboard = KeyboardType.Text,
            onConfirm = { v ->
                val list = v.split(',', '،').mapNotNull { it.trim().toLongOrNull() }.filter { it > 0 }.distinct()
                if (list.isEmpty()) vm.showError(Lang.t("أدخل فئة واحدة على الأقل.", "Enter at least one denomination."))
                else vm.run({ _: Unit -> denomFor = null }) { putSetting(Settings.denomKey(c), list.sortedDescending().joinToString(",")) }
            }, onDismiss = { denomFor = null })
    }
    if (reminder) TextInputDialog(tr("وقت تذكير الإقفال", "Closing reminder time"), "HH:MM", tr("حفظ", "Save"), initial = s.settings.reminderTime,
        onConfirm = { v ->
            val ok = Regex("^([01]?\\d|2[0-3]):[0-5]\\d$").matches(v.trim())
            if (!ok) vm.showError(Lang.t("اكتب الوقت بالشكل 18:00", "Write the time like 18:00"))
            else vm.run({ _: Unit -> reminder = false }) { putSetting(Settings.REMINDER_TIME, v.trim().padStart(5, '0')) }
        }, onDismiss = { reminder = false })
}

@Composable
fun CompanyScreen() {
    val vm = mainVM()
    val ctx = LocalContext.current
    val s = snapshotOrNull() ?: return
    var name by remember { mutableStateOf(s.settings.companyName) }
    var phone by remember { mutableStateOf(s.settings.companyPhone) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) saveLogo(ctx, uri)?.let { p -> vm.run { putSetting(Settings.LOGO_PATH, p) } }
    }
    ListScreen(tr("الشركة", "Company")) { st ->
        item {
            OutlinedTextField(name, { name = it }, label = { Text(tr("اسم الشركة", "Company name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(phone, { phone = it }, label = { Text(tr("الهاتف", "Phone")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        item {
            val bmp = remember(st.settings.logoPath, st.settings.map) { st.settings.logoPath?.let { Photos.thumbnail(ctx, it, 300) } }
            if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.size(96.dp))
            OutlinedButton(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Filled.Image, null); Spacer(Modifier.width(6.dp)); Text(tr("اختيار الشعار", "Choose logo"))
            }
        }
        item { PrimaryButton(tr("حفظ", "Save"), { vm.run { putSetting(Settings.COMPANY_NAME, name.trim()); putSetting(Settings.COMPANY_PHONE, phone.trim()) } }) }
    }
}

@Composable
fun CategoriesScreen() {
    val vm = mainVM()
    var edit by remember { mutableStateOf<CategoryEntity?>(null) }
    var add by remember { mutableStateOf(false) }
    ListScreen(tr("فئات المصاريف", "Expense categories"), fab = {
        ExtendedFloatingActionButton(onClick = { add = true }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text(tr("فئة جديدة", "New category")) })
    }) { s ->
        items(s.categories, key = { it.id }) { c ->
            ListItem(headlineContent = { Text(c.name) },
                trailingContent = { Switch(c.active, { on -> vm.run { updateCategory(c.copy(active = on)) } }) },
                supportingContent = { if (!c.active) Text(tr("مخفية من الاختيار", "Hidden from pickers")) },
                modifier = Modifier.clickable { edit = c }.heightIn(min = 56.dp))
        }
    }
    edit?.let { c -> TextInputDialog(tr("تعديل الفئة", "Edit category"), tr("الاسم", "Name"), tr("حفظ", "Save"), initial = c.name,
        onConfirm = { v -> vm.run({ _: Unit -> edit = null }) { updateCategory(c.copy(name = v.trim())) } }, onDismiss = { edit = null }) }
    if (add) TextInputDialog(tr("فئة جديدة", "New category"), tr("الاسم", "Name"), tr("إضافة", "Add"),
        onConfirm = { v -> vm.run({ _: Long -> add = false }) { addCategory(v) } }, onDismiss = { add = false })
}

@Composable
fun BoxesSettingsScreen() {
    val vm = mainVM()
    var rename by remember { mutableStateOf<BoxEntity?>(null) }
    var target by remember { mutableStateOf<BoxEntity?>(null) }
    var add by remember { mutableStateOf<BoxKind?>(null) }
    ListScreen(tr("الصناديق", "Boxes")) { s ->
        items(s.boxes, key = { it.id }) { b ->
            SectionCard(b.displayName()) {
                LabeledRow(tr("النوع", "Kind")) { Text(when (b.kind) { BoxKind.MAIN -> tr("خزنة رئيسية", "Main safe"); BoxKind.PETTY -> tr("نثرية", "Petty cash"); else -> tr("صندوق", "Box") }) }
                LabeledRow(tr("الرصيد", "Balance")) { BalancePair(s.balance(b.id).usd, s.balance(b.id).lbp, MaterialTheme.typography.titleSmall) }
                if (b.kind == BoxKind.PETTY) LabeledRow(tr("المبلغ الثابت", "Target"), onClick = { target = b }) { MoneyText(b.pettyTargetUsd, Currency.USD) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { rename = b }, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("تغيير الاسم", "Rename")) }
                    val canHide = s.balance(b.id).usd == 0L && s.balance(b.id).lbp == 0L && !s.isOpen(b.id) && b.kind != BoxKind.MAIN
                    if (b.active && canHide) OutlinedButton(onClick = { vm.run { updateBox(b.copy(active = false)) } }, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("إيقاف", "Deactivate")) }
                    if (!b.active) OutlinedButton(onClick = { vm.run { updateBox(b.copy(active = true)) } }, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("تفعيل", "Activate")) }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { add = BoxKind.OTHER }, Modifier.weight(1f).heightIn(min = 52.dp)) { Icon(Icons.Filled.Add, null); Text(tr("صندوق جديد", "New box")) }
                OutlinedButton(onClick = { add = BoxKind.PETTY }, Modifier.weight(1f).heightIn(min = 52.dp)) { Icon(Icons.Filled.Add, null); Text(tr("نثرية جديدة", "New petty")) }
            }
        }
    }
    rename?.let { b -> TextInputDialog(tr("اسم الصندوق", "Box name"), tr("الاسم", "Name"), tr("حفظ", "Save"), initial = b.name,
        onConfirm = { v -> vm.run({ _: Unit -> rename = null }) { updateBox(b.copy(name = v.trim())) } }, onDismiss = { rename = null }) }
    target?.let { b -> TextInputDialog(tr("المبلغ الثابت للنثرية ($)", "Petty target ($)"), "$", tr("حفظ", "Save"),
        initial = Money.number(b.pettyTargetUsd, Currency.USD, true).replace(",", ""), keyboard = KeyboardType.Decimal,
        onConfirm = { v -> val a = Money.parse(v, Currency.USD); if (a == null) vm.showError(Lang.t("مبلغ غير صالح.", "Invalid amount.")) else vm.run({ _: Unit -> target = null }) { updateBox(b.copy(pettyTargetUsd = a)) } },
        onDismiss = { target = null }) }
    add?.let { k -> TextInputDialog(tr("صندوق جديد", "New box"), tr("الاسم", "Name"), tr("إضافة", "Add"),
        onConfirm = { v -> vm.run({ _: Long -> add = null }) { addBox(v, k) } }, onDismiss = { add = null }) }
}

@Composable
fun SecurityScreen() {
    val vm = mainVM()
    val activity = LocalContext.current as FragmentActivity
    val s0 = snapshotOrNull()
    var change by remember { mutableStateOf<String?>(null) } // PIN_HASH or MGR_HASH
    var old by remember { mutableStateOf("") }; var p1 by remember { mutableStateOf("") }; var p2 by remember { mutableStateOf("") }
    var minutes by remember { mutableStateOf(false) }
    ListScreen(tr("الأمان", "Security")) { s ->
        item { SectionCard {
            ListItem(headlineContent = { Text(tr("تغيير رمز الدخول", "Change app PIN")) }, leadingContent = { Icon(Icons.Filled.Pin, null) },
                modifier = Modifier.clickable { change = Settings.PIN_HASH }.heightIn(min = 56.dp))
            ListItem(headlineContent = { Text(tr("تغيير رمز المدير", "Change manager PIN")) }, leadingContent = { Icon(Icons.Filled.AdminPanelSettings, null) },
                modifier = Modifier.clickable { change = Settings.MGR_HASH }.heightIn(min = 56.dp))
            ListItem(headlineContent = { Text(tr("الدخول بالبصمة", "Fingerprint unlock")) }, leadingContent = { Icon(Icons.Filled.Fingerprint, null) },
                supportingContent = { if (!biometricAvailable(activity)) Text(tr("غير متوفرة على هذا الجهاز", "Not available on this device")) },
                trailingContent = { Switch(s.settings.biometric, { on -> vm.run { putSetting(Settings.BIOMETRIC, if (on) "1" else "0") } }, enabled = biometricAvailable(activity)) })
            ListItem(headlineContent = { Text(tr("القفل التلقائي", "Auto-lock")) }, leadingContent = { Icon(Icons.Filled.Timer, null) },
                supportingContent = { Text(tr("بعد ${s.settings.autoLockMinutes} دقائق بلا استخدام", "After ${s.settings.autoLockMinutes} idle minutes")) },
                modifier = Modifier.clickable { minutes = true }.heightIn(min = 56.dp))
            ListItem(headlineContent = { Text(tr("قفل الآن", "Lock now")) }, leadingContent = { Icon(Icons.Filled.Lock, null) },
                modifier = Modifier.clickable { AppLock.lock() }.heightIn(min = 56.dp))
        } }
        item { InfoBanner(tr("الرموز محفوظة مشفّرة (PBKDF2 مع ملح) ولا يمكن قراءتها.", "PINs are stored hashed and salted (PBKDF2); they cannot be read back.")) }
    }
    val s = s0 ?: return
    change?.let { key ->
        AlertDialog(onDismissRequest = { change = null; old = ""; p1 = ""; p2 = "" },
            title = { Text(if (key == Settings.PIN_HASH) tr("رمز الدخول", "App PIN") else tr("رمز المدير", "Manager PIN")) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PinField(old, { old = it }, tr("الرمز الحالي", "Current PIN"))
                PinField(p1, { p1 = it }, tr("الرمز الجديد", "New PIN"))
                PinField(p2, { p2 = it }, tr("أعد الرمز الجديد", "Repeat new PIN"), isError = p2.isNotEmpty() && p1 != p2)
            } },
            confirmButton = { TextButton(onClick = {
                when {
                    !Pins.verify(old, s.settings.map[key]) -> vm.showError(Lang.t("الرمز الحالي غير صحيح.", "The current PIN is wrong."))
                    !Pins.valid(p1) || p1 != p2 -> vm.showError(Lang.t("الرمز الجديد من 4 إلى 8 أرقام ويجب أن يتطابق.", "The new PIN must be 4–8 digits and match."))
                    else -> vm.run({ _: Unit -> change = null; old = ""; p1 = ""; p2 = "" }) { putSetting(key, Pins.hash(p1)) }
                }
            }) { Text(tr("حفظ", "Save")) } },
            dismissButton = { TextButton(onClick = { change = null }) { Text(tr("إلغاء", "Cancel")) } })
    }
    if (minutes) TextInputDialog(tr("القفل التلقائي (دقائق)", "Auto-lock (minutes)"), tr("دقائق", "Minutes"), tr("حفظ", "Save"),
        initial = s.settings.autoLockMinutes.toString(), keyboard = KeyboardType.Number,
        onConfirm = { v -> val m = v.trim().toIntOrNull(); if (m == null || m !in 1..120) vm.showError(Lang.t("من 1 إلى 120 دقيقة.", "Between 1 and 120 minutes.")) else vm.run({ _: Unit -> minutes = false }) { putSetting(Settings.AUTOLOCK_MIN, m.toString()) } },
        onDismiss = { minutes = false })
}

@Composable
fun BackupScreen() {
    val vm = mainVM()
    val ctx = LocalContext.current
    val app = KhaznaApp.of(ctx)
    val scope = rememberCoroutineScope()
    val s0 = snapshotOrNull()
    var askPassword by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<File?>(null) }
    var restoreBytes by remember { mutableStateOf<ByteArray?>(null) }
    var restorePassword by remember { mutableStateOf(false) }
    var inspection by remember { mutableStateOf<Backup.Inspection?>(null) }
    var confirmRestore by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    val dbFile = ctx.getDatabasePath(KhaznaDatabase.NAME)

    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val f = pending ?: return@rememberLauncherForActivityResult
        if (uri != null) ctx.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            vm.run { putSetting(Settings.BACKUP_FOLDER, uri.toString()) }
        }
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes != null) { restoreBytes = bytes; if (Backup.isEncrypted(bytes)) restorePassword = true else inspect(ctx, bytes, null, { inspection = it }, vm) }
        }
    }

    ListScreen(tr("النسخ الاحتياطي", "Backup")) { s ->
        item { SectionCard(tr("نسخة يدوية مشفّرة", "Manual encrypted backup")) {
            Text(tr("ملف واحد مشفّر بكلمة مرور، يشمل كل البيانات والصور. احتفظ به خارج الهاتف.",
                "One password-encrypted file with all data and photos. Keep it off the phone."), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            PrimaryButton(tr("إنشاء نسخة الآن", "Back up now"), { askPassword = true }, enabled = !working, icon = Icons.Filled.Backup)
            if (s.settings.lastBackupAt > 0) Text(tr("آخر نسخة: ", "Last backup: ") + Fmt.dateTime(s.settings.lastBackupAt), style = MaterialTheme.typography.bodySmall)
            pending?.let { f ->
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { Share.file(ctx, f, "application/octet-stream") }, Modifier.weight(1f).heightIn(min = 48.dp)) { Icon(Icons.Filled.Share, null); Text(tr(" مشاركة", " Share")) }
                    OutlinedButton(onClick = { saveAs.launch(f.name) }, Modifier.weight(1f).heightIn(min = 48.dp)) { Icon(Icons.Filled.SaveAlt, null); Text(tr(" حفظ في ملف", " Save as")) }
                }
            }
        } }
        item { SectionCard(tr("نسخ تلقائي يومي", "Automatic daily backup")) {
            Text(tr("مرة يومياً يُكتب ملف في المجلد الذي تختاره، ويُحتفظ بآخر 30 نسخة. هذه النسخ غير مشفّرة ولا تشمل الصور، فاختر مجلداً خاصاً.",
                "Once a day a file is written to the folder you pick; the last 30 are kept. These are not encrypted and exclude photos, so pick a private folder."),
                style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            Text(s.settings.backupFolder?.let { Uri.parse(it).lastPathSegment } ?: tr("لم يُختر مجلد", "No folder chosen"), style = MaterialTheme.typography.titleSmall)
            OutlinedButton(onClick = { pickFolder.launch(null) }, modifier = Modifier.heightIn(min = 48.dp)) { Icon(Icons.Filled.Folder, null); Text(tr(" اختيار المجلد", " Choose folder")) }
        } }
        item { SectionCard(tr("استعادة", "Restore")) {
            Text(tr("يُفحص الملف أولاً ويُعرض محتواه، ثم تُؤخذ نسخة أمان من البيانات الحالية قبل الاستبدال. تحتاج رمز المدير.",
                "The file is checked and its contents shown first; a safety copy of current data is made before replacing. Needs the manager PIN."),
                style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { pickFile.launch(arrayOf("*/*")) }, modifier = Modifier.heightIn(min = 48.dp)) { Icon(Icons.Filled.Restore, null); Text(tr(" اختيار ملف النسخة", " Choose backup file")) }
            val safety = File(ctx.filesDir, "safety").listFiles()?.sortedByDescending { it.name }?.firstOrNull()
            if (safety != null) Text(tr("آخر نسخة أمان: ", "Last safety copy: ") + safety.name, style = MaterialTheme.typography.bodySmall)
        } }
        if (working) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
    }
    val s = s0 ?: return
    if (askPassword) TextInputDialog(tr("كلمة مرور النسخة", "Backup password"), tr("كلمة المرور (6 أحرف على الأقل)", "Password (at least 6 characters)"), tr("إنشاء", "Create"),
        password = true, body = tr("لا يمكن فتح النسخة بدونها. احفظها في مكان آمن.", "The backup cannot be opened without it. Keep it safe."),
        onDismiss = { askPassword = false },
        onConfirm = { pw ->
            if (pw.length < 6) { vm.showError(Lang.t("كلمة المرور قصيرة. استخدم 6 أحرف على الأقل.", "Password too short. Use at least 6 characters.")); return@TextInputDialog }
            askPassword = false; working = true
            scope.launch {
                try {
                    val name = "khazna-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")) + ".khz"
                    val f = File(Share.dir(ctx), name)
                    withContext(Dispatchers.IO) { f.outputStream().use { Backup.write(ctx, app.db, dbFile, pw, includePhotos = true, out = it) } }
                    app.svc.putSetting(Settings.LAST_BACKUP_AT, System.currentTimeMillis().toString(), logIt = false)
                    app.svc.logEvent("BACKUP", "manual", name)
                    pending = f
                } catch (e: Exception) { vm.showError(Lang.t("تعذّر إنشاء النسخة: ", "Backup failed: ") + e.message) } finally { working = false }
            }
        })
    if (restorePassword) TextInputDialog(tr("كلمة مرور النسخة", "Backup password"), tr("كلمة المرور", "Password"), tr("فتح", "Open"), password = true,
        onDismiss = { restorePassword = false; restoreBytes = null },
        onConfirm = { pw -> restorePassword = false; inspect(ctx, restoreBytes!!, pw, { inspection = it }, vm) })
    inspection?.let { i ->
        if (!confirmRestore) AlertDialog(onDismissRequest = { inspection = null },
            title = { Text(tr("محتوى النسخة", "Backup contents")) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                i.company?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
                if (i.createdAt > 0) Text(tr("تاريخ النسخة: ", "Created: ") + Fmt.dateTime(i.createdAt))
                Text(tr("السندات: ${i.vouchers} · الزبائن: ${i.customers} · الموظفون: ${i.employees} · الصور: ${i.photos}",
                    "Vouchers: ${i.vouchers} · Customers: ${i.customers} · Employees: ${i.employees} · Photos: ${i.photos}"))
                i.lastVoucher?.let { Text(tr("آخر سند: ", "Last voucher: ") + it) }
                i.boxes.forEach { b -> Text("${b.name}: ${Fmt.money(b.usd, Currency.USD)} · ${Fmt.money(b.lbp, Currency.LBP)}") }
                Spacer(Modifier.height(6.dp))
                Text(tr("ستُستبدل كل البيانات الحالية بهذه النسخة.", "All current data will be replaced by this backup."), color = MaterialTheme.colorScheme.error)
            } },
            confirmButton = { TextButton(onClick = { confirmRestore = true }) { Text(tr("استعادة", "Restore")) } },
            dismissButton = { TextButton(onClick = { inspection = null }) { Text(tr("إلغاء", "Cancel")) } })
        else ManagerPinDialog(s.settings.map[Settings.MGR_HASH], tr("استعادة نسخة احتياطية", "Restore a backup"),
            onDismiss = { confirmRestore = false; inspection = null },
            onOk = {
                confirmRestore = false; working = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            // safety copy of the current data, always before replacing anything
                            val dir = File(ctx.filesDir, "safety").apply { mkdirs() }
                            File(dir, "safety-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".khz").outputStream().use {
                                Backup.write(ctx, app.db, dbFile, null, includePhotos = true, out = it)
                            }
                            dir.listFiles()?.sortedByDescending { it.name }?.drop(5)?.forEach { it.delete() }
                            app.closeDatabase()
                            Backup.install(ctx, i, dbFile)
                            ctx.getSharedPreferences("device", 0).edit().putString("restored", i.lastVoucher ?: "").commit()
                        }
                        val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                        ctx.startActivity(launch)
                        Runtime.getRuntime().exit(0)
                    } catch (e: Exception) { working = false; vm.showError(Lang.t("تعذّرت الاستعادة: ", "Restore failed: ") + e.message) }
                }
            })
    }
}

private fun inspect(ctx: android.content.Context, bytes: ByteArray, pw: String?, onOk: (Backup.Inspection) -> Unit, vm: MainVM) {
    try {
        val zip = Backup.open(bytes, pw)
        onOk(Backup.inspect(zip, File(ctx.cacheDir, "restore")))
    } catch (e: Backup.WrongPassword) {
        vm.showError(Lang.t("كلمة المرور غير صحيحة.", "Wrong password."))
    } catch (e: Exception) {
        vm.showError(Lang.t("الملف ليس نسخة صالحة من الخزنة: ", "Not a valid Khazna backup: ") + (e.message ?: ""))
    }
}

@Composable
fun ActivityLogScreen() {
    val ctx = LocalContext.current
    val logs by KhaznaApp.of(ctx).db.dao().logFlow().collectAsState(initial = emptyList())
    ListScreen(tr("سجل النشاط", "Activity log")) { _ ->
        item { InfoBanner(tr("هذا السجل للقراءة فقط ولا يمكن تعديله أو حذفه.", "This log is read-only; it cannot be edited or deleted.")) }
        items(logs, key = { it.id }) { l: ActivityLogEntity ->
            ListItem(headlineContent = { Text(actionLabel(l.action) + " · " + l.details) }, supportingContent = { Text(Fmt.dateTime(l.at)) })
        }
    }
}

@Suppress("unused") private val keepImports = listOf(SessionStatus.OPEN, KhaznaException::class)
