package de.plmail.feature.mail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dagger.hilt.android.lifecycle.HiltViewModel
import de.plmail.core.data.AccountAttention
import de.plmail.core.data.AccountsRepository
import de.plmail.core.data.ActionOutcome
import de.plmail.core.data.ActionTarget
import de.plmail.core.data.CategoryArrivals
import de.plmail.core.data.CategoryDigest
import de.plmail.core.data.Connectivity
import de.plmail.core.data.DeltaSync
import de.plmail.core.data.FeedRepository
import de.plmail.core.data.InboxTabRepository
import de.plmail.core.data.Label
import de.plmail.core.data.LabelRepository
import de.plmail.core.data.LabelSelection
import de.plmail.core.data.MailAction
import de.plmail.core.data.MailActions
import de.plmail.core.data.MailCategory
import de.plmail.core.data.MailInbox
import de.plmail.core.data.MailPurge
import de.plmail.core.data.MailRepository
import de.plmail.core.data.MailTab
import de.plmail.core.data.MailView
import de.plmail.core.data.MessageLoader
import de.plmail.core.data.Outbox
import de.plmail.core.data.Pins
import de.plmail.core.data.PurgeOutcome
import de.plmail.core.data.RecentMoves
import de.plmail.core.data.ServerPreferencesRepository
import de.plmail.core.data.ShownThreads
import de.plmail.core.data.SwipeActions
import de.plmail.core.data.SwipeActionsRepository
import de.plmail.core.data.UndoableAction
import de.plmail.core.data.UnifiedInboxRepository
import de.plmail.core.data.isStartDestination
import de.plmail.core.data.withStarred
import de.plmail.core.data.within
import de.plmail.core.database.AccountEntity
import de.plmail.core.database.ThreadEntity
import de.plmail.jmap.methods.LabelGroupApply
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Something that is not answering, named so the banner can say which.
 *
 * [isWholeServer] decides the sentence, not just the noun. One account failing leaves the others
 * refreshing and is worth saying so; the *session* failing means nothing was reached, and the
 * reassurance that "the other accounts are still up to date" is then false about every row on the
 * screen. It is also the case with no account name available at all — the call that would have
 * listed them is the one that failed — so [displayName] is the address, and repeating it beside the
 * hostname produced "Could not reach http://10.0.2.2:8002 at 10.0.2.2".
 */
data class UnreachableAccount(
    val accountKey: String,
    val displayName: String,
    val isWholeServer: Boolean,
)

/**
 * The list's honest account of itself when the server is not there.
 *
 * Three facts rather than one boolean, because they are three different sentences and the app has
 * been guilty of collapsing them: the device has no network, the device has one and the server is
 * not answering, and changes are waiting to be sent. A phone in a lift and a NAS that has been
 * switched off need different words — one of them is fixable from the quick settings and the other
 * is not — and "N changes waiting" is what makes the first two survivable rather than alarming.
 */
data class OfflineState(
    val isOffline: Boolean,
    /** The server's address as stored, so the banner can name it rather than say "the server". */
    val host: String?,
    val pendingChanges: Int,
) {
    val isQuiet: Boolean
        get() = !isOffline && pendingChanges == 0
}

/** The "Label as" sheet, once its ticks have been resolved. */
data class LabelSheetState(
    val targets: List<ActionTarget>,
    val selection: LabelSelection,
    /** Every label these conversations can wear, hidden ones included (#211). */
    val labels: List<Label>,
)

/** The "Move to" sheet, once it is known where these conversations can go. */
data class MoveSheetState(
    val targets: List<ActionTarget>,
    val destinations: List<MoveDestination>,
    /** Label keys mail was last moved to, newest first. */
    val recent: List<String> = emptyList(),
)

