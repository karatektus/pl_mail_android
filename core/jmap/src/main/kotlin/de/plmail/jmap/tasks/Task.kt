package de.plmail.jmap.tasks

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A task list as draft-ietf-jmap-tasks-07 serves it (#130), with only what the app reads.
 *
 * plMail serves task lists from one account, the calendars' — see the server's
 * `docs/internals/jmap.md#tasks`.
 */
@Serializable
data class TaskList(
    val id: String,
    val name: String = "",
    val color: String? = null,
    val sortOrder: Int = 0,
    /** Where a new task lands when nothing else is said. */
    val isDefault: Boolean = false,
    val myRights: TaskListRights = TaskListRights(),
    /** A remote (Microsoft To Do, CalDAV) stands behind the list and owns its name. */
    @SerialName("plmail.org:isSynced") val isSynced: Boolean = false,
)

@Serializable
data class TaskListRights(
    val mayWrite: Boolean = false,
    val mayDelete: Boolean = false,
)

/**
 * A task, with only what the app reads.
 *
 * Dates are the draft's LocalDateTime strings ("2026-12-03T00:00:00"): a day without a time is
 * midnight with [showWithoutTime], an instant is wall-clock time in [timeZone].
 */
@Serializable
data class Task(
    val id: String,
    val uid: String = "",
    val taskListIds: Map<String, Boolean> = emptyMap(),
    val title: String = "",
    val description: String = "",
    val start: String? = null,
    val due: String? = null,
    val timeZone: String? = null,
    val showWithoutTime: Boolean = false,
    /** `needs-action`, `in-process`, `completed` or `cancelled`. */
    val progress: String = PROGRESS_NEEDS_ACTION,
    /** When it was completed, UTC, for a completed task. */
    val progressUpdated: String? = null,
    val priority: Int = 0,
    /** Present on a repeating task. See [repeat] for what the app makes of it. */
    val recurrenceRule: JsonElement? = null,
    val alerts: JsonElement? = null,
    val sortOrder: Int = 0,
    /** The task this is a step of. */
    @SerialName("plmail.org:parentId") val parentId: String? = null,
    /** The repeating task this finished entry was left by. */
    @SerialName("plmail.org:occurrenceOf") val occurrenceOf: String? = null,
    /**
     * A rule the server keeps but cannot say as a JSCalendar RecurrenceRule, as RFC 5545 text.
     * [recurrenceRule] is null beside it, and the task repeats all the same.
     */
    @SerialName("plmail.org:rrule") val rawRule: String? = null,
) {
    val taskListId: String?
        get() = taskListIds.entries.firstOrNull { it.value }?.key

    val isRepeating: Boolean
        get() = repeat != null

    /**
     * How the task repeats, as the web's editor offers it: [REPEATS] by name, [REPEAT_CUSTOM] for
     * any rule with more to it than a frequency (an interval, an end, chosen weekdays) or one only
     * [rawRule] carries, and null for a task that does not repeat. A custom rule is shown and left
     * alone, as the web leaves it, rather than flattened into the nearest plain one.
     */
    val repeat: String?
        get() {
            val rule = recurrenceRule as? JsonObject

            if (rule == null) return if (rawRule != null) REPEAT_CUSTOM else null

            val frequency = (rule["frequency"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val plain = rule.keys.all { it == "@type" || it == "frequency" }

            return if (plain && frequency in REPEATS) frequency else REPEAT_CUSTOM
        }

    /**
     * The earliest absolute reminder, UTC, or null. `alerts` is a map of id to Alert; plMail writes
     * at most one, with an `AbsoluteTrigger`. Offset triggers are not read.
     */
    fun remindAt(): String? =
        (alerts as? JsonObject)
            ?.values
            ?.mapNotNull { alert ->
                val trigger = (alert as? JsonObject)?.get("trigger") as? JsonObject
                (trigger?.get("when") as? JsonPrimitive)?.takeIf { it.isString }?.content
            }
            ?.minOrNull()

    companion object {
        const val PROGRESS_NEEDS_ACTION = "needs-action"
        const val PROGRESS_IN_PROCESS = "in-process"
        const val PROGRESS_COMPLETED = "completed"
        const val PROGRESS_CANCELLED = "cancelled"

        /** The repeats the web's editor offers, as JSCalendar frequencies. */
        val REPEATS = listOf("daily", "weekly", "monthly", "yearly")

        /** A rule none of [REPEATS] describes. Kept as it is; see [repeat]. */
        const val REPEAT_CUSTOM = "custom"
    }
}
