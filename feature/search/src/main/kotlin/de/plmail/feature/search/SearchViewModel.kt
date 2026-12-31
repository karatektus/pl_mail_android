package de.plmail.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dagger.hilt.android.lifecycle.HiltViewModel
import de.plmail.core.data.ContactSuggestions
import de.plmail.core.data.SearchRepository
import de.plmail.core.database.ThreadEntity
import de.plmail.core.datastore.RecentSearchStore
import de.plmail.jmap.mail.EmailAddress
import de.plmail.jmap.mail.MailboxRole
import de.plmail.jmap.search.SearchQuery
import java.time.LocalDate
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What the search screen is showing, apart from the rows.
 *
 * The rows are a [PagingData] stream of their own, because Paging owns its loading state and a
 * second copy of it here would drift.
 */
data class SearchUiState(
    val query: String = "",
    val recent: List<String> = emptyList(),
    /** The parsed query, so the chips can show what the string actually means. */
    val parsed: SearchQuery = SearchQuery(),
    /** Set once results come back empty; see [SearchViewModel.onEmptyResults]. */
    val emptyReason: EmptyReason? = null,
    /**
     * Whether the query is being typed rather than asked (#205).
     *
     * While it is, the screen offers ways to finish it — the query itself, people, earlier searches
     * — instead of results for a half-typed word. Submitting, or anything that writes a whole query
     * (a chip, a suggestion, a recent search), ends it.
     */
    val isEditing: Boolean = false,
    /** People whose address finishes the word being typed, best first. */
    val people: List<EmailAddress> = emptyList(),
) {
    /** Whether the box holds something worth running. */
    val isSearchable: Boolean
        get() = query.isNotBlank()

    /** Earlier searches that contain what is being typed, other than the query itself. */
    val matchingRecent: List<String>
        get() {
            val typed = query.trim()
            if (typed.isEmpty()) return emptyList()
            return recent.filter { it.contains(typed, ignoreCase = true) && it != typed }
        }
}

/** Why there is nothing to show, when there is nothing to show. */
sealed interface EmptyReason {

    /** Nothing has been typed. Show recents, not an apology. */
    data object NotAsked : EmptyReason

    /** The search ran and genuinely matched nothing. */
    data object NoMatches : EmptyReason
}

