package de.plmail.feature.contacts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import de.plmail.core.data.ContactBook
import de.plmail.core.data.ContactWrite
import de.plmail.core.data.ContactsRepository
import de.plmail.core.data.MailLocation
import de.plmail.jmap.contacts.ContactCard
import de.plmail.jmap.contacts.ContactDraft
import de.plmail.jmap.methods.DuplicatePair
import de.plmail.jmap.methods.ReferenceEmail
import de.plmail.jmap.protocol.ContactId
import de.plmail.jmap.protocol.JmapError
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ContactsUiState(
    val book: ContactBook? = null,
    val isLoading: Boolean = true,
    /** Why the book could not be read; shown instead of the list while there is none. */
    val loadFailed: Boolean = false,
    val query: String = "",
    val isSaving: Boolean = false,
    /** The mail exchanged with the contact on screen, by id; absent while it loads. */
    val references: Map<ContactId, List<ReferenceEmail>> = emptyMap(),
    /** Null until asked for. */
    val duplicates: List<DuplicatePair>? = null,
    val isFindingDuplicates: Boolean = false,
) {
    val shown: List<ContactCard>
        get() = book?.search(query).orEmpty()
}

/** Something to tell the user once. */
sealed interface ContactsEvent {
    data class Saved(val id: ContactId) : ContactsEvent

    data object Deleted : ContactsEvent

    /** [mergeRecordId] is what the snackbar's Undo sends back. */
    data class Merged(val mergeRecordId: String) : ContactsEvent

    data object MergeUndone : ContactsEvent

    /** A refusal or a failure; [detail] is the server's own words, when it gave some. */
    data class Failed(val detail: String?) : ContactsEvent

    /** A tapped email from the contact's mail, found: open its conversation. */
    data class OpenMail(val location: MailLocation) : ContactsEvent

    /** A tapped email no account has any more. */
    data object MailGone : ContactsEvent
}

@HiltViewModel
class ContactsViewModel @Inject constructor(private val contacts: ContactsRepository) :
    ViewModel() {

    private val _state = MutableStateFlow(ContactsUiState(book = contacts.book.value))
    val state: StateFlow<ContactsUiState> = _state.asStateFlow()

    private val _events = Channel<ContactsEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        // Writes refresh the book in the repository; following it here is what puts a contact
        // saved a moment ago into the list behind the editor.
        viewModelScope.launch {
            contacts.book.collect { book ->
                if (book != null) _state.update { it.copy(book = book, isLoading = false) }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, loadFailed = false) }
            runCatching { contacts.refresh() }
                .onFailure { _state.update { it.copy(isLoading = false, loadFailed = true) } }
        }
    }

    fun setQuery(query: String) = _state.update { it.copy(query = query) }

    /**
     * The editor's unsaved drafts, by editor. Here rather than in the screen, which a rotation
     * builds again: what was typed has to outlive it.
     */
    private val drafts = mutableMapOf<String, ContactDraft>()

    fun draft(editor: String): ContactDraft? = drafts[editor]

    fun keepDraft(editor: String, draft: ContactDraft) {
        drafts[editor] = draft
    }

    fun dropDraft(editor: String) {
        drafts.remove(editor)
    }

    /** Finds where a tapped email from the contact's mail lives, to open it there. */
    fun openMail(emailId: String) {
        viewModelScope.launch {
            runCatching { contacts.conversationOf(emailId) }
                .onSuccess { found ->
                    _events.send(found?.let(ContactsEvent::OpenMail) ?: ContactsEvent.MailGone)
                }
                .onFailure { _events.send(ContactsEvent.Failed(detailOf(it))) }
        }
    }

    fun loadReferences(id: ContactId) {
        viewModelScope.launch {
            runCatching { contacts.referenceEmails(id) }
                .onSuccess { list ->
                    _state.update { it.copy(references = it.references + (id to list)) }
                }
                .onFailure {
                    _state.update { it.copy(references = it.references + (id to emptyList())) }
                }
        }
    }

    /** Saves [draft]: a new contact in [addressBookId] when [original] is null. */
    fun save(original: ContactCard?, draft: ContactDraft, addressBookId: String?) {
        if (_state.value.isSaving) return

        viewModelScope.launch {
            _state.update { it.copy(isSaving = true) }
            val result = runCatching {
                if (original == null) contacts.create(draft, addressBookId ?: LOCAL_BOOK)
                else contacts.update(original, draft)
            }
            _state.update { it.copy(isSaving = false) }

            _events.send(
                result.fold(
                    onSuccess = { write ->
                        when (write) {
                            is ContactWrite.Saved -> ContactsEvent.Saved(write.id)
                            is ContactWrite.Refused -> ContactsEvent.Failed(write.error.description)
                        }
                    },
                    onFailure = { ContactsEvent.Failed(detailOf(it)) },
                )
            )
        }
    }

    fun delete(id: ContactId) {
        viewModelScope.launch {
            _events.send(
                runCatching { contacts.delete(id) }
                    .fold(
                        onSuccess = { write ->
                            when (write) {
                                is ContactWrite.Saved -> ContactsEvent.Deleted
                                is ContactWrite.Refused ->
                                    ContactsEvent.Failed(write.error.description)
                            }
                        },
                        onFailure = { ContactsEvent.Failed(detailOf(it)) },
                    )
            )
        }
    }

    fun findDuplicates() {
        viewModelScope.launch {
            _state.update { it.copy(isFindingDuplicates = true) }
            // The book too: a pair names both its cards, and one made on the web since the
            // list was read would leave the pair with nothing to draw.
            launch { runCatching { contacts.refresh() } }
            runCatching { contacts.duplicates() }
                .onSuccess { pairs ->
                    _state.update { it.copy(duplicates = pairs, isFindingDuplicates = false) }
                }
                .onFailure { error ->
                    _state.update { it.copy(isFindingDuplicates = false) }
                    _events.send(ContactsEvent.Failed(detailOf(error)))
                }
        }
    }

    fun merge(keep: ContactId, others: List<ContactId>) {
        viewModelScope.launch {
            runCatching { contacts.merge(keep, others) }
                .onSuccess { record ->
                    // The pair is gone; so is any other pair the merged contact was in.
                    _state.update { state ->
                        state.copy(
                            duplicates =
                                state.duplicates?.filterNot { pair ->
                                    pair.ids.any { it in others }
                                }
                        )
                    }
                    _events.send(ContactsEvent.Merged(record))
                }
                .onFailure { _events.send(ContactsEvent.Failed(detailOf(it))) }
        }
    }

    fun undoMerge(mergeRecordId: String) {
        viewModelScope.launch {
            runCatching { contacts.undoMerge(mergeRecordId) }
                .onSuccess {
                    _events.send(ContactsEvent.MergeUndone)
                    if (_state.value.duplicates != null) findDuplicates()
                }
                .onFailure { _events.send(ContactsEvent.Failed(detailOf(it))) }
        }
    }

    private fun detailOf(error: Throwable): String? =
        when (error) {
            is JmapError.MethodFailed -> error.description
            is JmapError.RequestRejected -> error.detail
            else -> null
        }

    private companion object {
        /** plMail's own book, for a server that lists none writable — which it never does. */
        const val LOCAL_BOOK = "plmail"
    }
}
