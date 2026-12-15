package com.masrofi.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.masrofi.app.data.AppDatabase
import com.masrofi.app.data.Repository
import com.masrofi.app.data.SettingsStore
import com.masrofi.app.notify.BillReminderWorker
import com.masrofi.app.util.LocaleHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import com.masrofi.app.widget.BalanceWidget

open class MasrofiApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var repo: Repository
        private set

    override fun onCreate() {
        super.onCreate()
        val db = AppDatabase.build(this)
        repo = Repository(db, SettingsStore(this), appScope)
        createChannel()
        BillReminderWorker.schedule(this, repo.settings.current)
        // Keep the home-screen widget in sync with every change (debounced).
        appScope.launch {
            repo.snapshot.filterNotNull().collectLatest { snap ->
                delay(400)
                runCatching { BalanceWidget.render(this@MasrofiApp, snap) }
            }
        }
    }

    private fun createChannel() {
        val ctx = LocaleHelper.wrap(this)
        val ch = NotificationChannel(
            BillReminderWorker.CHANNEL_ID,
            ctx.getString(R.string.notif_channel),
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }
}
