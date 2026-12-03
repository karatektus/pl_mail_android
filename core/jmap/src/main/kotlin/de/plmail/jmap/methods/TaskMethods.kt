package de.plmail.jmap.methods

import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.JmapMethod
import de.plmail.jmap.protocol.StateToken
import de.plmail.jmap.tasks.Task
import de.plmail.jmap.tasks.TaskList
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * Task lists and tasks, draft-ietf-jmap-tasks-07 (#130). plMail serves them under
 * `urn:ietf:params:jmap:tasks` from the calendars' account.
 */

/** `TaskList/get`, all of them: a user has a handful. */
class TaskListGet(private val accountId: AccountId) : JmapMethod<TaskListGetResult> {
    override val name = "TaskList/get"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        put("ids", JsonNull)
    }

    override fun decode(json: Json, arguments: JsonObject): TaskListGetResult =
        json.decodeFromJsonElement(TaskListGetResult.serializer(), arguments)
}

@Serializable
data class TaskListGetResult(val state: String = "", val list: List<TaskList> = emptyList())

/** `Task/get`: all tasks when [ids] is null, else those. */
class TaskGet(private val accountId: AccountId, private val ids: List<String>? = null) :
    JmapMethod<TaskGetResult> {
    override val name = "Task/get"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)

        if (ids == null) put("ids", JsonNull)
        else put("ids", buildJsonArray { ids.forEach { add(it) } })
    }

    override fun decode(json: Json, arguments: JsonObject): TaskGetResult =
        json.decodeFromJsonElement(TaskGetResult.serializer(), arguments)
}

@Serializable
data class TaskGetResult(
    val state: String = "",
    val list: List<Task> = emptyList(),
    val notFound: List<String> = emptyList(),
)

/** `TaskList/changes` or `Task/changes`, by [type]. */
class TaskChanges(
    private val type: String,
    private val accountId: AccountId,
    private val sinceState: StateToken,
) : JmapMethod<TaskChangesResult> {
    override val name = "$type/changes"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        put("sinceState", sinceState.value)
        put("maxChanges", MAX_CHANGES)
    }

    override fun decode(json: Json, arguments: JsonObject): TaskChangesResult =
        json.decodeFromJsonElement(TaskChangesResult.serializer(), arguments)

    companion object {
        const val TASK_LIST = "TaskList"
        const val TASK = "Task"
        const val MAX_CHANGES = 256
    }
}

@Serializable
data class TaskChangesResult(
    val oldState: String = "",
    val newState: String = "",
    val hasMoreChanges: Boolean = false,
    val created: List<String> = emptyList(),
    val updated: List<String> = emptyList(),
    val destroyed: List<String> = emptyList(),
) {
    val isEmpty: Boolean
        get() = created.isEmpty() && updated.isEmpty() && destroyed.isEmpty() && !hasMoreChanges
}

/**
 * `Task/set`: [create] by creation id, [update] as patches by task id, [destroy] by id.
 *
 * Patches are JSON objects of the properties to change, as RFC 8620 §5.3 has them.
 */
class TaskSet(
    private val accountId: AccountId,
    private val create: Map<String, JsonObject> = emptyMap(),
    private val update: Map<String, JsonObject> = emptyMap(),
    private val destroy: List<String> = emptyList(),
) : JmapMethod<TaskSetResult> {
    override val name = "Task/set"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        if (create.isNotEmpty()) put("create", JsonObject(create))
        if (update.isNotEmpty()) put("update", JsonObject(update))
        if (destroy.isNotEmpty()) put("destroy", buildJsonArray { destroy.forEach { add(it) } })
    }

    override fun decode(json: Json, arguments: JsonObject): TaskSetResult =
        json.decodeFromJsonElement(TaskSetResult.serializer(), arguments)

    companion object {
        /**
         * A new task: a title in a list, and optionally the task it is a step of and the day it is
         * due, as "2026-12-03". A day is written the draft's way, midnight with `showWithoutTime`.
         */
        fun newTask(
            title: String,
            taskListId: String,
            parentId: String? = null,
            dueDay: String? = null,
        ): JsonObject = buildJsonObject {
            put("@type", "Task")
            put("title", title)
            put("taskListIds", buildJsonObject { put(taskListId, true) })
            parentId?.let { put("plmail.org:parentId", it) }
            dueDay?.let {
                put("due", "${it}T00:00:00")
                put("showWithoutTime", true)
            }
        }

        /** Ticked or unticked. */
        fun progress(completed: Boolean): JsonObject = buildJsonObject {
            put("progress", if (completed) Task.PROGRESS_COMPLETED else Task.PROGRESS_NEEDS_ACTION)
        }
    }
}

