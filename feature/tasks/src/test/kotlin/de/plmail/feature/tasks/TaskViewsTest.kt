package de.plmail.feature.tasks

import de.plmail.core.database.TaskEntity
import de.plmail.core.database.TaskListEntity
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class TaskViewsTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.of(2026, 12, 3)
    private val lists =
        listOf(
            TaskListEntity("a#l1", "a", "l1", "Home", isDefault = true),
            TaskListEntity("a#l2", "a", "l2", "Work"),
        )

    private fun task(
        id: String,
        due: String? = null,
        list: String = "l1",
        progress: String = "needs-action",
        completedAt: String? = null,
        parentId: String? = null,
        start: String? = null,
        remindAt: String? = null,
        timeZone: String? = null,
        sortOrder: Int = 0,
    ) =
        TaskEntity(
            uid = "a#$id",
            accountKey = "a",
            taskId = id,
            listId = list,
            title = id,
            due = due,
            start = start,
            timeZone = timeZone,
            showWithoutTime = timeZone == null && (due != null || start != null),
            progress = progress,
            completedAt = completedAt,
            remindAt = remindAt,
            parentId = parentId,
            sortOrder = sortOrder,
        )

    private fun myDay(vararg tasks: TaskEntity) =
        arrange(TaskView.MyDay, lists, tasks.toList(), today, berlin).associate {
            it.kind to it.rows.map { row -> row.task.taskId }
        }

    @Test
    fun `My Day holds what is due today or earlier, starting or reminding today`() {
        val sections =
            myDay(
                task("due-today", due = "2026-12-03T00:00:00"),
                task("overdue", due = "2026-11-30T00:00:00"),
                task("tomorrow", due = "2026-12-04T00:00:00"),
                task("starts-today", start = "2026-12-03T00:00:00"),
                task("reminds-today", remindAt = "2026-12-03T08:00:00Z"),
                task("undated"),
            )

        assertEquals(listOf("overdue"), sections[SectionKind.OVERDUE])
        assertEquals(
            setOf("due-today", "starts-today", "reminds-today"),
            sections[SectionKind.TODAY]?.toSet(),
        )
    }

    @Test
    fun `My Day keeps only what was finished today`() {
        val sections =
            myDay(
                task("done-today", progress = "completed", completedAt = "2026-12-03T07:00:00Z"),
                task("done-before", progress = "completed", completedAt = "2026-12-01T07:00:00Z"),
                // 23:30 UTC on the 2nd is half past midnight on the 3rd in Berlin.
                task("done-late", progress = "completed", completedAt = "2026-12-02T23:30:00Z"),
            )

        assertEquals(setOf("done-today", "done-late"), sections[SectionKind.DONE]?.toSet())
    }

    @Test
    fun `an instant is placed on the device's day, not the day it was written in`() {
        // 23:00 in New York on the 2nd is 05:00 in Berlin on the 3rd.
        val sections =
            myDay(task("call", due = "2026-12-02T23:00:00", timeZone = "America/New_York"))

        assertEquals(listOf("call"), sections[SectionKind.TODAY])
    }

    @Test
    fun `steps hang under their task and never stand alone`() {
        val sections =
            arrange(
                TaskView.InList("l1"),
                lists,
                listOf(
                    task("parent"),
                    task("step-2", parentId = "parent", sortOrder = 2),
                    task("step-1", parentId = "parent", sortOrder = 1, progress = "completed"),
                ),
                today,
                berlin,
            )

        val row = sections.single().rows.single()
        assertEquals("parent", row.task.taskId)
        assertEquals(listOf("step-1", "step-2"), row.steps.map { it.taskId })
        assertEquals(1, row.stepsDone)
    }

    @Test
    fun `a list shows its own tasks, open in its order and finished apart`() {
        val sections =
            arrange(
                TaskView.InList("l2"),
                lists,
                listOf(
                    task("b", list = "l2", sortOrder = 2),
                    task("a", list = "l2", sortOrder = 1),
                    task("elsewhere", list = "l1"),
                    task("done", list = "l2", progress = "completed"),
                ),
                today,
                berlin,
            )

        assertEquals(listOf(SectionKind.OPEN, SectionKind.DONE), sections.map { it.kind })
        assertEquals(listOf("a", "b"), sections[0].rows.map { it.task.taskId })
        assertEquals(listOf("done"), sections[1].rows.map { it.task.taskId })
    }

    @Test
    fun `My Day names the list, a list does not`() {
        val inMyDay =
            arrange(
                TaskView.MyDay,
                lists,
                listOf(task("t", due = "2026-12-03T00:00:00", list = "l2")),
                today,
                berlin,
            )
        val inList =
            arrange(TaskView.InList("l2"), lists, listOf(task("t", list = "l2")), today, berlin)

        assertEquals("Work", inMyDay.single().rows.single().listName)
        assertEquals(null, inList.single().rows.single().listName)
    }

    @Test
    fun `empty sections are left out`() {
        assertTrue(arrange(TaskView.MyDay, lists, emptyList(), today, berlin).isEmpty())
    }
}
