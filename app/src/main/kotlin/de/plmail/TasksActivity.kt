package de.plmail

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dagger.hilt.android.AndroidEntryPoint
import de.plmail.feature.tasks.TaskRequest
import de.plmail.feature.tasks.TasksScreen

/**
 * Tasks when they are their own app, behind the `TasksLauncher` alias. See [SeparateAppActivity]
 * for what the separate apps share and why each is an activity.
 *
 * A task's reminder opens here too, on its task (#130), as a calendar reminder opens
 * [CalendarActivity] on its day — whether or not the tasks have an icon of their own.
 */
@AndroidEntryPoint
class TasksActivity : SeparateAppActivity() {

    /**
     * The task a tapped reminder asked for, until the screen has asked for it. Read from the intent
     * only on a fresh start, for the reason [CalendarActivity] gives.
     */
    private var taskRequest by mutableStateOf<TaskRequest?>(null)

    private var requests = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) request(intent)

        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        setContent {
            PlMailAppTheme {
                // No arrow, for the reason CalendarActivity gives.
                WhenPaired(onNotPaired = ::openOnboarding) {
                    TasksScreen(
                        onBack = null,
                        taskRequest = taskRequest,
                        onTaskShown = { taskRequest = null },
                    )
                }
            }
        }
    }

    /** A second reminder tapped while the tasks are open: `singleTask` brings it here. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        request(intent)
    }

    private fun request(intent: Intent) {
        val taskId = intent.getStringExtra(EXTRA_TASK)?.takeIf { it.isNotBlank() } ?: return

        taskRequest = TaskRequest(taskId, ++requests)
    }

    companion object {
        /** The JMAP id of the task to open, from a tapped reminder. */
        const val EXTRA_TASK = "task"
    }
}
