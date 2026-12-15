package com.masrofi.app.notify

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.masrofi.app.MainActivity
import com.masrofi.app.MasrofiApp
import com.masrofi.app.R
import com.masrofi.app.data.AppSettings
import com.masrofi.app.domain.CycleMath
import com.masrofi.app.util.Fmt
import com.masrofi.app.util.LocaleHelper
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/** Runs once a day and reminds about unpaid bills due today / in N days. */
class BillReminderWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as MasrofiApp
        runCatching { app.repo.applyRecurringIncomes() }
        val snap = app.repo.snapshot.filterNotNull().first()
        val s = snap.settings
        if (!s.onboarded || !s.notificationsEnabled) return Result.success()
        if (ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= 33
        ) return Result.success()
        val range = snap.current ?: return Result.success()
        val today = CycleMath.today()
        val ctx = LocaleHelper.wrap(applicationContext)
        val lbp = ctx.getString(R.string.lbp_symbol)
        snap.bills.filter { it.active && snap.paymentOf(it, range.cycle.id) == null }.forEach { bill ->
            val due = snap.dueDate(bill, range).toEpochDay()
            val kind = when {
                s.notifyOnDueDay && due == today -> "due"
                s.notifyDaysBefore > 0 && due - s.notifyDaysBefore == today -> "before"
                else -> null
            } ?: return@forEach
            val key = "${bill.id}_${range.cycle.id}_$kind"
            if (app.repo.settings.wasNotified(key)) return@forEach
            val amount = Fmt.money(bill.amount, bill.currency, lbp)
            val text = if (kind == "due") ctx.getString(R.string.notif_due_today, bill.name, amount)
            else ctx.getString(R.string.notif_due_in, bill.name, amount, s.notifyDaysBefore)
            post(bill.id.toInt() * 10 + if (kind == "due") 1 else 2, ctx.getString(R.string.notif_title), text, key)
        }
        // Debts: installment / due date reminders, then a weekly nudge while overdue.
        snap.debtStatuses(today).filter { it.debt.reminders && !it.settled && it.nextDue != null }.forEach { st ->
            val d = st.debt
            val due = st.nextDue!!
            val kind = when {
                due == today && s.notifyOnDueDay -> "due"
                s.notifyDaysBefore > 0 && due - s.notifyDaysBefore == today -> "before"
                due < today && (today - due) % 7 == 0L -> "late"
                else -> null
            } ?: return@forEach
            val key = "debt_${d.id}_${due}_${kind}_$today"
            if (app.repo.settings.wasNotified(key)) return@forEach
            val amt = when {
                st.dueThisCycle > 0 -> st.dueThisCycle
                d.hasInstallments -> minOf(d.installment!!, st.remaining)
                else -> st.remaining
            }
            val amount = Fmt.money(amt, d.currency, lbp)
            val text = when (kind) {
                "due" -> ctx.getString(if (d.iOwe) R.string.notif_debt_pay_today else R.string.notif_debt_get_today, d.person, amount)
                "before" -> ctx.getString(if (d.iOwe) R.string.notif_debt_pay_in else R.string.notif_debt_get_in, d.person, amount, s.notifyDaysBefore)
                else -> ctx.getString(if (d.iOwe) R.string.notif_debt_pay_overdue else R.string.notif_debt_get_overdue, d.person, amount, Fmt.date(due, s.language))
            }
            post(100_000 + d.id.toInt() * 10 + when (kind) { "due" -> 1; "before" -> 2; else -> 3 }, ctx.getString(R.string.notif_debt_title), text, key)
        }
        return Result.success()
    }

    private suspend fun post(id: Int, title: String, text: String, key: String) {
        val app = applicationContext as MasrofiApp
        val pi = PendingIntent.getActivity(
            applicationContext, 0,
            Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(applicationContext).notify(id, n)
            app.repo.settings.markNotified(key)
        } catch (_: SecurityException) {
        }
    }

    companion object {
        const val CHANNEL_ID = "bills"
        private const val WORK = "bill_reminders"

        fun schedule(ctx: Context, s: AppSettings) {
            val wm = WorkManager.getInstance(ctx)
            if (!s.notificationsEnabled) {
                wm.cancelUniqueWork(WORK); return
            }
            val now = LocalDateTime.now()
            var next = now.toLocalDate().atTime(s.notifyHour, 0)
            if (!next.isAfter(now)) next = next.plusDays(1)
            val delay = Duration.between(now, next).toMinutes()
            val req = PeriodicWorkRequestBuilder<BillReminderWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(delay, TimeUnit.MINUTES)
                .build()
            wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}
