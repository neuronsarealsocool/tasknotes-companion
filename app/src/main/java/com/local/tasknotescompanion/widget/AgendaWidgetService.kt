package com.local.tasknotescompanion.widget

import android.content.Context
import android.content.Intent
import android.os.Binder
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.local.tasknotescompanion.R
import com.local.tasknotescompanion.TaskNotesApp
import com.local.tasknotescompanion.data.toRecord
import com.local.tasknotescompanion.domain.isPhoneOnlyAlarm
import com.local.tasknotescompanion.notifications.ReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

class AgendaWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = AgendaFactory(applicationContext)
}

private class AgendaFactory(private val context: Context) : RemoteViewsService.RemoteViewsFactory {
    private var rows: List<AgendaRow> = emptyList()
    private var needsSetup = false
    override fun onCreate() = Unit
    override fun onDestroy() { rows = emptyList() }
    override fun onDataSetChanged() {
        val token = Binder.clearCallingIdentity()
        try {
            val app = context.applicationContext as TaskNotesApp
            needsSetup = app.mappingStore.vaultPath().isBlank()
            val tasks = runBlocking(Dispatchers.IO) { app.database.taskDao().snapshot().mapNotNull { runCatching { it.toRecord() }.getOrNull() } }
            rows = if (needsSetup) listOf(AgendaRow.Empty(AgendaSection.TODAY)) else buildWidgetAgenda(tasks, LocalDate.now())
        } finally { Binder.restoreCallingIdentity(token) }
    }
    override fun getCount() = rows.size
    override fun getViewTypeCount() = 3
    override fun getLoadingView(): RemoteViews? = null
    override fun hasStableIds() = true
    override fun getItemId(position: Int): Long = when (val row = rows.getOrNull(position)) {
        is AgendaRow.Event -> (row.task.id + ":" + row.date).hashCode().toLong()
        is AgendaRow.Heading -> -100L - row.section.ordinal
        is AgendaRow.Empty -> -200L - row.section.ordinal
        null -> Long.MIN_VALUE
    }

    override fun getViewAt(position: Int): RemoteViews {
        return when (val row = rows.getOrNull(position)) {
            is AgendaRow.Heading -> RemoteViews(context.packageName, R.layout.agenda_heading).apply {
                setTextViewText(R.id.agenda_heading, context.getString(when (row.section) {
                    AgendaSection.TODAY -> R.string.agenda_today
                    AgendaSection.NEXT -> R.string.agenda_next
                    AgendaSection.PREVIOUS -> R.string.agenda_previous
                }))
            }
            is AgendaRow.Event -> RemoteViews(context.packageName, R.layout.agenda_event).apply {
                val task = row.task
                setTextViewText(R.id.agenda_day, row.date.dayOfMonth.toString())
                setTextViewText(R.id.agenda_weekday, row.date.format(DateTimeFormatter.ofPattern("EEE", Locale.getDefault())).uppercase(Locale.getDefault()))
                setTextViewText(R.id.agenda_event_title, task.title)
                setTextColor(R.id.agenda_event_title, if (row.completed) 0xFF737A76.toInt() else 0xFF202B24.toInt())
                val time = (task.scheduledTime ?: task.dueTime)?.format(DateTimeFormatter.ofPattern("HH:mm")) ?: context.getString(R.string.agenda_all_day)
                val detail = listOfNotNull(row.date.format(DateTimeFormatter.ofPattern("d MMM")), time,
                    context.getString(R.string.agenda_done).takeIf { row.completed },
                    context.getString(R.string.agenda_alarm).takeIf { task.isPhoneOnlyAlarm }).joinToString(" · ")
                setTextViewText(R.id.agenda_event_detail, detail)
                val open = Intent().putExtra(ReminderScheduler.EXTRA_TASK_ID, task.id)
                    .putExtra(ReminderScheduler.EXTRA_TASK_PATH, task.path)
                task.occurrenceDate?.let { open.putExtra(AgendaWidgetProvider.EXTRA_OCCURRENCE_DATE, it.toString()) }
                setOnClickFillInIntent(R.id.agenda_event, open)
            }
            else -> RemoteViews(context.packageName, R.layout.agenda_empty).apply {
                setTextViewText(R.id.agenda_empty, context.getString(if (needsSetup) R.string.agenda_setup else when ((row as? AgendaRow.Empty)?.section) {
                    AgendaSection.NEXT -> R.string.agenda_empty_next
                    AgendaSection.PREVIOUS -> R.string.agenda_empty_previous
                    else -> R.string.agenda_empty_today
                }))
            }
        }
    }
}
