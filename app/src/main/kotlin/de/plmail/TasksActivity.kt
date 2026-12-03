package de.plmail

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import de.plmail.feature.tasks.TasksScreen

/**
 * Tasks when they are their own app, behind the `TasksLauncher` alias. See [SeparateAppActivity]
 * for what the separate apps share and why each is an activity.
 */
@AndroidEntryPoint
class TasksActivity : SeparateAppActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        setContent {
            PlMailAppTheme {
                // finish() and not finishAndRemoveTask(), for the reason
                // CalendarActivity gives: an app backed out of is still in Recents.
                WhenPaired(onNotPaired = ::openOnboarding) { TasksScreen(onBack = ::finish) }
            }
        }
    }
}
