package com.local.tasknotescompanion.widget

import com.local.tasknotescompanion.domain.TaskFrontmatter
import com.local.tasknotescompanion.domain.TaskRecord
import com.local.tasknotescompanion.tasknotes.TaskRecurrence
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

enum class AgendaSection { TODAY, NEXT, PREVIOUS }

sealed class AgendaRow {
    data class Heading(val section: AgendaSection) : AgendaRow()
    data class Empty(val section: AgendaSection) : AgendaRow()
    data class Event(val date: LocalDate, val task: TaskRecord, val completed: Boolean) : AgendaRow()
}

/** Date window is inclusive: 14 days before today, today, and 14 days after. */
fun buildWidgetAgenda(tasks: List<TaskRecord>, today: LocalDate): List<AgendaRow> {
    val start = today.minusDays(14)
    val end = today.plusDays(14)
    val events = tasks.flatMap { task ->
        val anchor = task.scheduled ?: task.due ?: return@flatMap emptyList()
        if (task.recurrence?.rrule == null) {
            if (anchor in start..end) listOf(AgendaRow.Event(anchor, task, task.isDone)) else emptyList()
        } else {
            val completed = task.instanceDates("complete_instances")
            val skipped = task.instanceDates("skipped_instances")
            // Keep recorded completed occurrences in the historical agenda.
            val pattern = task.copy(frontmatter = TaskFrontmatter(task.frontmatter.raw - "complete_instances"))
            val recurrence = TaskRecurrence()
            val dates = mutableSetOf<LocalDate>()
            var cursor = start
            while (cursor <= end) {
                val date = recurrence.nextDate(pattern, cursor) ?: break
                if (date > end) break
                dates += date
                cursor = date.plusDays(1)
            }
            dates += completed.filter { it in start..end }
            if (anchor in start..end) dates += anchor
            val dueOffset = task.scheduled?.let { scheduled -> task.due?.let { ChronoUnit.DAYS.between(scheduled, it) } }
            dates.filter { it !in skipped && (!task.isDone || it <= today) }.map { date ->
                val occurrence = task.copy(
                    scheduled = if (task.scheduled != null) date else null,
                    due = if (task.scheduled == null) date else dueOffset?.let { date.plusDays(it) },
                    occurrenceDate = date,
                )
                AgendaRow.Event(date, occurrence, task.isDone || date in completed)
            }
        }
    }.distinctBy { Triple(it.task.id, it.date, it.task.path) }
    val ascending = compareBy<AgendaRow.Event> { it.date }
        .thenBy { it.task.scheduledTime ?: it.task.dueTime ?: LocalTime.MIN }
        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.task.title }
    return buildList {
        for (section in AgendaSection.entries) {
            add(AgendaRow.Heading(section))
            val matching = events.filter { event ->
                when (section) {
                    AgendaSection.TODAY -> event.date == today
                    AgendaSection.NEXT -> event.date > today
                    AgendaSection.PREVIOUS -> event.date < today
                }
            }.sortedWith(if (section == AgendaSection.PREVIOUS) compareByDescending<AgendaRow.Event> { it.date }.then(ascending) else ascending)
            if (matching.isEmpty()) add(AgendaRow.Empty(section)) else addAll(matching)
        }
    }
}

private fun TaskRecord.instanceDates(field: String): Set<LocalDate> {
    val raw = frontmatter.raw[field]
    val values = if (raw is Iterable<*>) raw else listOfNotNull(raw)
    return values.mapNotNull { runCatching { LocalDate.parse(it.toString().take(10)) }.getOrNull() }.toSet()
}
