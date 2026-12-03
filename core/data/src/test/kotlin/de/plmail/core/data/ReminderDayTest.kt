package de.plmail.core.data

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The day a tapped reminder opens on, read from the path the server sends. */
class ReminderDayTest {

    private fun day(url: String?) = Reminder(title = "t", body = "", tag = "x", url = url).day

    @Test
    fun `the server's day path names the day`() {
        assertEquals(LocalDate.of(2026, 10, 16), day("/calendar/day/2026-10-16"))
    }

    @Test
    fun `a full address or a query after it still names it`() {
        assertEquals(
            LocalDate.of(2026, 10, 16),
            day("https://mail.example/calendar/day/2026-10-16"),
        )
        assertEquals(LocalDate.of(2026, 10, 16), day("/calendar/day/2026-10-16?view=day"))
    }

    @Test
    fun `no path, another page, or a date that is not one names no day`() {
        assertNull(day(null))
        assertNull(day("/calendar"))
        assertNull(day("/calendar/day/2026-02-30"))
        assertNull(day("/calendar/day/2026-10-160"))
    }
}
