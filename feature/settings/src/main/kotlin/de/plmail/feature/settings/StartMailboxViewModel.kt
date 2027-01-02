package de.plmail.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import de.plmail.core.data.LabelRepository
import de.plmail.core.data.ServerPreferencesRepository
import de.plmail.core.data.StartPlace
import de.plmail.core.data.UnifiedInboxRepository
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** One place the app can open on, as "Open on" lists it. */
data class StartChoice(
    /** What is stored, in [StartPlace]'s words. */
    val value: String,
    val kind: Kind,
    /** The inbox's or the label's own name; null for an unnamed inbox and the built-in rows. */
    val name: String? = null,
    /** How deep a label is nested, for the indent. */
    val depth: Int = 0,
) {
    enum class Kind {
        INBOX,
        ALL_MAIL,
        STARRED,
        LABEL,
    }
}

/**
 * Settings → Inbox → Account groups → Open on (#282, pl_mail#1403): where the app, and the web,
 * open. The places are the drawer's, in its order: the inboxes, All Mail where the person switched
 * it on, Starred, then the label rows.
 */
@HiltViewModel
class StartMailboxViewModel
@Inject
constructor(
    labels: LabelRepository,
    inboxes: UnifiedInboxRepository,
    private val preferences: ServerPreferencesRepository,
) : ViewModel() {

    val choices: StateFlow<List<StartChoice>> =
        combine(inboxes.navigable, labels.observeOwnLabels()) { shown, own ->
                val ids = shown.map { it.id }
                val shared = own.filter { it.account == null }

                buildList {
                    if (shown.isEmpty()) add(StartChoice(StartPlace.INBOX, StartChoice.Kind.INBOX))
                    shown.forEach {
                        add(
                            StartChoice(
                                StartPlace.ofInbox(it.id, ids),
                                StartChoice.Kind.INBOX,
                                it.name,
                            )
                        )
                    }
                    if (shared.any { it.role == ALL_MAIL_ROLE }) {
                        add(StartChoice(StartPlace.ALL_MAIL, StartChoice.Kind.ALL_MAIL))
                    }
                    add(StartChoice(StartPlace.STARRED, StartChoice.Kind.STARRED))
                    shared
                        .filter { it.role == null }
                        .forEach {
                            add(
                                StartChoice(
                                    value = StartPlace.ofLabel(it.path),
                                    kind = StartChoice.Kind.LABEL,
                                    name = it.name,
                                    depth = it.path.count { c -> c == '/' },
                                )
                            )
                        }
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), emptyList())

    /** The stored choice; a place no longer listed shows the Inbox chosen, where the app opens. */
    val chosen: StateFlow<String> =
        combine(preferences.prefs, choices) { prefs, listed ->
                prefs.startMailbox?.takeIf { value -> listed.any { it.value == value } }
                    ?: StartPlace.INBOX
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), StartPlace.INBOX)

    private val _failed = MutableStateFlow(false)

    /** Whether the last choice did not reach the server; nothing changed then. */
    val failed: StateFlow<Boolean> = _failed.asStateFlow()

    fun choose(value: String) {
        viewModelScope.launch {
            _failed.value =
                try {
                    !preferences.setStartMailbox(value)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    true
                }
        }
    }

    private companion object {
        const val STOP_TIMEOUT = 5_000L

        /** plMail's All Mail view over JMAP. */
        const val ALL_MAIL_ROLE = "all"
    }
}
