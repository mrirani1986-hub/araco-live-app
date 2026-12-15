package com.khazna.app.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.khazna.app.KhaznaApp
import com.khazna.app.backup.Backup
import com.khazna.app.data.KhaznaDatabase
import com.khazna.app.data.SessionStatus
import com.khazna.app.data.Settings
import com.khazna.app.ui.Lang
import com.khazna.app.ui.MainActivity
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * Runs every 30 minutes (device permitting):
 *  - after the reminder time (default 18:00), if a box is still open, posts one local notification per day;
 *  - once a day, writes an automatic backup into the folder the user picked and keeps the last 30.
 */
class KhaznaWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as KhaznaApp
        val dao = app.db.dao()
        val prefs = applicationContext.getSharedPreferences("device", Context.MODE_PRIVATE)
        val s = app.svc.settings.snapshot()
        if (!s.setupDone) return Result.success()

        // 1. closing reminder
        val now = LocalDateTime.now()
        val at = runCatching { LocalTime.parse(s.reminderTime) }.getOrDefault(LocalTime.of(18, 0))
        val today = LocalDate.now().toString()
        val open = dao.sessions().filter { it.status == SessionStatus.OPEN }
        if (open.isNotEmpty() && now.toLocalTime() >= at && prefs.getString("reminded", "") != today) {
            val names = open.mapNotNull { dao.box(it.boxId)?.name }.joinToString("، ")
            notify(applicationContext, Lang.t("الصندوق ما زال مفتوحاً", "A box is still open"),
                Lang.t("لم يُقفل بعد: $names. عدّ النقد وأقفل الصندوق.", "Not closed yet: $names. Count the cash and close the box."))
            prefs.edit().putString("reminded", today).apply()
        }

        // 2. automatic daily backup
        val folder = s.backupFolder
        val lastAuto = prefs.getLong("last_auto_backup", 0L)
        if (folder != null && System.currentTimeMillis() - lastAuto > 20 * 3_600_000L) {
            runCatching {
                val tree = DocumentFile.fromTreeUri(applicationContext, Uri.parse(folder)) ?: error("no folder")
                val name = "khazna-auto-" + now.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")) + ".khz"
                val doc = tree.createFile("application/octet-stream", name) ?: error("cannot create")
                applicationContext.contentResolver.openOutputStream(doc.uri)?.use { out ->
                    Backup.write(applicationContext, app.db, applicationContext.getDatabasePath(KhaznaDatabase.NAME), null, includePhotos = false, out = out)
                }
                tree.listFiles().filter { it.name?.startsWith("khazna-auto-") == true }.sortedByDescending { it.name }.drop(30).forEach { it.delete() }
                prefs.edit().putLong("last_auto_backup", System.currentTimeMillis()).apply()
                app.svc.putSetting(Settings.LAST_BACKUP_AT, System.currentTimeMillis().toString(), logIt = false)
                app.svc.logEvent("BACKUP", "auto", name)
            }
        }
        return Result.success()
    }

    companion object {
        private const val CHANNEL = "reminders"

        fun schedule(c: Context) {
            val req = PeriodicWorkRequestBuilder<KhaznaWorker>(30, TimeUnit.MINUTES).build()
            WorkManager.getInstance(c).enqueueUniquePeriodicWork("khazna", ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun notify(c: Context, title: String, body: String) {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, Lang.t("تذكير الإقفال", "Closing reminder"), NotificationManager.IMPORTANCE_DEFAULT))
            val pi = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setContentTitle(title).setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(pi).setAutoCancel(true).build()
            NotificationManagerCompat.from(c).notify(1, n)
        }
    }
}
