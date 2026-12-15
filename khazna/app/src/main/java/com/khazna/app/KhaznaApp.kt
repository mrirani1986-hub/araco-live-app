package com.khazna.app

import android.app.Application
import android.content.Context
import com.khazna.app.data.KhaznaDatabase
import com.khazna.app.domain.CashService
import com.khazna.app.ui.Lang
import com.khazna.app.work.KhaznaWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class KhaznaApp : Application() {
    lateinit var db: KhaznaDatabase
        private set
    lateinit var svc: CashService
        private set
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        Lang.init(this)
        openDatabase()
        runCatching { KhaznaWorker.schedule(this) }
    }

    fun openDatabase() {
        db = KhaznaDatabase.build(this)
        svc = CashService(db)
        appScope.launch { svc.ensureDefaults() }
    }

    /** Used only by restore: closes Room so the database file can be replaced. */
    fun closeDatabase() = db.close()

    companion object {
        fun of(c: Context) = c.applicationContext as KhaznaApp
    }
}
