package com.local.tasknotescompanion.notifications

import com.local.tasknotescompanion.domain.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class RecurringReminderTest {
    private val resolver = ReminderResolver()
    private val prefs = NotificationPreferences(overdueReminderEnabled = false)
    private val now = LocalDateTime.parse("2026-11-30T15:00")
    private fun task(rule: String = "DTSTART:20261101;FREQ=DAILY") = TaskRecord(
        id = "nested/event.md", path = "/vault/nested/event.md", title = "Event", body = "", status = "open",
        priority = null, due = null, dueTime = null, scheduled = LocalDate.parse("2026-11-01"),
        scheduledTime = LocalTime.parse("15:22"), tags = listOf("task"), projects = emptyList(), contexts = emptyList(),
        reminders = emptyList(), recurrence = RecurrenceSpec(rrule = rule), completedDate = null, modifiedAt = 0,
        frontmatter = TaskFrontmatter(emptyMap()),
    )
    private fun upcoming(task: TaskRecord, at: LocalDateTime = now) = resolver.resolveUpcoming(task, prefs, at)

    @Test fun armsTodayInsteadOfLeavingAnOldSeriesUnscheduled() {
        val result = upcoming(task()).single()
        assertEquals(LocalDateTime.parse("2026-11-30T15:22"), result.triggerAt)
        assertEquals("/vault/nested/event.md", result.taskPath)
    }
    @Test fun advancesAgainAfterDeliveryWithoutCompletingTheTask() {
        assertEquals(LocalDateTime.parse("2026-12-01T15:22"),
            upcoming(task(), LocalDateTime.parse("2026-11-30T15:22:00.001")).single().triggerAt)
    }
    @Test fun skipsCompletedAndSkippedOccurrences() {
        val task = task().copy(frontmatter = TaskFrontmatter(mapOf(
            "complete_instances" to listOf("2026-11-30"), "skipped_instances" to listOf("2026-12-01"),
        )))
        assertEquals(LocalDateTime.parse("2026-12-02T15:22"), upcoming(task).single().triggerAt)
    }
    @Test fun negativeOffsetsFindTheRightFutureOccurrence() {
        val task = task().copy(reminders = listOf(ReminderSpec.Relative("before", ReminderAnchor.SCHEDULED, Duration.ofDays(-14))))
        assertEquals(LocalDateTime.parse("2026-11-30T15:22"), upcoming(task).single { it.id == "before" }.triggerAt)
    }
    @Test fun positiveOffsetsStillCoverEarlierOccurrences() {
        val task = task().copy(reminders = listOf(ReminderSpec.Relative("after", ReminderAnchor.SCHEDULED, Duration.ofDays(14))))
        assertEquals(LocalDateTime.parse("2026-11-30T15:22"), upcoming(task).single { it.id == "after" }.triggerAt)
    }
    @Test fun dueOffsetsKeepTheirDistanceFromScheduledDate() {
        val task = task().copy(due = LocalDate.parse("2026-11-03"), dueTime = LocalTime.parse("17:00"),
            reminders = listOf(ReminderSpec.Relative("due", ReminderAnchor.DUE, Duration.ofHours(-1))))
        assertEquals(LocalDateTime.parse("2026-11-30T16:00"), upcoming(task).single { it.id == "due" }.triggerAt)
    }
    @Test fun absoluteRemindersKeepTheirOriginalTimestamp() {
        val absolute = LocalDateTime.parse("2026-12-25T09:00")
        val task = task().copy(reminders = listOf(ReminderSpec.Absolute("absolute", absolute)))
        assertEquals(absolute, upcoming(task).single { it.id == "absolute" }.triggerAt)
    }
    @Test fun expiredSeriesDoesNotInventAnotherOccurrence() {
        assertTrue(upcoming(task("DTSTART:20261101;FREQ=DAILY;COUNT=3")).isEmpty())
    }
    @Test fun dismissalCutoffDoesNotRemoveTheFollowingOccurrence() {
        val cutoff = now.plusHours(1).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val task = task().copy(frontmatter = TaskFrontmatter(mapOf("companion_reminder_dismissed_through" to cutoff)))
        assertEquals(LocalDateTime.parse("2026-12-01T15:22"), upcoming(task).single().triggerAt)
    }
    @Test fun completionAnchoredSeriesWaitsForCompletion() {
        val task = task().copy(frontmatter = TaskFrontmatter(mapOf("recurrence_anchor" to "completion")))
        assertEquals(LocalDateTime.parse("2026-11-01T15:22"), upcoming(task).single().triggerAt)
    }
    @Test fun completedSeriesIsNotArmed() {
        assertTrue(upcoming(task().copy(completedDate = now)).isEmpty())
    }
}
