package de.plmail.core.data

import de.plmail.core.database.TaskEntity
import de.plmail.jmap.methods.TaskPatch
import de.plmail.jmap.tasks.Task
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/**
 * What the task editor shows and saves (#130), on the device's calendar and clock.
 *
 * The same fields as the web's editor: title, notes, a due day with an optional time, one reminder,
 * a plain repeat, and the list. [repeat] is one of [Task.REPEATS], [Task.REPEAT_CUSTOM] for a rule
 * the editor shows and does not touch, or null.
 */
data class TaskEdit(
    val title: String,
    val notes: String,
    val dueDay: LocalDate?,
    /** Null for a task due on a day, at no particular time. */
    val dueTime: LocalTime?,
    val remindAt: Instant?,
    val repeat: String?,
    val listId: String?,
) {
    /**
     * The update that turns [original] into this edit: only the fields that differ, so whatever the
     * editor does not show, and whatever was not touched, stays exactly as the server has it. Empty
     * when nothing changed.
     */
    fun patchFor(original: TaskEntity, zone: ZoneId): TaskPatch {
        val before = of(original, zone)
        val patch = TaskPatch()

        if (title.trim() != before.title) patch.title(title.trim())
        if (notes.trim() != before.notes.trim()) patch.description(notes.trim())

        if (dueDay != before.dueDay || dueTime != before.dueTime) {
            patch.due(
                day = dueDay?.toString(),
                time = dueDay?.let { dueTime }?.format(),
                zone = zone.id,
            )
        }

        if (remindAt != before.remindAt) {
            patch.remindAt(remindAt?.truncatedTo(ChronoUnit.SECONDS)?.toString())
        }

        // A custom rule is never written: choosing it is choosing to leave it alone.
        if (repeat != before.repeat && repeat != Task.REPEAT_CUSTOM) patch.repeat(repeat)

        if (listId != null && listId != before.listId) patch.list(listId)

        return patch
    }

    /** [original] with this edit laid over it, for the cache until the server answers. */
    fun applyTo(original: TaskEntity, zone: ZoneId): TaskEntity {
        val timed = dueDay != null && dueTime != null

        return original.copy(
            title = title.trim(),
            description = notes.trim(),
            // The wire's form, seconds included: the cache compares dates as text.
            due = dueDay?.let { "${it}T${(dueTime ?: LocalTime.MIDNIGHT).format()}:00" },
            timeZone = if (timed) zone.id else null,
            showWithoutTime = dueDay != null && !timed,
            remindAt = remindAt?.truncatedTo(ChronoUnit.SECONDS)?.toString(),
            repeat = repeat,
            isRepeating = repeat != null,
            listId = listId ?: original.listId,
        )
    }

    val isValid: Boolean
        get() = title.isNotBlank()

    companion object {

        /** [task] as the editor shows it, its dates moved onto [zone]'s calendar and clock. */
        fun of(task: TaskEntity, zone: ZoneId): TaskEdit {
            val due = task.due?.let(::localDateTime)
            val timed = due != null && !task.showWithoutTime
            val local =
                if (timed) {
                    val written =
                        task.timeZone?.let { name ->
                            try {
                                ZoneId.of(name)
                            } catch (unknown: DateTimeException) {
                                null
                            }
                        } ?: zone
                    ZonedDateTime.of(due, written).withZoneSameInstant(zone).toLocalDateTime()
                } else due

            return TaskEdit(
                title = task.title,
                notes = task.description,
                dueDay = local?.toLocalDate(),
                dueTime = if (timed) local?.toLocalTime() else null,
                remindAt =
                    task.remindAt?.let {
                        try {
                            Instant.parse(it)
                        } catch (malformed: DateTimeParseException) {
                            null
                        }
                    },
                repeat = task.repeat ?: if (task.isRepeating) Task.REPEAT_CUSTOM else null,
                listId = task.listId,
            )
        }

        private fun localDateTime(value: String): LocalDateTime? =
            try {
                LocalDateTime.parse(value)
            } catch (malformed: DateTimeParseException) {
                null
            }

        /** "09:30", the minutes the wire's LocalDateTime is written to. */
        private fun LocalTime.format(): String = "%02d:%02d".format(hour, minute)
    }
}