/**
 * An update to one task: only the properties named, so a property the app does not show — a start
 * date, a priority, a custom repeat rule — is never written over by one it does.
 *
 * Whole properties, never patch paths: plMail refuses those, and a task's `alerts` and
 * `recurrenceRule` are small enough to send whole.
 */
class TaskPatch {
    private val fields = linkedMapOf<String, JsonElement>()

    val isEmpty: Boolean
        get() = fields.isEmpty()

    fun title(title: String) = apply { fields["title"] = JsonPrimitive(title) }

    fun description(text: String) = apply { fields["description"] = JsonPrimitive(text) }

    /**
     * Due on [day] ("2026-12-03"), at [time] ("09:30") in [zone] when there is one; null [day] for
     * no due date. A day alone is the draft's midnight with `showWithoutTime`, so it is that day
     * wherever the reader is.
     */
    fun due(day: String?, time: String? = null, zone: String? = null) = apply {
        when {
            day == null -> fields["due"] = JsonNull
            time == null -> {
                fields["due"] = JsonPrimitive("${day}T00:00:00")
                fields["showWithoutTime"] = JsonPrimitive(true)
                fields["timeZone"] = JsonNull
            }
            else -> {
                fields["due"] = JsonPrimitive("${day}T$time:00")
                fields["showWithoutTime"] = JsonPrimitive(false)
                fields["timeZone"] = zone?.let(::JsonPrimitive) ?: JsonNull
            }
        }
    }

    /** The one reminder, at a UTC instant ("2026-12-03T08:00:00Z"), or none. */
    fun remindAt(utc: String?) = apply {
        fields["alerts"] =
            if (utc == null) JsonNull
            else
                buildJsonObject {
                    put(
                        REMINDER,
                        buildJsonObject {
                            put("@type", "Alert")
                            put(
                                "trigger",
                                buildJsonObject {
                                    put("@type", "AbsoluteTrigger")
                                    put("when", utc)
                                },
                            )
                        },
                    )
                }
    }

    /** One of [Task.REPEATS], or null for no repeat. A custom rule is never written from here. */
    fun repeat(frequency: String?) = apply {
        require(frequency == null || frequency in Task.REPEATS) { "not a plain repeat: $frequency" }

        fields["recurrenceRule"] =
            if (frequency == null) JsonNull
            else
                buildJsonObject {
                    put("@type", "RecurrenceRule")
                    put("frequency", frequency)
                }
    }

    /** Moves the task to another list. */
    fun list(taskListId: String) = apply {
        fields["taskListIds"] = buildJsonObject { put(taskListId, true) }
    }

    fun build(): JsonObject = JsonObject(fields)

    private companion object {
        /** The id the one alert is written under; the server keeps one reminder and no id. */
        const val REMINDER = "reminder"
    }
}

@Serializable
data class TaskSetResult(
    val newState: String = "",
    val created: Map<String, CreatedTask> = emptyMap(),
    val notCreated: Map<String, SetError> = emptyMap(),
    val updated: Map<String, JsonElement?> = emptyMap(),
    val notUpdated: Map<String, SetError> = emptyMap(),
    val destroyed: List<String> = emptyList(),
    val notDestroyed: Map<String, SetError> = emptyMap(),
) {
    fun firstFailure(): SetError? =
        notCreated.values.firstOrNull()
            ?: notUpdated.values.firstOrNull()
            ?: notDestroyed.values.firstOrNull()
}

@Serializable data class CreatedTask(val id: String)
