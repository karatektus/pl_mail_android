package de.plmail

import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.plmail.core.data.AppLocaleOverride

/**
 * What the calendar, tasks and contacts apps share: one screen of plMail in a task of its own.
 *
 * Each is reached through a launcher alias the user switches on in settings, disabled in the
 * manifest until they do. The drawer's own entry is untouched and still opens the same screen
 * inside [MainActivity]; this is a second door, not a replacement.
 *
 * **Why an activity per app at all.** The manifest carries the full argument; the short version is
 * that an `<activity-alias>` cannot declare `taskAffinity` or `launchMode` — both are outside the
 * attribute subset an alias may override, so an alias over [MainActivity] would inherit its
 * affinity and its `singleTask` and land in the mail's task. One card in Recents, no split screen.
 * The affinity has to be declared on an activity, so there has to be an activity.
 *
 * **Back is deliberately unhandled here.** Each screen takes the gesture for its own inner pages
 * and lets it fall through from its first one. Inside [MainActivity] `:app` catches it and puts the
 * mail list back; here nothing catches it, so the activity finishes and the task ends — which is
 * the requirement. Adding a handler is what would break it.
 */
abstract class SeparateAppActivity : ComponentActivity() {

    /**
     * The chosen language, for the reason [MainActivity.attachBaseContext] gives.
     *
     * Repeated per entry rather than shared through the process, because an activity's base context
     * is handed to the activity and each of these is a separate entry with a configuration of its
     * own. Below API 33 this task is *not* re-created when the language changes — the settings
     * screen is in the mail task and can only re-create what it is drawn in — so an open separate
     * app keeps the previous language until it is next started.
     */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleOverride.wrap(newBase))
    }

    /**
     * Hands an unpaired launch to the mail app, and takes this task away behind it.
     *
     * The icon can outlive the connection: signing out leaves it on the home screen, and it is left
     * there on purpose rather than being switched off underneath the user — an icon they added is
     * theirs, and pairing again brings the app back to it. What must not happen is the icon opening
     * an empty screen, so this sends them to the one screen that can help.
     *
     * `NEW_TASK` is stated rather than relied on. [MainActivity] is `singleTask` under a different
     * affinity and the system would move it out of this task regardless; saying so means the intent
     * reads as what it is instead of depending on that.
     *
     * `finishAndRemoveTask` and not `finish` here, and this is the one place the difference
     * matters: a task whose only screen bounced straight to onboarding has nothing worth returning
     * to, so leaving its card in Recents would leave a card that opens onboarding.
     */
    protected fun openOnboarding() {
        startActivity(
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )

        finishAndRemoveTask()
    }
}

/**
 * The check that there is a server behind a separate app, and its one screen once there is.
 *
 * The same three-state read [MainActivity] does, and for the same reason: `Unknown` is a real state
 * and collapsing it into "not paired" would bounce every cold launch through onboarding for a
 * frame. What differs is the answer to `None` — the mail app shows onboarding itself, and these
 * have nowhere to show it, so they hand over.
 */
@Composable
internal fun WhenPaired(
    onNotPaired: () -> Unit,
    viewModel: MainViewModel = hiltViewModel(),
    content: @Composable () -> Unit,
) {
    val connection by viewModel.connection.collectAsStateWithLifecycle()

    when (connection) {
        ConnectionState.Unknown -> Unit // The first frame, before the store has been read.
        ConnectionState.None -> LaunchedEffect(Unit) { onNotPaired() }
        is ConnectionState.Connected -> content()
    }
}