@HiltViewModel
class SearchViewModel
@Inject
constructor(
    private val search: SearchRepository,
    private val recents: RecentSearchStore,
    private val contacts: ContactSuggestions,
) : ViewModel() {

    private val _query = MutableStateFlow("")

    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    /** The matched fragments, keyed `accountKey#threadId` — the row's own identity. */
    val snippets = search.snippets

    /** Accounts skipped because `in:` named a mailbox they do not have. */
    val skipped = search.skipped

    /**
     * The results.
     *
     * Debounced, because this goes to a server on someone's home uplink and a request per keystroke
     * would queue behind itself — the session allows four concurrent requests, and a fast typist
     * produces more than that per second. [flatMapLatest] then abandons a query the moment a newer
     * one exists, so the rows can never be the answer to a prefix of what is now in the box.
     */
    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    val results: StateFlow<PagingData<ThreadEntity>> =
        _query
            .debounce { if (it.isBlank()) 0 else DEBOUNCE_MILLIS }
            .distinctUntilChanged()
            .flatMapLatest { query ->
                if (query.isBlank()) flowOf(PagingData.empty()) else search.search(query)
            }
            .cachedIn(viewModelScope)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PagingData.empty())

    init {
        viewModelScope.launch {
            recents.recent.collect { list -> _state.update { it.copy(recent = list) } }
        }

        // collectLatest, so a keystroke abandons the lookup for the one before
        // it; ContactSuggestions debounces and drops superseded calls itself.
        viewModelScope.launch {
            _state
                .map { if (it.isEditing) QueryEdits.wordBeingTyped(it.query) else "" }
                .distinctUntilChanged()
                .collectLatest { word -> _state.update { it.copy(people = lookUp(word)) } }
        }
    }

    /**
     * People for [word], or nobody.
     *
     * A failed lookup is an empty list rather than an error: suggestions are a convenience on top
     * of a search that works without them.
     */
    private suspend fun lookUp(word: String): List<EmailAddress> {
        if (word.length < MIN_PERSON_QUERY) return emptyList()

        return try {
            contacts.suggest(word, PEOPLE_LIMIT).filter { !it.email.isNullOrBlank() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            emptyList()
        }
    }

    /** Typed into the field: a query being written, so suggestions rather than results. */
    fun onQueryTyped(query: String) {
        onQueryChanged(query)
        _state.update { it.copy(isEditing = query.isNotBlank()) }
    }

    /** A quick filter chip that needs no choice was tapped. */
    fun onFilterTapped(filter: QuickFilter) {
        val now = _state.value
        val next = QueryEdits.toggle(now.query, filter, now.parsed)

        onQueryChanged(next)
        // `from:` is written so the name can be typed into it: that is still
        // a query being written. Every other chip makes a whole query.
        _state.update {
            it.copy(isEditing = filter == QuickFilter.FROM && !filter.isActive(now.parsed))
        }
    }

    /** An active chip's ✕, or a read-back chip for an operator with no quick filter. */
    fun onFilterRemoved(filter: QuickFilter) = ask(QueryEdits.remove(_state.value.query, filter))

    fun onOperatorRemoved(operator: String) =
        ask(QueryEdits.removeOperator(_state.value.query, operator))

    fun onDateChosen(range: DateRange) =
        ask(QueryEdits.chooseDate(_state.value.query, range, LocalDate.now()))

    fun onFolderChosen(role: MailboxRole) = ask(QueryEdits.chooseFolder(_state.value.query, role))

    /** A suggested person: their address finishes the word being typed, and the search runs. */
    fun onPersonChosen(email: String) {
        ask(QueryEdits.choosePerson(_state.value.query, email))
        onSubmit()
    }

    fun onClearRecents() {
        viewModelScope.launch { recents.clear() }
    }

    /** Puts a whole query in the box and shows its results. */
    private fun ask(query: String) {
        onQueryChanged(query)
        _state.update { it.copy(isEditing = false) }
    }

    fun onQueryChanged(query: String) {
        _query.value = query

        // Parsed on every keystroke so the chips describe what will actually
        // run. It is a string walk with no I/O -- cheaper than the recomposition
        // it feeds.
        _state.update {
            it.copy(
                query = query,
                parsed = SearchQuery.parse(query),
                // Any edit invalidates the previous verdict. Leaving it would
                // show "nothing older than March" against a query the user has
                // since rewritten.
                emptyReason = if (query.isBlank()) EmptyReason.NotAsked else null,
            )
        }
    }

    /**
     * Records the query as recent.
     *
     * On submit rather than on keystroke: recording as the user types would fill the list with
     * every prefix of what they meant.
     */
    fun onSubmit() {
        val query = _state.value.query
        _state.update { it.copy(isEditing = false) }

        viewModelScope.launch { recents.record(query) }
    }

    fun onRecentChosen(query: String) {
        onQueryChanged(query)
        onSubmit()
    }

    fun onForgetRecent(query: String) {
        viewModelScope.launch { recents.forget(query) }
    }

    /**
     * Called when Paging reports the list settled with no rows.
     *
     * A dated search used to get its own answer here: the server held a window of mail, so a query
     * reaching past it found nothing whether or not the message existed, and it cost a round trip
     * to say so honestly. The server keeps everything now, so a search that found nothing found
     * nothing — and the plain wording is the true one.
     */
    fun onEmptyResults() {
        _state.update {
            it.copy(
                emptyReason = if (it.isSearchable) EmptyReason.NoMatches else EmptyReason.NotAsked
            )
        }
    }

    /**
     * The results' scroll position, first visible row and its offset, while a result is open
     * (#290). Not state anybody observes: the screen reads it once when it comes back.
     */
    var resultsScroll: Pair<Int, Int> = 0 to 0

    /** Leaves search, dropping the rows so re-entering does not flash the last query's results. */
    fun onLeave() {
        resultsScroll = 0 to 0
        _query.value = ""
        _state.update { SearchUiState(recent = it.recent, emptyReason = EmptyReason.NotAsked) }

        viewModelScope.launch { search.clear() }
    }

    private companion object {
        /**
         * Long enough that a typed word is one request, short enough that the list feels live.
         * Search here is a network round trip, not a local index.
         */
        const val DEBOUNCE_MILLIS = 300L

        /** Below this a name matches half the address book; the composer waits as long. */
        const val MIN_PERSON_QUERY = 2

        /** Two or three people fit above the keyboard with the query and a recent search. */
        const val PEOPLE_LIMIT = 3
    }
}
