package de.plmail.core.designsystem

import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The clock somebody chose (#257) over the one their language has. */
class PlMailClockTest {

    private val at = LocalDateTime.of(2026, 12, 24, 14, 5, 9)

    @AfterTest
    fun back() {
        PlMailClock.choice = ClockChoice.LANGUAGE
    }

    @Test
    fun `a chosen clock wins over the language's`() {
        PlMailClock.choice = ClockChoice.HOURS_12
        assertEquals("2:05 PM", PlMailClock.time(Locale.GERMANY).format(at))
        assertFalse(PlMailClock.is24Hour(language = true))

        PlMailClock.choice = ClockChoice.HOURS_24
        assertEquals("14:05", PlMailClock.time(Locale.US).format(at))
        assertEquals("09:05", PlMailClock.time(Locale.US).format(LocalTime.of(9, 5)))
        assertTrue(PlMailClock.is24Hour(language = false))
    }

    /** The date stays in the language's order, and only the time in it changes. */
    @Test
    fun `a date with a time keeps the language's date`() {
        PlMailClock.choice = ClockChoice.HOURS_24
        assertEquals(
            "Dec 24, 2026, 14:05",
            PlMailClock.dateTime(locale = Locale.US).format(at),
        )

        PlMailClock.choice = ClockChoice.HOURS_12
        assertEquals(
            "24.12.2026, 2:05 PM",
            PlMailClock.dateTime(locale = Locale.GERMANY).format(at),
        )
    }

    @Test
    fun `a value from a later server follows the language`() {
        assertEquals(ClockChoice.LANGUAGE, ClockChoice.fromWire("sundial"))
        assertEquals(ClockChoice.LANGUAGE, ClockChoice.fromWire(null))
        assertEquals(null, PlMailClock.hourPattern())
    }
}
