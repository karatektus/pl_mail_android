package de.plmail.core.data

import de.plmail.core.database.TaskEntity
import de.plmail.jmap.tasks.Task
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test

/** The task editor's one rule worth pinning: it sends what changed and nothing else (#130). */
class TaskEditTest {
    private val berlin = ZoneId.of("Europe/Berlin")

    private val rent =
        TaskEntity(
            uid = "a#42",
            accountKey = "a",
            taskId = "42",
            listId = "7",
            title = "Pay rent",
            description = "Standing order failed",
            due = "2026-12-03T00:00:00",
            showWithoutTime = true,
            progress = Task.PROGRESS_NEEDS_ACTION,
            remindAt = "2026-12-03T08:00:00Z",
            priority = 5,
            isRepeating = true,
            repeat = "monthly",
        )

    @Test
    fun `an untouched task changes nothing`() {
        assertTrue(TaskEdit.of(rent, berlin).patchFor(rent, berlin).isEmpty)
    }

    @Test
    fun `the editor reads a day as a day, and a reminder as an instant`() {
        val edit = TaskEdit.of(rent, berlin)

        assertEquals(LocalDate.of(2026, 12, 3), edit.dueDay)
        assertNull(edit.dueTime)
        assertEquals(Instant.parse("2026-12-03T08:00:00Z"), edit.remindAt)
        assertEquals("monthly", edit.repeat)
    }

    @Test
    fun `a timed due date is moved onto the device's clock`() {
        // 09:00 in New York is 15:00 in Berlin.
        val call =
            rent.copy(
                due = "2026-12-03T09:00:00",
                timeZone = "America/New_York",
                showWithoutTime = false,
            )

        val edit = TaskEdit.of(call, berlin)

        assertEquals(LocalDate.of(2026, 12, 3), edit.dueDay)
        assertEquals(LocalTime.of(15, 0), edit.dueTime)
        // Read across zones and not touched: still nothing to send.
        assertTrue(edit.patchFor(call, berlin).isEmpty)
    }

    @Test
    fun `only the changed fields are sent`() {
        val patch =
            TaskEdit.of(rent, berlin).copy(title = "  Pay the rent ").patchFor(rent, berlin).build()

        assertEquals(setOf("title"), patch.keys)
        assertEquals("Pay the rent", patch["title"]?.jsonPrimitive?.content)
    }

    @Test
    fun `adding a time sends the due date whole, in the device's zone`() {
        val patch =
            TaskEdit.of(rent, berlin)
                .copy(dueTime = LocalTime.of(9, 30))
                .patchFor(rent, berlin)
                .build()

        assertEquals("2026-12-03T09:30:00", patch["due"]?.jsonPrimitive?.content)
        assertEquals("Europe/Berlin", patch["timeZone"]?.jsonPrimitive?.content)
        assertEquals("false", patch["showWithoutTime"]?.jsonPrimitive?.content)
    }

    @Test
    fun `clearing the due date, the reminder and the repeat sends nulls`() {
        val patch =
            TaskEdit.of(rent, berlin)
                .copy(dueDay = null, remindAt = null, repeat = null)
                .patchFor(rent, berlin)
                .build()

        assertEquals(JsonNull, patch["due"])
        assertEquals(JsonNull, patch["alerts"])
        assertEquals(JsonNull, patch["recurrenceRule"])
    }

    @Test
    fun `a custom rule is left alone, and so is everything the editor does not show`() {
        val custom = rent.copy(repeat = Task.REPEAT_CUSTOM)

        val patch =
            TaskEdit.of(custom, berlin).copy(notes = "Paid").patchFor(custom, berlin).build()

        // Priority is not on the editor and never travels; the custom rule is not rewritten.
        assertEquals(setOf("description"), patch.keys)
    }

    @Test
    fun `a move names the new list`() {
        val patch = TaskEdit.of(rent, berlin).copy(listId = "8").patchFor(rent, berlin).build()

        assertEquals(setOf("taskListIds"), patch.keys)
    }

    @Test
    fun `the cache shows the edit until the server answers`() {
        val edited =
            TaskEdit.of(rent, berlin)
                .copy(title = "Rent", dueTime = LocalTime.of(9, 30), repeat = null)
                .applyTo(rent, berlin)

        assertEquals("Rent", edited.title)
        assertEquals("2026-12-03T09:30:00", edited.due)
        assertEquals("Europe/Berlin", edited.timeZone)
        assertEquals(false, edited.showWithoutTime)
        assertEquals(false, edited.isRepeating)
        assertEquals(5, edited.priority)
    }
}
