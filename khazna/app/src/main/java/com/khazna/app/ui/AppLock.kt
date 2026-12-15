package com.khazna.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay

/** App lock state: starts locked, locks again after the configured idle time (also while in background). */
object AppLock {
    var locked by mutableStateOf(true)
        private set
    @Volatile private var last = System.currentTimeMillis()

    fun touch() { last = System.currentTimeMillis() }
    fun unlock() { locked = false; touch() }
    fun lock() { locked = true }
    fun checkIdle(timeoutMs: Long) { if (!locked && System.currentTimeMillis() - last > timeoutMs) locked = true }
}

@Composable
fun AutoLockTicker() {
    val vm: MainVM = viewModel(viewModelStoreOwner = LocalActivityOwner.current)
    val s by vm.snapshot.collectAsState()
    val minutes = s?.settings?.autoLockMinutes ?: 5
    LaunchedEffect(minutes) {
        while (true) {
            AppLock.checkIdle(minutes * 60_000L)
            delay(5_000)
        }
    }
}
