package com.local.tasknotescompanion.domain

import org.junit.Assert.*
import org.junit.Test
import java.time.*

class ReminderTimePresentationTest {
    @Test fun clearlyDistinguishesThreeAmFromThreePm() {
        assertEquals("3:22 AM (03:22)", formatReminderTime(LocalTime.of(3, 22)))
        assertEquals("3:22 PM (15:22)", formatReminderTime(LocalTime.of(15, 22)))
        assertEquals("12:00 AM (00:00)", formatReminderTime(LocalTime.MIDNIGHT))
        assertEquals("12:00 PM (12:00)", formatReminderTime(LocalTime.NOON))
    }
    @Test fun warnsAboutTheActualRobynAndKenTimeMistake() {
        val date = LocalDate.parse("2026-11-30")
        val now = date.atTime(15, 19)
        assertEquals(listOf("Scheduled: 2026-11-30 3:22 AM (03:22)"), pastExplicitTimes(date, LocalTime.of(3, 22), null, null, now))
        assertTrue(pastExplicitTimes(date, LocalTime.of(15, 22), null, null, now).isEmpty())
    }
    @Test fun dateOnlyEventsAndJustPassedTimesDoNotRaiseAnExplicitTimeWarning() {
        val now = LocalDateTime.parse("2026-11-30T15:22:05")
        assertTrue(pastExplicitTimes(now.toLocalDate(), null, null, null, now).isEmpty())
        assertTrue(pastExplicitTimes(now.toLocalDate(), LocalTime.of(15, 22), null, null, now).isEmpty())
    }
}
