package de.plmail.feature.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import de.plmail.core.data.TaskEdit
import de.plmail.core.data.TaskRefresh
import de.plmail.core.data.TaskWrite
import de.plmail.core.data.TasksRepository
import de.plmail.core.database.TaskEntity
import de.plmail.core.database.TaskListEntity
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TasksUiState(
    val view: TaskView = TaskView.MyDay,
    val lists: List<TaskListEntity> = emptyList(),
    val sections: List<TaskSection> = emptyList(),
    /** Whether the finished section is open; closed by default, as on the web. */
    val showDone: Boolean = false,
    /** Tasks whose steps are folded away. */
    val foldedSteps: Set<String> = emptySet(),
    val isRefreshing: Boolean = false,
    /** Whether the cache or a refresh has had its say, so "nothing to do" can be told apart. */
    val isLoaded: Boolean = false,
    /** The task open in the editor, or null for the lists. */
    val editor: TaskEditorState? = null,
) {
    /** The list a quick add lands in: the one on screen, else the default. */
    val addTarget: TaskListEntity?
        get() =
            when (view) {
                is TaskView.InList -> lists.firstOrNull { it.listId == view.listId }
                TaskView.MyDay -> lists.firstOrNull { it.isDefault } ?: lists.firstOrNull()
            }?.takeIf { it.mayWrite }

    val title: String?
        get() =
            (view as? TaskView.InList)
                ?.let { v -> lists.firstOrNull { it.listId == v.listId } }
                ?.name
}

/** One task in the editor: as the cache has it, and as the user has changed it so far. */
data class TaskEditorState(
    val task: TaskEntity,
    val steps: List<TaskEntity>,
    val draft: TaskEdit,
    /** The lists it can be moved to; empty when it cannot move (a step, a finished entry). */
    val moveTargets: List<TaskListEntity>,
    /** A list that mirrors somewhere read-only: shown, not changed. */
    val isReadOnly: Boolean,
    val isDirty: Boolean,
) {
    val canSave: Boolean
        get() = isDirty && draft.isValid && !isReadOnly
}

sealed interface TasksEvent {
    data class Failed(val message: String) : TasksEvent

    /** A reminder's task that is no longer there: deleted, or moved out of reach, since. */
    data object TaskGone : TasksEvent

    data object Offline : TasksEvent
}

