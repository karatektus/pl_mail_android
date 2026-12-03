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
    /** Present on a repeating task; the app shows that it repeats and leaves the rule alone. */
    val recurrenceRule: JsonElement? = null,
    val alerts: JsonElement? = null,
    val sortOrder: Int = 0,
    /** The task this is a step of. */
    @SerialName("plmail.org:parentId") val parentId: String? = null,
    /** The repeating task this finished entry was left by. */
    @SerialName("plmail.org:occurrenceOf") val occurrenceOf: String? = null,
) {
    val taskListId: String?
        get() = taskListIds.entries.firstOrNull { it.value }?.key

    val isRepeating: Boolean
        get() = recurrenceRule != null && recurrenceRule.toString() != "null"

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
    }
}
