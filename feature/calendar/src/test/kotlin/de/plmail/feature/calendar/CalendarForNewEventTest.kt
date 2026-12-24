package de.plmail.feature.calendar

import de.plmail.core.database.CalendarEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** #267: where a new event starts out. */
class CalendarForNewEventTest {

    private fun calendar(name: String, isDefault: Boolean = false, isVisible: Boolean = true) =
        CalendarEntity(
            uid = name,
            accountKey = "a",
            calendarId = name,
            name = name,
            isDefault = isDefault,
            isVisible = isVisible,
        )

    @Test
    fun `the default, else the only one, else none`() {
        assertEquals(
            "b",
            calendarForNewEvent(listOf(calendar("a"), calendar("b", isDefault = true)))?.uid,
        )
        assertEquals("a", calendarForNewEvent(listOf(calendar("a")))?.uid)
        assertNull(calendarForNewEvent(listOf(calendar("a"), calendar("b"))))
        assertNull(calendarForNewEvent(emptyList()))
    }

    @Test
    fun `a hidden calendar is chosen only when there is no other`() {
        val hidden = calendar("h", isDefault = true, isVisible = false)

        assertEquals("a", calendarForNewEvent(listOf(hidden, calendar("a")))?.uid)
        assertEquals("h", calendarForNewEvent(listOf(hidden))?.uid)
    }
}
