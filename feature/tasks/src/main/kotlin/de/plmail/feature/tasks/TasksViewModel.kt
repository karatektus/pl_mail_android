package de.plmail.feature.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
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

sealed interface TasksEvent {
    data class Failed(val message: String) : TasksEvent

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

    private val _events = Channel<TasksEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private val cache = combine(tasks.lists(), tasks.tasks()) { lists, all -> lists to all }

    private val controls =
        combine(view, showDone, folded, refreshing, loaded) { v, done, fold, busy, ready ->
            Controls(v, done, fold, busy, ready)
        }

    val state: StateFlow<TasksUiState> =
        combine(cache, controls) { (lists, all), c ->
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

        viewModelScope.launch { report(tasks.add(title, target.listId, dueDay = dueDay)) }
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
