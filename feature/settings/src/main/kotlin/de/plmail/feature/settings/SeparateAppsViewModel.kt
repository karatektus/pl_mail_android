package de.plmail.feature.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import de.plmail.core.data.CalendarRepository
import de.plmail.core.data.ContactsRepository
import de.plmail.core.data.SeparateApp
import de.plmail.core.data.SeparateAppIcons
import de.plmail.core.data.TasksRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * Which separate apps the launcher is showing, and which of them may be offered at all.
 *
 * **Nothing here is stored.** [isOn] is a cache of one binder call per app, refreshed on demand,
 * and the authority stays with `PackageManager` throughout — see [SeparateAppIcons] for why a
 * DataStore copy would be a second answer rather than a faster one. The state is held as a plain
 * `mutableStateOf` and not a flow because there is nothing to collect: the system publishes no
 * signal when a component's enabled state changes, so the honest shape is a value plus a [refresh]
 * the screen calls when it comes back into view.
 *
 * [offered] is the same question the drawer's rows ask, from the same sources. An instance whose
 * server publishes no calendar, tasks or contacts is a supported instance rather than a broken one,
 * and offering it a launcher icon for something it does not have would be worse than the drawer row
 * it already hides.
 */
@HiltViewModel
class SeparateAppsViewModel
@Inject
constructor(
    private val icons: SeparateAppIcons,
    calendars: CalendarRepository,
    tasks: TasksRepository,
    contacts: ContactsRepository,
) : ViewModel() {

    val offered: StateFlow<List<SeparateApp>> =
        combine(calendars.isAvailable(), tasks.isAvailable(), contacts.isAvailable()) {
                calendar,
                task,
                contact ->
                buildList {
                    if (calendar) add(SeparateApp.CALENDAR)
                    if (task) add(SeparateApp.TASKS)
                    if (contact) add(SeparateApp.CONTACTS)
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                // Nothing first, for the reason MainViewModel gives: a control
                // appears once there is evidence for it, rather than flashing in
                // and out of the screen at every launch.
                initialValue = emptyList(),
            )

    /**
     * Read once at construction rather than on first composition.
     *
     * The switches are drawn on the first frame they are on screen, and a value that arrived a
     * frame later would draw one off and then animate it on for a user who had already turned it
     * on. Three binder round trips with nothing of ours behind them are cheap enough to make in a
     * constructor.
     */
    var isOn by mutableStateOf(read())
        private set

    private fun read(): Set<SeparateApp> =
        SeparateApp.entries.filterTo(mutableSetOf()) {
            icons.isEnabled(it)
        }

    /**
     * Re-asks the system.
     *
     * Called when the screen resumes, because an icon can be gone without this app having been the
     * one to remove it: a user who disabled the component from a system settings screen, or a
     * restore that did not carry the override, would otherwise leave a switch claiming an icon that
     * is not on the home screen.
     */
    fun refresh() {
        isOn = read()
    }

    /**
     * Writes and re-reads, rather than assuming the write took.
     *
     * The same rule the appearance settings follow — every control writes immediately and there is
     * no staging state — but with one difference that matters here: what is written goes to the
     * system, so the value shown afterwards is what the system says rather than what was asked for.
     */
    fun setEnabled(app: SeparateApp, enabled: Boolean) {
        icons.setEnabled(app, enabled)
        refresh()
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
