package com.masrofi.app

import android.content.Context
import android.content.Intent
import com.masrofi.app.widget.BalanceWidget
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.masrofi.app.ui.AppRoot
import com.masrofi.app.ui.theme.MasrofiTheme
import com.masrofi.app.util.LocaleHelper

class MainActivity : FragmentActivity() {
    /** True while the PIN / fingerprint screen must be shown. */
    val locked = mutableStateOf(false)
    /** Set when the widget's "+" opened the app: go straight to quick-add. */
    val openAdd = mutableStateOf(false)
    private var stoppedAt = 0L

    private val processObserver = object : DefaultLifecycleObserver {
        override fun onStop(owner: LifecycleOwner) {
            stoppedAt = SystemClock.elapsedRealtime()
        }

        override fun onStart(owner: LifecycleOwner) {
            (application as MasrofiApp).applyRecurringIncomes()
            val s = (application as MasrofiApp).repo.settings.current
            // Short trips to the camera, gallery or share sheet don't re-lock the app.
            if (s.lockEnabled && stoppedAt > 0 && SystemClock.elapsedRealtime() - stoppedAt > LOCK_AFTER_MS) locked.value = true
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val settings = (application as MasrofiApp).repo.settings.current
        locked.value = savedInstanceState?.getBoolean("locked") ?: settings.lockEnabled
        if (savedInstanceState == null && intent?.action == BalanceWidget.ACTION_ADD) openAdd.value = true
        ProcessLifecycleOwner.get().lifecycle.addObserver(processObserver)
        setContent {
            MasrofiTheme {
                AppRoot(activity = this)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == BalanceWidget.ACTION_ADD) openAdd.value = true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("locked", locked.value)
    }

    override fun onDestroy() {
        ProcessLifecycleOwner.get().lifecycle.removeObserver(processObserver)
        super.onDestroy()
    }

    companion object {
        private const val LOCK_AFTER_MS = 30_000L
    }
}
