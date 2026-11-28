package com.local.tasknotescompanion.widget

import com.local.tasknotescompanion.domain.TaskMappingConfig
import com.local.tasknotescompanion.tasknotes.TaskNoteParser
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.time.LocalDate

class AgendaModelTest {
    private val today = LocalDate.of(2026, 11, 29)
    private fun task(name: String, fields: String) = Files.createTempDirectory("widget-agenda").toFile().let { root ->
        try {
            val file = root.resolve("$name.md")
            file.writeText("---\ntitle: $name\ntags: [task]\nstatus: open\n$fields\n---\nBody\n")
            TaskNoteParser().parse(file, root, TaskMappingConfig())!!
        } finally { root.deleteRecursively() }
    }

    @Test fun includesAllThreeWindowsAndExactFourteenDayBoundaries() {
        val tasks = listOf(-15, -14, -1, 0, 1, 14, 15).map { offset -> task("day$offset", "scheduled: ${today.plusDays(offset.toLong())}") }
        val rows = buildWidgetAgenda(tasks, today)
        assertEquals(listOf(AgendaSection.TODAY, AgendaSection.NEXT, AgendaSection.PREVIOUS), rows.filterIsInstance<AgendaRow.Heading>().map { it.section })
        assertEquals(listOf(0, 1, 14, -1, -14).map { today.plusDays(it.toLong()) }, rows.filterIsInstance<AgendaRow.Event>().map { it.date })
    }

    @Test fun expandsRecurringEventsAndKeepsCompletedHistoryButExcludesSkippedDates() {
        val series = task("Daily", "scheduled: 2026-11-29T09:00\nrecurrence: DTSTART:20261115T090000Z;FREQ=DAILY\ncomplete_instances: [2026-11-27]\nskipped_instances: [2026-11-28]")
        val events = buildWidgetAgenda(listOf(series), today).filterIsInstance<AgendaRow.Event>()
        assertEquals(28, events.size)
        assertTrue(events.single { it.date == today.minusDays(2) }.completed)
        assertFalse(events.any { it.date == today.minusDays(1) })
        assertEquals(today.plusDays(14), events.maxOf { it.date })
        assertEquals(today.plusDays(14), events.single { it.date == today.plusDays(14) }.task.occurrenceDate)
    }

    @Test fun includesDueOnlyEventsAndCompletedPastEventsButNotUndatedTasks() {
        val due = task("Due", "due: 2026-11-30")
        val done = task("Done", "scheduled: 2026-11-28").copy(status = "done")
        val undated = task("Undated", "priority: none")
        val events = buildWidgetAgenda(listOf(due, done, undated), today).filterIsInstance<AgendaRow.Event>()
        assertEquals(listOf("Due", "Done"), events.map { it.task.title })
        assertTrue(events.last().completed)
    }

    @Test fun sortsTodayByTimeAndPastByMostRecentDate() {
        val later = task("Later", "scheduled: 2026-11-29T14:00")
        val earlier = task("Earlier", "scheduled: 2026-11-29T08:00")
        assertEquals(listOf("Earlier", "Later"), buildWidgetAgenda(listOf(later, earlier), today).filterIsInstance<AgendaRow.Event>().map { it.task.title })
    }

    @Test fun emptySectionsRemainVisibleAndDoNotInventEvents() {
        val rows = buildWidgetAgenda(emptyList(), today)
        assertEquals(3, rows.filterIsInstance<AgendaRow.Empty>().size)
        assertTrue(rows.filterIsInstance<AgendaRow.Event>().isEmpty())
    }

    @Test fun completingAnAlreadyCompletedHistoricalOccurrenceDoesNotRewindTheSeries() {
        val series = task("Series", "scheduled: 2026-12-10\nrecurrence: FREQ=DAILY\ncomplete_instances: [2026-11-26]")
        val historical = series.copy(occurrenceDate = LocalDate.of(2026, 11, 26))
        val completed = com.local.tasknotescompanion.tasknotes.TaskRecurrence().complete(historical, TaskMappingConfig(), today.atStartOfDay())!!
        assertEquals(series.scheduled, completed.scheduled)
        assertEquals(series.frontmatter, completed.frontmatter)
    }
}
