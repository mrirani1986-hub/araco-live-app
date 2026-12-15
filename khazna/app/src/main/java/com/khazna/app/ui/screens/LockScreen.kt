package com.khazna.app.ui.screens

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.khazna.app.data.AppSettings
import com.khazna.app.data.Settings
import com.khazna.app.security.Pins
import com.khazna.app.ui.AppLock
import com.khazna.app.ui.Lang
import com.khazna.app.ui.tr
import kotlinx.coroutines.delay

fun biometricAvailable(a: FragmentActivity) =
    BiometricManager.from(a).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS

fun askBiometric(a: FragmentActivity, onOk: () -> Unit) {
    val prompt = BiometricPrompt(a, ContextCompat.getMainExecutor(a), object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onOk()
    })
    prompt.authenticate(BiometricPrompt.PromptInfo.Builder()
        .setTitle(Lang.t("فتح الخزنة", "Unlock Khazna"))
        .setNegativeButtonText(Lang.t("استخدم الرمز", "Use PIN"))
        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
        .build())
}

@Composable
fun LockScreen(activity: FragmentActivity, settings: AppSettings) {
    var error by remember { mutableStateOf<String?>(null) }
    var attempts by remember { mutableIntStateOf(0) }
    var waitUntil by remember { mutableLongStateOf(0L) }
    val bio = settings.biometric && biometricAvailable(activity)
    LaunchedEffect(Unit) { if (bio) askBiometric(activity) { AppLock.unlock() } }
    LaunchedEffect(waitUntil) { if (waitUntil > 0) { delay(waitUntil - System.currentTimeMillis()); waitUntil = 0; error = null } }
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Filled.Lock, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(8.dp))
        Text(settings.companyName.ifBlank { tr("الخزنة", "Khazna") }, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(24.dp))
        PinPadLocal(error = error, onComplete = { pin ->
            if (waitUntil > System.currentTimeMillis()) return@PinPadLocal
            if (Pins.verify(pin, settings.map[Settings.PIN_HASH])) AppLock.unlock()
            else {
                attempts++
                error = if (attempts >= 5) { waitUntil = System.currentTimeMillis() + 30_000; attempts = 0; Lang.t("محاولات كثيرة. انتظر 30 ثانية.", "Too many attempts. Wait 30 seconds.") }
                else Lang.t("الرمز غير صحيح. حاول مجدداً.", "Wrong PIN. Try again.")
            }
        })
        if (bio) {
            Spacer(Modifier.height(16.dp))
            OutlinedButton(onClick = { askBiometric(activity) { AppLock.unlock() } }, modifier = Modifier.heightIn(min = 52.dp)) {
                Icon(Icons.Filled.Fingerprint, null); Spacer(Modifier.width(8.dp)); Text(tr("البصمة", "Fingerprint"))
            }
        }
    }
}

@Composable
private fun PinPadLocal(error: String?, onComplete: (String) -> Unit) =
    com.khazna.app.ui.components.PinPad(onComplete = onComplete, error = error, title = tr("أدخل رمز الدخول", "Enter your PIN"))
