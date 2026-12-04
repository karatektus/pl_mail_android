package de.plmail.feature.compose

import de.plmail.jmap.methods.IntegrationEntry
import de.plmail.jmap.methods.TimelineBucket
import java.time.LocalDate
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

/** #182: the photo grid's day headings, as Immich writes them. */
class AttachFromDaysTest {

    private val today = LocalDate.of(2026, 12, 4)

    private fun photo(id: String, at: String?) =
        IntegrationEntry(id = id, name = "$id.jpg", modifiedAt = at, type = "image/jpeg")

    @Test
    fun `photos are headed by their day, with the year only when it is not this one`() {
        val days =
            byDay(
                listOf(
                    photo("a", "2026-12-03T18:00:00+01:00"),
                    photo("b", "2026-12-03T09:00:00+01:00"),
                    photo("c", "2025-07-14T12:00:00+02:00"),
                ),
                Locale.ENGLISH,
                today,
            )

        assertEquals(listOf("Thu, 3 Dec", "Mon, 14 Jul 2025"), days.map { it.first })
        assertEquals(
            listOf(listOf("a", "b"), listOf("c")),
            days.map { day -> day.second.map { it.id } },
        )
    }

    @Test
    fun `a photo with no date goes under no heading, and the service's order is kept`() {
        val days =
            byDay(
                listOf(photo("a", null), photo("b", "2026-12-01T10:00:00Z"), photo("c", null)),
                Locale.ENGLISH,
                today,
            )

        assertEquals(listOf(null, "Tue, 1 Dec", null), days.map { it.first })
    }

    @Test
    fun `a month is named in the app's language, the server's title only without one`() {
        val october = TimelineBucket("c", "2019", 10, "October 2019", month = "2019-10")

        assertEquals("Oktober 2019", monthName(october, Locale.GERMAN))
        assertEquals("October 2019", monthName(october.copy(month = null), Locale.GERMAN))
    }
}