@HiltViewModel
class TasksViewModel
@Inject
constructor(
    private val tasks: TasksRepository,
    private val clock: Clock,
) : ViewModel() {

    private val view = MutableStateFlow<TaskView>(TaskView.MyDay)
    private val showDone = MutableStateFlow(false)
    private val folded = MutableStateFlow(emptySet<String>())
    private val refreshing = MutableStateFlow(false)
    private val loaded = MutableStateFlow(false)
    private val editing = MutableStateFlow<String?>(null)
    private val draft = MutableStateFlow<TaskEdit?>(null)

    private val _events = Channel<TasksEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private val cache = combine(tasks.lists(), tasks.tasks()) { lists, all -> lists to all }

    private val controls =
        combine(view, showDone, folded, refreshing, loaded) { v, done, fold, busy, ready ->
            Controls(v, done, fold, busy, ready)
        }

    private val editorInput = combine(editing, draft) { uid, edit -> uid to edit }

    val state: StateFlow<TasksUiState> =
        combine(cache, controls, editorInput) { (lists, all), c, (uid, edit) ->
                // A list that went away on the web takes the screen back to My Day.
                val shown =
                    c.view.takeIf { v ->
                        v !is TaskView.InList || lists.any { it.listId == v.listId }
                    } ?: TaskView.MyDay

                TasksUiState(
                    view = shown,
                    lists = lists,
                    sections = arrange(shown, lists, all, today(), clock.zone),
                    showDone = c.showDone,
                    foldedSteps = c.folded,
                    isRefreshing = c.refreshing,
                    isLoaded = c.loaded || lists.isNotEmpty(),
                    editor = editorState(uid, edit, lists, all),
                )
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MILLIS), TasksUiState())

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            refreshing.value = true
            val outcome = tasks.refresh()
            refreshing.value = false
            loaded.value = true

            when (outcome) {
                TaskRefresh.Unreachable -> _events.send(TasksEvent.Offline)
                is TaskRefresh.Failed -> _events.send(TasksEvent.Failed(outcome.message))
                TaskRefresh.Refreshed,
                TaskRefresh.NoTasks -> Unit
            }
        }
    }

    fun show(next: TaskView) {
        view.value = next
    }

    fun toggleDone() {
        showDone.update { !it }
    }

    fun toggleSteps(task: TaskEntity) {
        folded.update { if (task.uid in it) it - task.uid else it + task.uid }
    }

    fun setCompleted(task: TaskEntity, completed: Boolean) {
        viewModelScope.launch { report(tasks.setCompleted(task, completed)) }
    }

    /** A quick add: into the list on screen, due today when added from My Day. */
    fun add(title: String) {
        val target = state.value.addTarget ?: return
        if (title.isBlank()) return
        val dueDay = today().takeIf { state.value.view == TaskView.MyDay }

        viewModelScope.launch {
            report(tasks.add(title, target.accountKey, target.listId, dueDay = dueDay))
        }
    }

    /**
     * Opens the task a tapped reminder is about (#130), by its JMAP id, once the cache has it.
     *
     * The reminder can be newer than the cache — a task set up on the web a minute ago — so a task
     * not there yet is waited for through the refresh under way, or one started for it; only when
     * that has had its say is it reported gone.
     */
    fun openTask(taskId: String) {
        viewModelScope.launch {
            val find =
                combine(cache, refreshing) { (_, all), busy ->
                    all.firstOrNull { it.taskId == taskId } to busy
                }

            var (task, busy) = find.first { (task, busy) -> task != null || !busy }

            if (task == null && !busy) {
                refresh()
                task = find.first { (task, busy) -> task != null || !busy }.first
            }

            if (task != null) open(task) else _events.send(TasksEvent.TaskGone)
        }
    }

    /** Opens [task] in the editor, a step's task when a step is tapped. */
    fun open(task: TaskEntity) {
        editing.value = task.uid
        draft.value = TaskEdit.of(task, clock.zone)
    }

    fun edit(change: (TaskEdit) -> TaskEdit) {
        draft.update { it?.let(change) }
    }

    /** Closes the editor without saving. */
    fun close() {
        editing.value = null
        draft.value = null
    }

    /**
     * Saves and closes. The list shows the change at once; a refusal comes back as a message and
     * the refresh puts the task back as the server has it.
     */
    fun save() {
        val editor = state.value.editor ?: return
        if (!editor.canSave) return
        close()

        viewModelScope.launch { report(tasks.save(editor.task, editor.draft, clock.zone)) }
    }

    /** Deletes the open task, and its steps with it. */
    fun delete() {
        val editor = state.value.editor ?: return
        if (editor.isReadOnly) return
        close()

        viewModelScope.launch { report(tasks.delete(editor.task)) }
    }

    /** A step added to the open task: saved at once, as on the web. */
    fun addStep(title: String) {
        val task = state.value.editor?.task ?: return
        val list = task.listId ?: return
        if (title.isBlank()) return

        viewModelScope.launch {
            report(tasks.add(title, task.accountKey, list, parentId = task.taskId))
        }
    }

    fun renameStep(step: TaskEntity, title: String) {
        viewModelScope.launch { report(tasks.rename(step, title)) }
    }

    fun deleteStep(step: TaskEntity) {
        viewModelScope.launch { report(tasks.delete(step)) }
    }

    /**
     * The editor's state, or null when nothing is open or the task has gone — deleted on the web,
     * or left behind by a refresh — which closes the editor rather than editing a ghost.
     */
    private fun editorState(
        uid: String?,
        edit: TaskEdit?,
        lists: List<TaskListEntity>,
        all: List<TaskEntity>,
    ): TaskEditorState? {
        val task = all.firstOrNull { it.uid == uid } ?: return null
        val draft = edit ?: return null
        val list = lists.firstOrNull { it.listId == task.listId }
        val movable = task.parentId == null && task.occurrenceOf == null

        return TaskEditorState(
            task = task,
            steps =
                all.filter { it.parentId == task.taskId && it.accountKey == task.accountKey }
                    .sortedWith(compareBy({ it.sortOrder }, { it.title })),
            draft = draft,
            moveTargets = if (movable) lists.filter { it.mayWrite } else emptyList(),
            isReadOnly = list?.mayWrite == false,
            isDirty = !draft.patchFor(task, clock.zone).isEmpty,
        )
    }

    private suspend fun report(outcome: TaskWrite) {
        if (outcome is TaskWrite.Refused) _events.send(TasksEvent.Failed(outcome.message))
    }

    private fun today(): LocalDate = LocalDate.now(clock)

    private data class Controls(
        val view: TaskView,
        val showDone: Boolean,
        val folded: Set<String>,
        val refreshing: Boolean,
        val loaded: Boolean,
    )

    private companion object {
        const val STOP_MILLIS = 5_000L
    }
}
