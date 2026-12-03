package de.plmail.feature.tasks

import de.plmail.core.database.TaskEntity
import de.plmail.core.database.TaskListEntity
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException

/** What the screen is looking at: the automatic day, or one list. */
sealed interface TaskView {
    data object MyDay : TaskView

    data class InList(val listId: String) : TaskView
}

/** A group of rows under one heading. */
enum class SectionKind {
    /** My Day: open and due before today. */
    OVERDUE,

    /** My Day: open and due, starting or reminding today. */
    TODAY,

    /** A list's open tasks, in the list's own order. */
    OPEN,

    /** Finished: today's in My Day, all of them in a list. */
    DONE,
}

data class TaskSection(val kind: SectionKind, val rows: List<TaskRow>)

/** One task as drawn, with its steps beneath it. */
data class TaskRow(
    val task: TaskEntity,
    val steps: List<TaskEntity>,
    val dueDay: LocalDate?,
    val isOverdue: Boolean,
    /** The list's name, shown in My Day where tasks from every list meet. */
    val listName: String?,
) {
    val stepsDone: Int
        get() = steps.count { it.isDone }
}

/**
 * The sections [view] draws from [tasks], the same rules as the web's pane (pl_mail
 * `TaskRepository::findForMyDay`): My Day is open tasks due today or earlier, starting today or
 * reminding today, and those finished today. Steps never stand on their own; they hang from their
 * task.
 */
fun arrange(
    view: TaskView,
    lists: List<TaskListEntity>,
    tasks: List<TaskEntity>,
    today: LocalDate,
    zone: ZoneId,
): List<TaskSection> {
    val steps = tasks.filter { it.parentId != null }.groupBy { it.parentId }
    val names = lists.associate { it.listId to it.name }
    val topLevel = tasks.filter { it.parentId == null }

    fun row(task: TaskEntity, inMyDay: Boolean): TaskRow {
        val due = task.dueDay(zone)

        return TaskRow(
            task = task,
            steps =
                steps[task.taskId].orEmpty().sortedWith(compareBy({ it.sortOrder }, { it.title })),
            dueDay = due,
            isOverdue = !task.isDone && due != null && due < today,
            listName = if (inMyDay) names[task.listId] else null,
        )
    }

    val soonestFirst =
        compareBy<TaskRow, LocalDate?>(nullsLast()) { it.dueDay }.thenBy { it.task.title }
    val latestDoneFirst = compareByDescending<TaskRow> { it.task.completedAt }

    val sections =
        when (view) {
            TaskView.MyDay -> {
                val open =
                    topLevel
                        .filter { !it.isDone && it.isForToday(today, zone) }
                        .map { row(it, inMyDay = true) }
                        .sortedWith(soonestFirst)
                val done =
                    topLevel
                        .filter { it.isDone && it.completedAt.dayIn(zone) == today }
                        .map { row(it, inMyDay = true) }
                        .sortedWith(latestDoneFirst)

                listOf(
                    TaskSection(SectionKind.OVERDUE, open.filter { it.isOverdue }),
                    TaskSection(SectionKind.TODAY, open.filterNot { it.isOverdue }),
                    TaskSection(SectionKind.DONE, done),
                )
            }
            is TaskView.InList -> {
                val inList = topLevel.filter { it.listId == view.listId }

                listOf(
                    TaskSection(
                        SectionKind.OPEN,
                        inList
                            .filterNot { it.isDone }
                            .sortedWith(compareBy({ it.sortOrder }, { it.title }))
                            .map { row(it, inMyDay = false) },
                    ),
                    TaskSection(
                        SectionKind.DONE,
                        inList
                            .filter { it.isDone }
                            .map { row(it, inMyDay = false) }
                            .sortedWith(latestDoneFirst),
                    ),
                )
            }
        }

    return sections.filter { it.rows.isNotEmpty() }
}

private fun TaskEntity.isForToday(today: LocalDate, zone: ZoneId): Boolean {
    val due = dueDay(zone)

    return (due != null && due <= today) || startDay(zone) == today || remindAt.dayIn(zone) == today
}

/** The day the task is due, on the device's calendar. */
fun TaskEntity.dueDay(zone: ZoneId): LocalDate? = localDay(due, zone)

fun TaskEntity.startDay(zone: ZoneId): LocalDate? = localDay(start, zone)

/**
 * A LocalDateTime of the task's to a day on the device: a day without a time is that day wherever
 * the phone is; an instant is placed in its own zone and moved to the device's.
 */
private fun TaskEntity.localDay(value: String?, zone: ZoneId): LocalDate? {
    val local =
        try {
            value?.let(LocalDateTime::parse)
        } catch (malformed: DateTimeParseException) {
            null
        } ?: return null

    val written = timeZone?.takeIf { !showWithoutTime }

    return try {
        written?.let {
            ZonedDateTime.of(local, ZoneId.of(it)).withZoneSameInstant(zone).toLocalDate()
        } ?: local.toLocalDate()
    } catch (unknownZone: DateTimeException) {
        local.toLocalDate()
    }
}

/** A UTC instant ("2026-12-03T09:14:00Z") to its day on the device. */
private fun String?.dayIn(zone: ZoneId): LocalDate? =
    try {
        this?.let { Instant.parse(it).atZone(zone).toLocalDate() }
    } catch (malformed: DateTimeParseException) {
        null
    }
