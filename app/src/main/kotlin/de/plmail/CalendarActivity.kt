package de.plmail

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dagger.hilt.android.AndroidEntryPoint
import de.plmail.feature.calendar.CalendarScreen
import de.plmail.feature.calendar.DayRequest
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * The calendar when it is its own app, behind the `CalendarLauncher` alias. See
 * [SeparateAppActivity] for what the separate apps share and why each is an activity.
 *
 * **Which is also why there is nothing here that arbitrates between two tasks.** The obvious
 * alternative was one activity entered two ways, with an extra or an action telling it to come up
 * with `isCalendaring` already set. That version has a real problem: `MainActivity` is
 * `singleTask`, so there is exactly one instance of it, and both doors would be steering the same
 * instance and the same `isCalendaring` boolean. Two activities with two affinities have no shared
 * state to fight over, and that is the whole reason for the shape.
 *
 * Reminder notifications open the calendar here too, on the day they are about.
 */
@AndroidEntryPoint
class CalendarActivity : SeparateAppActivity() {

    /**
     * The day a tapped reminder asked for, until the calendar has shown it.
     *
     * Read from the intent only on a fresh start: after a rotation the intent is still the
     * reminder's, but the user may have paged away since, and the day was already shown once.
     */
    private var dayRequest by mutableStateOf<DayRequest?>(null)

    private var requests = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) request(intent)

        // Before setContent, so the first frame is drawn edge to edge rather
        // than being inset and then jumping. Same reasoning as MainActivity.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        setContent {
            PlMailAppTheme {
                WhenPaired(onNotPaired = ::openOnboarding) {
                    // The app bar's arrow means the same thing the gesture does
                    // in a task of one screen: leave. finish() and not
                    // finishAndRemoveTask(), because a user who backs out of an
                    // app expects to find it again in Recents.
                    CalendarScreen(
                        onBack = ::finish,
                        dayRequest = dayRequest,
                        onDayShown = { dayRequest = null },
                    )
                }
            }
        }
    }

    /** A second reminder tapped while the calendar is open: `singleTask` brings it here. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        request(intent)
    }

    private fun request(intent: Intent) {
        val day =
            intent.getStringExtra(EXTRA_DAY)?.let {
                try {
                    LocalDate.parse(it)
                } catch (_: DateTimeParseException) {
                    null
                }
            } ?: return

        dayRequest = DayRequest(day, ++requests)
    }

    companion object {
        /** The day to open on, ISO `2026-10-16`, from a tapped reminder. */
        const val EXTRA_DAY = "day"
    }
}
