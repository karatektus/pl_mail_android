package de.plmail.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import de.plmail.core.data.ConversationOrderRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The conversation order on the Appearance screen (#192).
 *
 * Its own view model rather than fields on [AppearanceViewModel], for the reason the home-screen
 * switches have one: everything there syncs with the web's appearance, and this is the phone's own
 * until the server publishes the web's choice.
 */
@HiltViewModel
class ConversationOrderViewModel
@Inject
constructor(private val order: ConversationOrderRepository) : ViewModel() {

    /** Null until read, so neither choice shows as picked before it is known. */
    val newestFirst: StateFlow<Boolean?> =
        order.newestFirst.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setNewestFirst(newestFirst: Boolean) {
        viewModelScope.launch { order.setNewestFirst(newestFirst) }
    }
}
