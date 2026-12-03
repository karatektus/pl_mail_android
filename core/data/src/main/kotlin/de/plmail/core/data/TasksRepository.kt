package de.plmail.core.data

import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import de.plmail.core.database.TaskEntity
import de.plmail.core.database.TaskListEntity
import de.plmail.core.datastore.CredentialStore
import de.plmail.jmap.client.JmapClient
import de.plmail.jmap.methods.SetError
import de.plmail.jmap.methods.TaskChanges
import de.plmail.jmap.methods.TaskGet
import de.plmail.jmap.methods.TaskListGet
import de.plmail.jmap.methods.TaskPatch
import de.plmail.jmap.methods.TaskSet
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.JmapError
import de.plmail.jmap.protocol.RequestBuilder
import de.plmail.jmap.protocol.StateToken
import de.plmail.jmap.tasks.Task
import de.plmail.jmap.tasks.TaskList
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The one thing the push path needs of [TasksRepository]: read again when the tasks moved. */
fun interface TasksPushRefresh {
    suspend fun refreshTasks()
}

/** How a task refresh ended. */
sealed interface TaskRefresh {
    data object Refreshed : TaskRefresh

    /** The server serves no tasks, or nothing is connected. */
    data object NoTasks : TaskRefresh

    /** Not reached; what the cache holds is what there is. */
    data object Unreachable : TaskRefresh

    data class Failed(val message: String) : TaskRefresh
}

/** How a task change ended. */
sealed interface TaskWrite {
    data object Saved : TaskWrite

    data class Refused(val message: String) : TaskWrite
}

/**
 * Tasks over JMAP (#130): draft-ietf-jmap-tasks-07 as plMail serves it, from the calendars'
 * account.
 *
 * **Cached in Room** and read in full: a user's lists and tasks are a few hundred rows, so a change
 * is answered by reading everything again rather than by applying a delta. The `TaskList` and
 * `Task` cursors only decide whether to read; a `cannotCalculateChanges` forgets them and reads.
 *
 * **Writes are optimistic**: the cache changes first, so a tick lands under the thumb, and the
 * refresh after the server's answer puts right whatever the server decided instead — a repeating
 * task ticked moves on to its next date and leaves a finished entry, which only the server knows.
 */