@HiltViewModel
class MailViewModel
@Inject
constructor(
    private val feed: FeedRepository,
    private val mail: MailRepository,
    private val actions: MailActions,
    private val labelRepository: LabelRepository,
    private val deltaSync: DeltaSync,
    private val digest: CategoryDigest,
    private val shownThreads: ShownThreads,
    private val recentMoves: RecentMoves,
    private val inboxTabs: InboxTabRepository,
    private val loader: MessageLoader,
    swipeActions: SwipeActionsRepository,
    private val connectivity: Connectivity,
    outbox: Outbox,
    private val accounts: AccountsRepository,
    unifiedInboxes: UnifiedInboxRepository,
    private val pins: Pins,
    preferences: ServerPreferencesRepository,
    private val purger: MailPurge,
) : ViewModel() {

    /**
     * Whether Delete forever is offered in the bin and in Spam (#257, pl_mail#1401): the server has
     * it and the person switched the Delete-now buttons on.
     */
    private val _mayDeleteForever = MutableStateFlow(false)
    val mayDeleteForever: StateFlow<Boolean> = _mayDeleteForever.asStateFlow()

    /** What the last Delete forever came to, for one snackbar; null once shown. */
    private val _purged = MutableStateFlow<PurgeNotice?>(null)
    val purged: StateFlow<PurgeNotice?> = _purged.asStateFlow()
    private var nextPurgeId = 0L

    val autoAdvance: StateFlow<AutoAdvance> =
        preferences.prefs
            .map { AutoAdvance.fromWire(it.autoAdvance) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, AutoAdvance.LIST)

    /** Whether the server offers pins (#105); without them, pinning is hidden. */
    private val _pinsOffered = MutableStateFlow(false)
    val pinsOffered: StateFlow<Boolean> = _pinsOffered.asStateFlow()

    /**
     * A pin waiting on "Pin anyway?" (#105): the conversations it is for and how many the user
     * already has. Null when nothing is being asked.
     */
    private val _pinQuestion = MutableStateFlow<PinQuestion?>(null)
    val pinQuestion: StateFlow<PinQuestion?> = _pinQuestion.asStateFlow()

    /**
     * The unified inboxes the navigation draws (pl_mail#265), for the title over one of their
     * lists. Empty where it draws one inbox over every account.
     */
    val inboxes: StateFlow<List<MailInbox>> =
        unifiedInboxes.navigable.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = emptyList(),
        )

    /** Which accounts each inbox lists, by id: what a list scoped to one is paged over. */
    private val members: Flow<Map<String, Set<String>>> =
        unifiedInboxes.inboxes
            .map { all -> all.associate { it.id to it.accountKeys } }
            .distinctUntilChanged()

    private val _attention = MutableStateFlow<List<AccountAttention>>(emptyList())

    /**
     * The accounts that have stopped working badly enough to say so over the list (#121): no new
     * mail until they are fixed on the web. Read when the list opens and again on every pull.
     */
    val attention: StateFlow<List<AccountAttention>> = _attention.asStateFlow()

    /** Where the web app lives, for the banner's link to the health page. Null before pairing. */
    val webAppBase: StateFlow<String?> =
        accounts.webAppBase.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = null,
        )

    init {
        viewModelScope.launch { _pinsOffered.value = pins.offered() }
        viewModelScope.launch { _mayDeleteForever.value = purger.offered() }

        checkAttention()
    }

    private fun checkAttention() {
        viewModelScope.launch {
            // A failed read keeps what was shown: a banner about a broken
            // account should not vanish because one session fetch did.
            runCatching { accounts.attention() }
                .onSuccess { found -> _attention.value = found.filter { it.interrupts } }
        }
    }

    private val _isSyncing = MutableStateFlow(false)

    /**
     * Whether the sync a pull-to-refresh started is still running.
     *
     * Separate from Paging's own load state because Paging cannot see it: a pull is a delta sync,
     * which brings this list, every other list, and every read and flag state up to date without
     * re-paging anything. A spinner tied to the mediator alone would not show for it at all.
     */
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    /**
     * The server half of a pull-to-refresh.
     *
     * One `Email/changes` per account, which is the cheapest possible way to correct *everything*:
     * the projection puts each changed conversation into the lists it now belongs to, so pulling on
     * the inbox also fixes Promotions, every label list, and the read and starred state of anything
     * touched on another device. Re-paging would only correct the list being pulled, and would
     * throw away every row paged below its first page.
     *
     * Guarded rather than restarted, because a second pull while the first is in flight would ask
     * the same server the same question twice.
     *
     * The flag is raised here rather than inside the coroutine, and both halves of that matter: two
     * pulls in the same frame would otherwise both read `false` and both launch, and the indicator
     * would not appear until the sync had already been dispatched.
     */
    fun refresh() {
        if (_isSyncing.value) return

        _isSyncing.value = true

        checkAttention()

        viewModelScope.launch {
            try {
                deltaSync.syncAll()
            } finally {
                // In a `finally` because the flag is what dismisses the spinner:
                // a sync that threw would otherwise leave the list pinned under
                // an indicator that never stops.
                _isSyncing.value = false
            }
        }
    }

    private val announcements = ActionAnnouncements()
    val announcement: StateFlow<ActionAnnouncement?> = announcements.announcement

    private val _selection = MutableStateFlow<Set<String>>(emptySet())
    val selection: StateFlow<Set<String>> = _selection.asStateFlow()

    fun toggleSelected(uid: String) {
        _selection.update { if (uid in it) it - uid else it + uid }
    }

    fun clearSelection() {
        _selection.update { emptySet() }
    }

    /**
     * Applies an action and announces the result.
     *
     * The selection is cleared immediately rather than when the server answers: the rows are gone
     * from the list the moment the local write lands, and a selection referring to conversations
     * that are no longer shown is a checkbox nobody can uncheck.
     */
    /**
     * Deletes [targets] for good, once the person has said yes (#257). Sent now rather than queued,
     * and the rows leave only when the server has answered: see [MailPurge].
     */
    fun purge(targets: List<ActionTarget>) {
        if (targets.isEmpty()) return
        clearSelection()

        viewModelScope.launch {
            _purged.value = PurgeNotice(id = nextPurgeId++, outcome = purger.purge(targets))
        }
    }

    fun purgeShown(id: Long) {
        _purged.update { if (it?.id == id) null else it }
    }

    fun apply(action: MailAction, targets: List<ActionTarget>) {
        if (targets.isEmpty()) return
        clearSelection()

        viewModelScope.launch {
            // Past the user's own count of pins, ask before adding one: the server never
            // refuses a pin, so the question is the app's to put (#105).
            if (action is MailAction.Pin && action.pinned && pins.asksFirst()) {
                _pinQuestion.value = PinQuestion(targets, pins.count())
                return@launch
            }

            // Remembered for the top of the sheet next time. Only a label the
            // user made: the Inbox is always the first row anyway.
            (action as? MailAction.MoveTo)
                ?.target
                ?.takeIf { !it.isSystem }
                ?.let {
                    recentMoves.record(it)
                }

            val rest = fileInRows(action, targets)
            if (rest.isNotEmpty()) announcements.announce(actions.apply(action, rest))
        }
    }

    private val _folderQuestion = MutableStateFlow<FolderQuestion?>(null)

    /** "Create folders and move" or "Move only where it exists", as the web asks it (#293). */
    val folderQuestion: StateFlow<FolderQuestion?> = _folderQuestion.asStateFlow()

    /**
     * Label as and Move to a row of the merged list, for the mail whose account has no label of it
     * yet (#293), and the targets left for the mail actions, which have one.
     *
     * Where an account has the label, the change goes the way it always has: at once on screen,
     * queued when offline, with Undo. Only an account that has none needs the server to make it,
     * which `LabelGroup/apply` does.
     */
    private suspend fun fileInRows(
        action: MailAction,
        targets: List<ActionTarget>,
    ): List<ActionTarget> {
        val (label, kind, from) =
            when (action) {
                is MailAction.SetLabel ->
                    Triple(
                        action.label,
                        if (action.applied) LabelGroupApply.Action.ADD
                        else LabelGroupApply.Action.REMOVE,
                        null,
                    )
                is MailAction.MoveTo ->
                    Triple(
                        action.target ?: return targets,
                        LabelGroupApply.Action.MOVE,
                        action.leaving,
                    )
                else -> return targets
            }

        if (label.groupId == null) return targets

        val unbound = targets.filter { target ->
            label.bindings.none { it.accountKey == target.accountKey }
        }
        // Taking off a label the account does not have leaves nothing to do there.
        if (unbound.isEmpty() || kind == LabelGroupApply.Action.REMOVE)
            return targets - unbound.toSet()

        val filed = labelRepository.applyRow(label, unbound, kind, from)

        if (filed.folderNeeded.isNotEmpty()) {
            _folderQuestion.value =
                FolderQuestion(label, from, filed.folderNeeded, filed.folderAccounts)
        }
        filed.failure?.let {
            announcements.announce(
                ActionOutcome.Rejected(UndoableAction(action, unbound, emptyList()), it)
            )
        }

        return targets - unbound.toSet()
    }

    /** The answer to [folderQuestion]: make the folders and move, or move only where they exist. */
    fun answerFolderQuestion(makeFolders: Boolean) {
        val question = _folderQuestion.value ?: return
        _folderQuestion.value = null

        viewModelScope.launch {
            labelRepository.applyRow(
                question.label,
                question.targets,
                LabelGroupApply.Action.MOVE,
                question.from,
                makeFolder = makeFolders,
            )
        }
    }

    fun dismissFolderQuestion() {
        _folderQuestion.value = null
    }

    /** "Pin anyway": the pin the question was about, made. */
    fun confirmPin() {
        val question = _pinQuestion.value ?: return
        _pinQuestion.value = null

        viewModelScope.launch {
            announcements.announce(actions.apply(MailAction.Pin(true), question.targets))
        }
    }

    fun dismissPinQuestion() {
        _pinQuestion.value = null
    }

    fun undo(undoable: UndoableAction) {
        viewModelScope.launch { announcements.announce(actions.undo(undoable)) }
    }

    fun announcementShown(id: Long) {
        announcements.shown(id)
    }

    /**
     * Whether the list on screen merges more than one account.
     *
     * What decides whether a row carries its account's mark: on a single-account install every row
     * would carry the same one, which is decoration rather than information — and the setting that
     * turns the mark on is the user's, so it must not become the reason a mark appears where it
     * says nothing.
     *
     * The account *list* rather than the rows: a merge of two accounts where one happens to have
     * contributed nothing to the current page is still a list where the marks mean something, and
     * deriving this from the rows would flicker the mark on and off as the user scrolled.
     */
    /** Every account by key: what a row's account mark is coloured from (#132). */
    /** Shared mailboxes that are gone, to be said once (#193). */
    val revoked: StateFlow<List<String>> = mail.revoked

    fun revocationSeen(name: String) = mail.revocationSeen(name)

    val accountsByKey: StateFlow<Map<String, AccountEntity>> =
        mail
            .observeAccounts()
            .map { accounts -> accounts.associateBy { it.uid } }
            .distinctUntilChanged()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyMap(),
            )

    val isMerged: StateFlow<Boolean> =
        mail
            .observeAccounts()
            .map { it.size > 1 }
            .distinctUntilChanged()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                // False until told otherwise: an unmarked row is the shape this
                // list has always had, and a mark that appears a frame late is
                // better than one that appears and then vanishes.
                initialValue = false,
            )

    /**
     * Whether this server classifies mail, for the one thing that needs it: the list's title.
     *
     * Deliberately not what decides which list is drawn — see [MailView.START].
     */
    val hasCategories: StateFlow<Boolean> =
        labelRepository
            .observeHasCategories()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = false,
            )

    /** Every place mail can be browsed. The sidebar reads the same list through its own VM. */
    val labels: StateFlow<List<Label>> =
        labelRepository
            .observePlaces()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyList(),
            )

    private val _labelSheet = MutableStateFlow<LabelSheetState?>(null)
    val labelSheet: StateFlow<LabelSheetState?> = _labelSheet.asStateFlow()

    /**
     * Opens the sheet over a set of conversations, having first worked out which labels they carry.
     *
     * Resolved before the sheet is shown rather than inside it, so the ticks are right on the first
     * frame. A sheet that opens with everything unticked and then corrects itself teaches people
     * that the ticks cannot be trusted.
     */
    fun openLabelSheet(targets: List<ActionTarget>) {
        if (targets.isEmpty()) return

        viewModelScope.launch {
            val offered = labelRepository.labelsFor(targets)
            val applied = labelRepository.appliedTo(offered, targets)

            _labelSheet.update { LabelSheetState(targets, applied, offered) }
        }
    }

    fun closeLabelSheet() {
        _labelSheet.update { null }
    }

    /** What a swipe on a row does, in each direction. The user's, from Appearance. */
    val swipes: StateFlow<SwipeActions> =
        swipeActions.actions.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = SwipeActions(),
        )

    /**
     * The tabs a conversation can be moved into, for "Move to" and for the snackbar that names
     * them. Empty on a server without the extension, where there is no move to offer.
     */
    val tabs: StateFlow<List<MailTab>> =
        inboxTabs.movable.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = emptyList(),
        )

    private val _moveSheet = MutableStateFlow<MoveSheetState?>(null)
    val moveSheet: StateFlow<MoveSheetState?> = _moveSheet.asStateFlow()

    /**
     * Opens "Move to" over a set of conversations, from the list [view] is showing.
     *
     * The view is what decides which label comes off, so it is taken from the caller — the pane
     * that is on screen — rather than read back here, and the rows are resolved before the sheet is
     * shown for the reason the label sheet's ticks are.
     */
    fun openMoveSheet(view: MailView, targets: List<ActionTarget>) {
        if (targets.isEmpty()) return

        viewModelScope.launch {
            val known = labelRepository.placesFor(targets)
            val applied = labelRepository.appliedTo(known, targets)

            val recent = recentMoves.keys.first()
            // Read rather than taken from [tabs], which is only collected while
            // something on screen is watching it.
            // None for a shared mailbox (#193): the tabs divide the person's own mail.
            val isShared = targets.any { accountsByKey.value[it.accountKey]?.isShared == true }
            val movable = if (isShared) emptyList() else inboxTabs.movable.first()

            _moveSheet.update {
                MoveSheetState(
                    targets,
                    moveDestinations(view, known, targets, applied, movable),
                    recent,
                )
            }
        }
    }

    fun closeMoveSheet() {
        _moveSheet.update { null }
    }

    private val shown = MutableStateFlow(MailView.START)

    /** Which list the screen is showing. */
    fun show(view: MailView) {
        // A badge says "this arrived since you last looked at *this list*", so
        // it does not follow the user to another one. Leaving the set alone
        // would badge a conversation in Promotions because it was new in the
        // digest that sent you there.
        if (shown.value.feedId != view.feedId) _badgedNew.value = emptySet()

        shown.value = view
    }

    /**
     * Whether this list should be forced to its first row, asked once per destination per process.
     *
     * The app was opening part-way down its own inbox, with the new-mail bundles scrolled off the
     * top — which is the one thing they exist to be seen. `LazyColumn`'s default state is
     * `rememberSaveable`, so a scroll offset is written into the saved instance state and handed
     * back when Android restarts a process it had killed. The list then restores to row forty of a
     * list whose rows have not been paged in yet.
     *
     * A `LaunchedEffect` in the screen cannot tell those cases apart on its own: a configuration
     * change also recreates the composition, and rotating a phone must *keep* your place. This
     * ViewModel is exactly the thing that survives the one and not the other, so the question is
     * answered here. Returning true consumes it — a screen that asks twice for the same list is a
     * screen that scrolled the user back to the top while they were reading.
     *
     * Opening a conversation and coming back is not affected: the ViewModel outlives the reader, so
     * the answer is already spent by then.
     */
    fun claimStartAtTop(feedId: String): Boolean = startedAtTop.add(feedId)

    /**
     * The destinations already positioned in this process.
     *
     * A plain set rather than state: nothing recomposes on it, and it is only ever touched from
     * [claimStartAtTop] on the main thread.
     */
    private val startedAtTop = mutableSetOf<String>()

    /**
     * Records that these conversations have been drawn.
     *
     * What retires the New marker — for the browser as well as for this device, because it goes to
     * the server rather than into a local note. Called from the list as rows compose, so "shown"
     * means shown rather than fetched: paging, a notification and the body prefetcher all put
     * conversations on the device without anybody having seen them.
     *
     * Cheap to call repeatedly. [ShownThreads] narrows against the cache before it queues anything,
     * so a list redrawing the same page reports nothing.
     */
    fun threadsShown(rows: List<ThreadEntity>) {
        // Remembered before it is reported, and that ordering is the point. See
        // `badgedNew`.
        _badgedNew.update { badged -> badged + rows.mapTo(mutableSetOf()) { it.uid } }

        rows
            .groupBy { it.accountKey }
            .forEach { (accountKey, forAccount) ->
                shownThreads.report(accountKey, forAccount.map { it.threadId })
            }
    }

    /**
     * Downloads the conversations on screen, once the list has come to rest on them.
     *
     * On a network that costs nothing per byte only: on mobile data, a conversation scrolled past
     * is not a conversation somebody asked to download. One request per account for every row in
     * view, so the first open of each draws from the cache instead of waiting on the server.
     */
    fun rowsAtRest(uids: List<String>) {
        if (uids.isEmpty() || !connectivity.isUnmetered()) return

        viewModelScope.launch {
            uids
                .mapNotNull { mail.threadByUid(it) }
                .groupBy { it.accountKey }
                .forEach { (accountKey, threads) ->
                    // Each account its own: one unreachable server must not
                    // stop the others' rows from being fetched.
                    runCatching { loader.prefetch(accountKey, threads.map { it.threadId }) }
                        .onFailure { if (it is CancellationException) throw it }
                }
        }
    }

    /**
     * Starts downloading a conversation as the finger lands, so the reader the release opens finds
     * it already arriving. The reader's own load waits for this one rather than asking twice.
     */
    fun rowPressed(thread: ThreadEntity) {
        viewModelScope.launch {
            runCatching { loader.prefetch(thread.accountKey, listOf(thread.threadId)) }
                .onFailure { if (it is CancellationException) throw it }
        }
    }

    private val _badgedNew = MutableStateFlow(emptySet<String>())

    /**
     * Which rows keep their **New** badge while this list is on screen.
     *
     * The badge cannot be drawn from `ThreadEntity.isNew` directly, and the reason is the marker's
     * own definition: it means *never put in front of this user*, so drawing the row is precisely
     * what spends it. The phone reports the display through `Thread/set`, the row is cleared
     * locally the moment that is accepted, and a badge reading the column would appear and vanish
     * inside a second while somebody was looking straight at it.
     *
     * So the answer is held here instead: a row that was new when it was first drawn stays badged
     * for as long as the list is showing. That is the same bargain the web makes — its badge is
     * visible on the render that consumed the marker and gone on the next one — and it is what
     * makes "new since I last looked" a thing a person can actually act on.
     *
     * Cleared when the destination changes, in [show]. Not persisted: after a process restart the
     * server has already been told, so there is nothing left that is new, and restoring the set
     * would be the phone badging mail on the strength of its own memory rather than the marker.
     */
    val badgedNew: StateFlow<Set<String>> = _badgedNew.asStateFlow()

    /**
     * Spends a badge, because the user has now read the thing it was pointing at.
     *
     * The badge is held for as long as the list is on screen — see [badgedNew] — so that it does
     * not vanish under somebody while they are looking at it. Opening the conversation is the one
     * event that has to break that hold: coming back from a message you have just read to a row
     * still shouting "New" is the app failing to notice what you did, and it is the state a user
     * reported.
     *
     * Only the row that was opened. The rest of the badges are still true.
     */
    fun threadOpened(thread: ThreadEntity) {
        _badgedNew.update { badged -> badged - thread.uid }
    }

    /**
     * The categories with mail the user has not looked at, for the rows above Primary.
     *
     * Drawn only on Primary, and filtered here rather than in the screen so the flow is not
     * recomputed for every other list: the digest is about mail that is *elsewhere*, and elsewhere
     * has no meaning while the user is browsing a label.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val arrivals: StateFlow<List<CategoryArrivals>> =
        shown
            .flatMapLatest { view ->
                val inbox = view.inbox

                when {
                    view == MailView.START -> digest.arrivals
                    // One unified inbox's Primary tells of that inbox's mail only.
                    inbox != null && view == MailView.Category(MailCategory.PRIMARY, inbox) ->
                        members
                            .map { it[inbox].orEmpty() }
                            .distinctUntilChanged()
                            .flatMapLatest { digest.arrivalsIn(it) }
                    else -> flowOf(emptyList())
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyList(),
            )

    /**
     * Which list is on screen, as the feed layer understands it.
     *
     * The Inbox *label* collapses onto [MailView.START], because on this app's navigation they are
     * one destination reached two ways — the sidebar draws an Inbox row on a server with no
     * classifier, and Primary is what that row means. Collapsing is not tidiness: the sidebar
     * arrives a moment after the first frame, so the list is created showing Primary and then told
     * about the Inbox label, and without this the second one cancels the page already in flight and
     * starts again for the same rows.
     *
     * The other four categories do not collapse into anything, and must not. Each is a narrower
     * list, and folding them would silently drop mail from whichever ran second.
     */
    private val shownFeed: Flow<MailView> =
        shown
            .map { view -> if (view.isStartDestination) MailView.START else view }
            .distinctUntilChanged { old, new -> old.feedId == new.feedId }

    /**
     * `cachedIn` so the pages survive a rotation.
     *
     * Without it the list re-collects on every configuration change, which on this product means
     * re-querying somebody's NAS because the user turned their phone sideways.
     *
     * `flatMapLatest` rather than a pager per label held open: switching label has to cancel the
     * previous list's loading, or a slow first page for Archive keeps writing into the feed table
     * after the user has moved on to Sent.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val threads: Flow<PagingData<ThreadEntity>> =
        // Rebuilt when the inbox switches between tabs and one list as well
        // (#11): a pager reads that answer once, when it is built, so the one
        // on screen would go on paging Primary under the old filter -- and
        // refill it with the old filter's rows after the switch had cleared
        // them.
        // Built again when the accounts of the unified inbox on screen change,
        // because its pager was built over the old ones.
        // And when an account's Inbox binding arrives (#115): every inbox list
        // leaves out an account without one, and the pager on screen was built
        // without it. Only for the inbox lists, which are the ones it changes.
        combine(shownFeed, inboxTabs.wantsTabs, members, feed.inboxBound) {
                view,
                wants,
                members,
                bound ->
                PagerKey(
                    view,
                    wants,
                    view.inbox?.let { members[it] },
                    bound.takeIf { view !is MailView.Labelled },
                )
            }
            .distinctUntilChanged { old, new ->
                old.view.feedId == new.view.feedId &&
                    old.wantsTabs == new.wantsTabs &&
                    old.members == new.members &&
                    old.inboxBound == new.inboxBound
            }
            .flatMapLatest { feed.forView(it.view) }
            .cachedIn(viewModelScope)

    /**
     * How many conversations the list on screen actually holds, or null before that is known.
     *
     * The screen needs this to tell "there is nothing here" apart from "Paging has not caught up
     * with the rows that were just written", which look identical from inside Paging and are
     * opposite answers to the person reading. Null rather than zero as the starting value, because
     * zero is a claim and "not yet asked" is not — starting at zero would flash the empty state on
     * every cold launch, before the first query has run.
     *
     * Derived from [shownFeed] so it switches with the pager rather than beside it: a count left
     * over from the previous label is what would make an empty label say "still loading" forever.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val rowsInFeed: StateFlow<Int?> =
        shownFeed
            .flatMapLatest { view -> feed.rowsHeld(view.feedId) }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = null,
            )

    /**
     * The lists one tap from this one, paged behind it: the inbox's tabs and every label.
     *
     * A list nobody had opened had no rows, and its first visit waited on the server — the few
     * seconds that remained of switching lists once the ones already paged drew from disk. So once
     * the list on screen has had its turn, the others get their first page; see
     * [FeedRepository.prefetch] for which and how often. Started again on each switch, because the
     * tabs belong to the unified inbox on screen, and dropped when the user switches before it
     * ends.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val prefetch = viewModelScope.launch {
        shownFeed.collectLatest { view ->
            delay(PREFETCH_DELAY_MILLIS)
            connectivity.isOnline.first { it }

            val tabs =
                if (inboxTabs.wantsTabs.first() && labelRepository.observeHasCategories().first()) {
                    inboxTabs.strip.first().map { it.view.within(view.inbox) }
                } else {
                    emptyList()
                }
            val labels =
                labelRepository.observeOwnLabels().first().withStarred().map(MailView::Labelled)

            runCatching { feed.prefetch((tabs + labels).filter { it.feedId != view.feedId }) }
        }
    }

    /**
     * Failures resolved to names the user recognises.
     *
     * The account row carries the address; the failure only carries a key. Joining them here keeps
     * the banner from saying `https://nas.local/13`.
     */
    val unreachable: StateFlow<List<UnreachableAccount>> =
        combine(feed.failures, mail.observeAccounts()) { failures, accounts ->
                val names = accounts.associate { it.uid to it.name }

                failures.map {
                    UnreachableAccount(
                        accountKey = it.accountKey,
                        displayName = names[it.accountKey] ?: it.accountKey,
                        isWholeServer = it.isWholeServer,
                    )
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyList(),
            )

    /**
     * Whether the app can reach anything, and what is waiting if it cannot.
     *
     * The host comes from the stored connection rather than from a failure, deliberately: a phone
     * with no network never *makes* a failed request, so there is nothing to read a hostname out of
     * — and "we can't reach your server" without the name of it is the kind of message this
     * product's users have been complaining about for years.
     */
    val offline: StateFlow<OfflineState> =
        combine(
                connectivity.isOnline,
                outbox.state,
                accounts.serverHost,
            ) { online, queue, host ->
                OfflineState(isOffline = !online, host = host, pendingChanges = queue.pending)
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                // Online until told otherwise. A banner that flashes on for one
                // frame at every launch, before the first callback arrives, is a
                // banner people learn to ignore.
                initialValue = OfflineState(isOffline = false, host = null, pendingChanges = 0),
            )

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L

        /** Long enough for the list on screen to have drawn and paged before this asks for more. */
        const val PREFETCH_DELAY_MILLIS = 2_000L
    }
}

/** What the list on screen was built from; a change to any of it builds the list again. */
private data class PagerKey(
    val view: MailView,
    val wantsTabs: Boolean,
    val members: Set<String>?,
    val inboxBound: Set<String>?,
)

/** "Pin anyway?" (#105): what would be pinned, and how many pins there already are. */
data class PinQuestion(val targets: List<ActionTarget>, val pinned: Int)

/**
 * A move to a row that needs a new folder on the mail server of [accounts] (#293): mail apps other
 * than plMail see it too, so it is asked, as on the web.
 */
data class FolderQuestion(
    val label: Label,
    val from: Label?,
    val targets: List<ActionTarget>,
    val accounts: List<String>,
)

/** One Delete forever's outcome, keyed so two alike are two snackbars. */
data class PurgeNotice(val id: Long, val outcome: PurgeOutcome)
