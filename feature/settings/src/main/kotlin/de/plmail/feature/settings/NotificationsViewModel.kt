package de.plmail.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import de.plmail.core.data.NotifiableScopes
import de.plmail.core.data.NotificationSettingsRepository
import de.plmail.core.data.ShadeAction
import de.plmail.core.data.ShadeActions
import de.plmail.core.data.ShadeActionsRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Which lists of mail may interrupt, read and written.
 *
 * Every switch writes and returns, exactly as [AppearanceViewModel] does: nothing is held locally
 * and applied on leaving, so there is no "apply" button to get wrong and no state to lose if the
 * screen is backed out of. The repository is the single source and the sync path reads the same
 * store, so a switch is true for the next sync rather than for the next launch.
 */
@HiltViewModel
class NotificationsViewModel
@Inject
constructor(
    private val settings: NotificationSettingsRepository,
    private val shadeActions: ShadeActionsRepository,
) : ViewModel() {

    val scopes: StateFlow<NotifiableScopes> =
        settings.scopes.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            // Empty rather than a loading flag. The list is read from the local
            // mailbox table and arrives in the same frame in practice; the one
            // state worth drawing is "this device has no labels yet", and an
            // empty list is already that.
            initialValue = NotifiableScopes(),
        )

    /** The two buttons beside Reply (#93). This phone's alone; nothing goes to the server. */
    val buttons: StateFlow<ShadeActions> =
        shadeActions.actions.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = ShadeActions(),
        )

    init {
        // The switches may have been changed in a browser since the phone last
        // looked; the screen is where that matters most.
        viewModelScope.launch { settings.refresh() }
    }

    fun setEnabled(key: String, enabled: Boolean) {
        viewModelScope.launch { settings.setEnabled(key, enabled) }
    }

    fun setFirstButton(action: ShadeAction) {
        viewModelScope.launch { shadeActions.setFirst(action) }
    }

    fun setSecondButton(action: ShadeAction) {
        viewModelScope.launch { shadeActions.setSecond(action) }
    }

    fun setReplyButton(offered: Boolean) {
        viewModelScope.launch { shadeActions.setReply(offered) }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
