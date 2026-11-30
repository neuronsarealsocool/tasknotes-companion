package com.local.tasknotescompanion.domain

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

fun formatReminderTime(time: LocalTime): String =
    "${time.format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH))} (${time.format(DateTimeFormatter.ofPattern("HH:mm"))})"

fun pastExplicitTimes(
    scheduled: LocalDate?, scheduledTime: LocalTime?, due: LocalDate?, dueTime: LocalTime?,
    now: LocalDateTime = LocalDateTime.now(),
): List<String> = listOfNotNull(
    if (scheduled != null && scheduledTime != null) "Scheduled" to scheduled.atTime(scheduledTime) else null,
    if (due != null && dueTime != null) "Due" to due.atTime(dueTime) else null,
).filter { (_, time) -> time.isBefore(now.minusSeconds(10)) }
    .map { (label, time) -> "$label: ${time.toLocalDate()} ${formatReminderTime(time.toLocalTime())}" }
