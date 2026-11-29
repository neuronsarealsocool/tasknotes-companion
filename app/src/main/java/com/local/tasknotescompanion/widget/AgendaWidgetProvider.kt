package com.local.tasknotescompanion.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.local.tasknotescompanion.MainActivity
import com.local.tasknotescompanion.QuickAddActivity
import com.local.tasknotescompanion.R
import com.local.tasknotescompanion.TaskNotesApp
import com.local.tasknotescompanion.notifications.ReminderScheduler
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class AgendaWidgetProvider : AppWidgetProvider() {
    override fun onEnabled(context: Context) { (context.applicationContext as TaskNotesApp).startWidgetUpdates() }
    override fun onDisabled(context: Context) { (context.applicationContext as TaskNotesApp).stopWidgetUpdates() }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        (context.applicationContext as TaskNotesApp).startWidgetUpdates()
        refreshAll(context)
        requestRefresh(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: android.os.Bundle) {
        refreshAll(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action in setOf(ACTION_REFRESH, Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) {
            refreshAll(context)
            requestRefresh(context)
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.local.tasknotescompanion.REFRESH_AGENDA_WIDGET"
        const val EXTRA_OCCURRENCE_DATE = "widgetOccurrenceDate"

        fun hasWidgets(context: Context): Boolean = ids(context).isNotEmpty()
        private fun ids(context: Context) = AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, AgendaWidgetProvider::class.java))

        fun requestRefresh(context: Context) {
            if (hasWidgets(context)) WorkManager.getInstance(context).enqueueUniqueWork(
                "agenda_widget_refresh", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<AgendaRefreshWorker>().build())
        }

        @Suppress("DEPRECATION")
        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val today = LocalDate.now()
            val format = DateTimeFormatter.ofPattern("d MMM")
            for (id in ids(context)) {
                val views = RemoteViews(context.packageName, R.layout.agenda_widget)
                views.setTextViewText(R.id.agenda_range, "${today.minusDays(14).format(format)} – ${today.plusDays(14).format(format)}")
                val open = PendingIntent.getActivity(context, id,
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                views.setOnClickPendingIntent(R.id.agenda_open, open)
                views.setOnClickPendingIntent(R.id.agenda_add, PendingIntent.getActivity(context, id + 200000,
                    Intent(context, QuickAddActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                views.setOnClickPendingIntent(R.id.agenda_refresh, PendingIntent.getBroadcast(context, id,
                    Intent(context, AgendaWidgetProvider::class.java).setAction(ACTION_REFRESH),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                val adapter = Intent(context, AgendaWidgetService::class.java)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .setData(Uri.parse("tasknotes://agenda-widget/$id"))
                views.setRemoteAdapter(R.id.agenda_list, adapter)
                views.setEmptyView(R.id.agenda_list, R.id.agenda_loading)
                val taskTemplate = Intent(context, MainActivity::class.java).setAction(ReminderScheduler.ACTION_OPEN_TASK)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                views.setPendingIntentTemplate(R.id.agenda_list, PendingIntent.getActivity(context, id + 100000,
                    taskTemplate, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE))
                manager.updateAppWidget(id, views)
                manager.notifyAppWidgetViewDataChanged(id, R.id.agenda_list)
            }
        }
    }
}