@Singleton
class TasksRepository
@Inject
constructor(
    private val database: PlMailDatabase,
    private val clients: AccountClients,
    private val credentials: CredentialStore,
) : TasksPushRefresh {
    private val refreshing = Mutex()

    override suspend fun refreshTasks() {
        refresh()
    }

    fun lists(): Flow<List<TaskListEntity>> = database.tasks().observeLists()

    fun tasks(): Flow<List<TaskEntity>> = database.tasks().observeTasks()

    /**
     * Whether the server serves tasks, for the drawer row. Asked again when the connection or the
     * accounts change, as for the calendar and contacts; false first, so a hanging probe never
     * holds up the drawer.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun isAvailable(): Flow<Boolean> =
        combine(credentials.connection, database.accounts().observeAll()) { connection, accounts ->
                connection?.address?.discoveryUrl to accounts.map { it.uid }
            }
            .distinctUntilChanged()
            .transformLatest {
                emit(
                    runCatching { clients.current()?.session()?.primaryTasksAccount != null }
                        .getOrDefault(false)
                )
            }
            .onStart { emit(false) }
            .distinctUntilChanged()

    /** Reads the lists and tasks again when the server says they changed, or when unsure. */
    suspend fun refresh(): TaskRefresh = refreshing.withLock {
        try {
            val (client, account, accountKey) = connection() ?: return TaskRefresh.NoTasks

            if (!unchanged(client, account, accountKey)) read(client, account, accountKey)

            TaskRefresh.Refreshed
        } catch (offline: IOException) {
            TaskRefresh.Unreachable
        } catch (unreachable: JmapError.Unreachable) {
            TaskRefresh.Unreachable
        } catch (failed: Exception) {
            TaskRefresh.Failed(failed.message ?: "The tasks could not be read.")
        }
    }

    /** Ticks a task or unticks it. */
    suspend fun setCompleted(task: TaskEntity, completed: Boolean): TaskWrite {
        database
            .tasks()
            .upsertTasks(
                listOf(
                    task.copy(
                        progress =
                            if (completed) Task.PROGRESS_COMPLETED else Task.PROGRESS_NEEDS_ACTION
                    )
                )
            )

        return write { account ->
            TaskSet(account, update = mapOf(task.taskId to TaskSet.progress(completed)))
        }
    }

    /** A new task with [title] in [listId], or a step of [parentId], due on [dueDay] if given. */
    suspend fun add(
        title: String,
        listId: String,
        parentId: String? = null,
        dueDay: LocalDate? = null,
    ): TaskWrite = write { account ->
        TaskSet(
            account,
            create =
                mapOf(NEW to TaskSet.newTask(title.trim(), listId, parentId, dueDay?.toString())),
        )
    }

    /**
     * Saves what the editor changed, and nothing else: see [TaskEdit.patchFor]. The cache shows the
     * edit at once; the refresh after the server's answer brings back what it made of it — a due
     * date on a list that keeps days only loses its time there, as on the web.
     */
    suspend fun save(task: TaskEntity, edit: TaskEdit, zone: ZoneId): TaskWrite {
        val patch = edit.patchFor(task, zone)
        if (patch.isEmpty) return TaskWrite.Saved

        database.tasks().upsertTasks(listOf(edit.applyTo(task, zone)))

        return write { account -> TaskSet(account, update = mapOf(task.taskId to patch.build())) }
    }

    /** Renames a step, or a task, without opening anything else of it. */
    suspend fun rename(task: TaskEntity, title: String): TaskWrite {
        if (title.isBlank() || title.trim() == task.title) return TaskWrite.Saved

        database.tasks().upsertTasks(listOf(task.copy(title = title.trim())))

        return write { account ->
            TaskSet(account, update = mapOf(task.taskId to TaskPatch().title(title.trim()).build()))
        }
    }

    /** Deletes a task, and its steps with it, as the web does. */
    suspend fun delete(task: TaskEntity): TaskWrite {
        database.tasks().deleteWithSteps(task.uid, task.accountKey, task.taskId)

        return write { account -> TaskSet(account, destroy = listOf(task.taskId)) }
    }

    // ── Plumbing ──────────────────────────────────────────────────────────

    private suspend fun write(build: (AccountId) -> TaskSet): TaskWrite {
        val outcome =
            try {
                val (client, account, _) =
                    connection() ?: return TaskWrite.Refused("This server does not serve tasks.")
                val request = request(client)
                val set = request.add(build(account))
                val failure: SetError? = client.send(request).result(set).firstFailure()

                failure?.let { TaskWrite.Refused(it.description ?: it.type) } ?: TaskWrite.Saved
            } catch (failed: Exception) {
                TaskWrite.Refused(failed.message ?: "The change could not be saved.")
            }

        // Either way: a saved change brings back what the server made of it, and a refused one
        // puts the optimistic change back.
        forget()
        refresh()

        return outcome
    }

    /** Drops the cursors, so the next refresh reads. */
    private suspend fun forget() {
        val (_, _, accountKey) = runCatching { connection() }.getOrNull() ?: return
        database.accounts().setTaskStates(accountKey, null, null)
    }

    private suspend fun unchanged(
        client: JmapClient,
        account: AccountId,
        accountKey: String,
    ): Boolean {
        val stored = database.accounts().byUid(accountKey) ?: return false
        val listState = stored.taskListState ?: return false
        val taskState = stored.taskState ?: return false

        val request = request(client)
        val lists = request.add(TaskChanges(TaskChanges.TASK_LIST, account, StateToken(listState)))
        val tasks = request.add(TaskChanges(TaskChanges.TASK, account, StateToken(taskState)))

        return try {
            val answers = client.send(request)
            answers.result(lists).isEmpty && answers.result(tasks).isEmpty
        } catch (resync: JmapError) {
            if (!resync.requiresResync) throw resync
            false
        }
    }

    private suspend fun read(client: JmapClient, account: AccountId, accountKey: String) {
        val request = request(client)
        val lists = request.add(TaskListGet(account))
        val tasks = request.add(TaskGet(account))
        val answers = client.send(request)
        val listResult = answers.result(lists)
        val taskResult = answers.result(tasks)

        database
            .tasks()
            .replace(
                accountKey,
                listResult.list.map { it.toEntity(accountKey) },
                taskResult.list.map { it.toEntity(accountKey) },
            )
        database.accounts().setTaskStates(accountKey, listResult.state, taskResult.state)
    }

    private suspend fun connection(): Triple<JmapClient, AccountId, String>? {
        val origin = credentials.connection.first()?.address?.origin ?: return null
        val client = clients.current() ?: return null
        val account = client.session().primaryTasksAccount ?: return null

        return Triple(client, account, StoreKey.account(origin, account.value))
    }

    private suspend fun request(client: JmapClient) =
        RequestBuilder(
            using = Capability.USING_TASKS,
            maxCallsInRequest = client.session().core.maxCallsInRequest,
        )

    private companion object {
        const val NEW = "new"
    }
}

internal fun TaskList.toEntity(accountKey: String) =
    TaskListEntity(
        uid = StoreKey.objectKey(accountKey, id),
        accountKey = accountKey,
        listId = id,
        name = name,
        color = color,
        sortOrder = sortOrder,
        isDefault = isDefault,
        mayWrite = myRights.mayWrite,
        isSynced = isSynced,
    )

internal fun Task.toEntity(accountKey: String) =
    TaskEntity(
        uid = StoreKey.objectKey(accountKey, id),
        accountKey = accountKey,
        taskId = id,
        listId = taskListId,
        title = title,
        description = description,
        start = start,
        due = due,
        timeZone = timeZone,
        showWithoutTime = showWithoutTime,
        progress = progress,
        completedAt = progressUpdated,
        remindAt = remindAt(),
        priority = priority,
        isRepeating = isRepeating,
        repeat = repeat,
        sortOrder = sortOrder,
        parentId = parentId,
        occurrenceOf = occurrenceOf,
    )
