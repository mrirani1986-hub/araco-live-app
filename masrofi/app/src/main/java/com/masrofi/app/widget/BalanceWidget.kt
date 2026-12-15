package com.masrofi.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.masrofi.app.MainActivity
import com.masrofi.app.MasrofiApp
import com.masrofi.app.R
import com.masrofi.app.domain.Snapshot
import com.masrofi.app.util.Fmt
import com.masrofi.app.util.LocaleHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Home-screen widget: remaining balance, today's safe allowance, days left and a quick "+" button. */
class BalanceWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        scope.launch {
            try {
                val app = context.applicationContext as MasrofiApp
                render(context, app.repo.snapshot.filterNotNull().first())
            } finally {
                pending?.finish()
            }
        }
    }

    companion object {
        const val ACTION_ADD = "com.masrofi.app.ADD_EXPENSE"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        private fun ltr(s: String) = "⁦$s⁩"

        /** Redraws every placed widget from [snap]. Cheap no-op when none is on the home screen. */
        fun render(context: Context, snap: Snapshot) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, BalanceWidget::class.java))
            if (ids.isEmpty()) return
            manager.updateAppWidget(ids, buildViews(context, snap))
        }

        fun buildViews(context: Context, snap: Snapshot): RemoteViews {
            val ctx = LocaleHelper.wrap(context)
            val views = RemoteViews(context.packageName, R.layout.widget_balance)
            val s = snap.settings
            val lbp = ctx.getString(R.string.lbp_symbol)
            val range = snap.current

            views.setTextViewText(R.id.widget_label, ctx.getString(R.string.widget_remaining))
            if (!s.onboarded || range == null) {
                views.setTextViewText(R.id.widget_remaining, ctx.getString(R.string.launcher_name))
                views.setTextViewText(R.id.widget_remaining_other, ctx.getString(R.string.widget_setup))
                views.setTextViewText(R.id.widget_allowance, "—")
                views.setTextViewText(R.id.widget_days, "—")
                views.setTextViewText(R.id.widget_today, "")
            } else {
                val sum = snap.summary(range)
                val hide = s.widgetHideAmounts
                fun m(v: Double, c: String = s.mainCurrency) = if (hide) "••••" else ltr(Fmt.money(v, c, lbp))
                views.setTextViewText(R.id.widget_remaining, m(sum.remaining))
                views.setTextViewText(R.id.widget_remaining_other, m(s.convert(sum.remaining, s.mainCurrency, s.otherCurrency), s.otherCurrency))
                views.setTextViewText(R.id.widget_allowance, m(sum.dailyAllowance.coerceAtLeast(0.0)))
                views.setTextViewText(R.id.widget_days, sum.daysLeft.toString())
                views.setTextViewText(R.id.widget_today, ctx.getString(R.string.widget_today, m(sum.todaySpent)))
                views.setTextColor(
                    R.id.widget_today,
                    context.getColor(if (sum.overAllowanceToday && !hide) R.color.widget_red else R.color.widget_sub),
                )
                views.setTextColor(
                    R.id.widget_remaining,
                    context.getColor(if (sum.remaining < 0 && !hide) R.color.widget_red else R.color.widget_text),
                )
            }

            val open = PendingIntent.getActivity(
                context, 10, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val add = PendingIntent.getActivity(
                context, 11,
                Intent(context, MainActivity::class.java).setAction(ACTION_ADD)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.widget_root, open)
            views.setOnClickPendingIntent(R.id.widget_add, if (s.onboarded) add else open)
            return views
        }
    }
}
