package com.khazna.app.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.khazna.app.security.Pins
import com.khazna.app.ui.Lang
import com.khazna.app.ui.tr
import kotlinx.coroutines.delay

/**
 * Asks for the manager PIN. Calls [onOk] only after the PIN verifies against the stored hash.
 * After 5 wrong attempts the pad is blocked for 30 seconds.
 */
@Composable
fun ManagerPinDialog(storedHash: String?, reason: String, onOk: () -> Unit, onDismiss: () -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    var attempts by remember { mutableIntStateOf(0) }
    var blocked by remember { mutableStateOf(false) }
    LaunchedEffect(blocked) { if (blocked) { delay(30_000); blocked = false; attempts = 0; error = null } }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest) {
            Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(reason, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
                if (storedHash.isNullOrBlank()) {
                    Text(tr("لم يتم تعيين رمز المدير. عيّنه من الإعدادات ← الأمان.", "No manager PIN is set. Set it in Settings → Security."))
                } else PinPad(
                    title = tr("رمز المدير", "Manager PIN"),
                    error = if (blocked) Lang.t("محاولات كثيرة. انتظر 30 ثانية.", "Too many attempts. Wait 30 seconds.") else error,
                    onComplete = { pin ->
                        if (blocked) return@PinPad
                        if (Pins.verify(pin, storedHash)) onOk()
                        else {
                            attempts++
                            if (attempts >= 5) blocked = true
                            error = Lang.t("الرمز غير صحيح. حاول مجدداً.", "Wrong PIN. Try again.")
                        }
                    },
                )
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text(tr("إلغاء", "Cancel")) }
            }
        }
    }
}
