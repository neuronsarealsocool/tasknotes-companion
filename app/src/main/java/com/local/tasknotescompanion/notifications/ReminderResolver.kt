package com.local.tasknotescompanion.notifications

import com.local.tasknotescompanion.domain.NotificationPreferences
import com.local.tasknotescompanion.domain.ReminderAnchor
import com.local.tasknotescompanion.domain.ReminderSpec
import com.local.tasknotescompanion.domain.ResolvedReminder
import com.local.tasknotescompanion.domain.TaskRecord
import com.local.tasknotescompanion.domain.alarmAlert
import com.local.tasknotescompanion.domain.savedReminderOverlay
import com.local.tasknotescompanion.domain.reminderDismissedThrough
import com.local.tasknotescompanion.tasknotes.TaskRecurrence
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.LocalDateTime
import java.time.LocalTime

class ReminderResolver {
    /** Arm the next occurrence of each reminder, including offsets on either side of a series. */
    fun resolveUpcoming(
        task: TaskRecord,
        preferences: NotificationPreferences,
        now: LocalDateTime = LocalDateTime.now(),
    ): List<ResolvedReminder> {
        val resolved = resolve(task, preferences)
        val origin = task.scheduled ?: task.due ?: return resolved
        if (task.recurrence?.rrule == null || task.frontmatter.raw["recurrence_anchor"] == "completion") return resolved
        val cutoff = LocalDateTime.ofInstant(Instant.ofEpochMilli(task.reminderDismissedThrough), ZoneId.systemDefault())
        val after = maxOf(now, cutoff.plusNanos(1_000_000))
        val absoluteIds = task.reminders.filterIsInstance<ReminderSpec.Absolute>().map { it.id }.toSet()
        val recurrence = TaskRecurrence()
        return resolved.mapNotNull { reminder ->
            // Absolute timestamps and interval-until-completed reminders have their own clocks.
            if (reminder.id in absoluteIds || reminder.repeatUntilCompleted) return@mapNotNull reminder
            val offset = Duration.between(origin.atStartOfDay(), reminder.triggerAt)
            var from = after.minus(offset).toLocalDate()
            repeat(2) {
                val date = recurrence.nextDate(task, from) ?: return@mapNotNull null
                val trigger = date.atStartOfDay().plus(offset)
                if (!trigger.isBefore(after)) return@mapNotNull reminder.copy(triggerAt = trigger)
                from = date.plusDays(1)
            }
            null
        }.sortedWith(compareBy<ResolvedReminder> { it.triggerAt }.thenBy { it.id })
    }

    fun resolve(task: TaskRecord, preferences: NotificationPreferences): List<ResolvedReminder> {
        if (!preferences.remindersEnabled || task.isDone) return emptyList()
        val hasScheduledAtTimeReminder = task.reminders.any {
            it is ReminderSpec.Relative && it.relatedTo == ReminderAnchor.SCHEDULED && it.offset.isZero
        }
        val explicit = task.reminders.mapNotNull { resolveReminder(task, it, preferences, hasScheduledAtTimeReminder) }
        val explicitTriggerTimes = explicit.map { it.triggerAt }.toSet()
        val dueReminder = if (preferences.overdueReminderEnabled && task.due != null) {
            val dueAt = task.due.atTime(task.dueTime ?: preferences.dateOnlyAnchorTime)
            if (dueAt in explicitTriggerTimes) {
                null
            } else {
                ResolvedReminder(
                    id = "due_${task.id}",
                    taskId = task.id,
                    taskPath = task.path,
                    taskTitle = task.title,
                    triggerAt = dueAt,
                    description = "Due today",
                    source = "due",
                    alert = task.savedReminderOverlay(),
                )
            }
        } else {
            null
        }
        val scheduledReminder = task.scheduled?.let {
            val scheduledAt = it.atTime(task.scheduledTime ?: preferences.dateOnlyAnchorTime)
            if (scheduledAt in explicitTriggerTimes) {
                null
            } else {
                ResolvedReminder(
                    id = "scheduled_${task.id}",
                    taskId = task.id,
                    taskPath = task.path,
                    taskTitle = task.title,
                    triggerAt = scheduledAt,
                    description = "Scheduled now",
                    source = "scheduled",
                    alert = task.savedReminderOverlay(),
                )
            }
        }
        return (explicit + listOfNotNull(dueReminder, scheduledReminder))
            .map { it.copy(alert = task.alarmAlert(it.alert)) }
            .distinctBy { it.id }
            .sortedWith(compareBy<ResolvedReminder> { it.triggerAt }.thenBy { it.id })
    }

    private fun resolveReminder(
        task: TaskRecord,
        reminder: ReminderSpec,
        preferences: NotificationPreferences,
        hasScheduledAtTimeReminder: Boolean,
    ): ResolvedReminder? {
        val trigger = when (reminder) {
            is ReminderSpec.Absolute -> reminder.absoluteTime
            is ReminderSpec.Relative -> {
                val reminderTime = reminder.raw["reminderTime"]?.toString()?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
                val base = when (reminder.relatedTo) {
                    ReminderAnchor.DUE -> {
                        val dueBase = task.due?.atTime(task.dueTime ?: reminderTime ?: preferences.dateOnlyAnchorTime)
                        dueBase ?: if (
                            task.scheduled != null &&
                            reminder.offset.isZero &&
                            reminder.alert != null &&
                            !hasScheduledAtTimeReminder
                        ) {
                            task.scheduled.atTime(task.scheduledTime ?: reminderTime ?: preferences.dateOnlyAnchorTime)
                        } else {
                            null
                        }
                    }
                    ReminderAnchor.SCHEDULED -> task.scheduled?.atTime(task.scheduledTime ?: reminderTime ?: preferences.dateOnlyAnchorTime)
                } ?: return null
                base.plus(reminder.offset)
            }
        }
        return ResolvedReminder(
            id = reminder.id,
            taskId = task.id,
            taskPath = task.path,
            taskTitle = task.title,
            triggerAt = trigger,
            description = reminder.description,
            source = "reminder",
            repeatEvery = reminder.repeatEvery,
            repeatUntilCompleted = reminder.repeatUntilCompleted,
            alert = reminder.alert ?: task.savedReminderOverlay(),
            raw = reminder.raw,
        )
    }
}

fun ResolvedReminder.isSchedulable(now: LocalDateTime = LocalDateTime.now()): Boolean {
    return !triggerAt.isBefore(now.minusSeconds(ImmediateReminderGraceSeconds))
}

private const val ImmediateReminderGraceSeconds = 10L
