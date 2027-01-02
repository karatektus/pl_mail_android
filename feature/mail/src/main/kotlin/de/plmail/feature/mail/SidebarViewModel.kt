package de.plmail.feature.mail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import de.plmail.core.data.AccountLabels
import de.plmail.core.data.ActionOutcome
import de.plmail.core.data.ActionTarget
import de.plmail.core.data.CategoryDigest
import de.plmail.core.data.InboxTabRepository
import de.plmail.core.data.Label
import de.plmail.core.data.LabelRepository
import de.plmail.core.data.MailAction
import de.plmail.core.data.MailActions
import de.plmail.core.data.MailCategory
import de.plmail.core.data.MailInbox
import de.plmail.core.data.MailRepository
import de.plmail.core.data.MailTab
import de.plmail.core.data.ServerPreferencesRepository
import de.plmail.core.data.SidebarSections
import de.plmail.core.data.SidebarSettings
import de.plmail.core.data.UnifiedInboxRepository
import de.plmail.core.data.withStarred
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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
import kotlinx.coroutines.launch

/** The label list the navigation draws, straight from the cache. */
@HiltViewModel
class SidebarViewModel
@Inject
constructor(
    labels: LabelRepository,
    accounts: MailRepository,
    digest: CategoryDigest,
    tabs: InboxTabRepository,
    private val sidebar: SidebarSettings,
    unifiedInboxes: UnifiedInboxRepository,
    preferences: ServerPreferencesRepository,
) : ViewModel() {

    /**
     * Where the app opens (#282, pl_mail#1403), as the server words it; null is the Inbox. See
     * [StartPlace].
     */
    val startMailbox: StateFlow<String?> =
        preferences.prefs
            .map { it.startMailbox }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = null,
            )

    /** Whether the drawer offers "New label": a policy may say no (#193). */
    val mayCreateLabels: StateFlow<Boolean> =
        labels
            .observeMayCreate()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = true,
            )

    /**
     * The unified inboxes the drawer draws, one row each (pl_mail#265), or empty where it draws one
     * inbox over every account. Null until read, so the shell does not open on every account's
     * Primary for the frame before it knows it should open on the first inbox's.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val inboxes: StateFlow<List<SidebarInbox>?> =
        unifiedInboxes.navigable
            .flatMapLatest { list ->
                if (list.isEmpty()) return@flatMapLatest flowOf(emptyList())

                val perInbox = list.map { inbox ->
                    combine(
                        digest.populatedIn(inbox.accountKeys),
                        digest.hasNewIn(inbox.accountKeys),
                    ) { populated, new ->
                        populated to new
                    }
                }

                combine(
                    combine(perInbox) { it.toList() },
                    unifiedInboxes.unread,
                    tabs.unread,
                ) { tabs, unread, counts ->
                    list.mapIndexed { index, inbox ->
                        SidebarInbox(
                            inbox = inbox,
                            unread = unread[inbox.id] ?: 0,
                            populatedTabs = tabs[index].first,
                            newTabs = tabs[index].second,
                            tabUnread = counts.filterKeys { it in inbox.accountKeys }.summed(),
                        )
                    }
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = null,
            )

    /**
     * Recomputed when either the mailboxes or the accounts change.
     *
     * The account list is in here because a label row is a sum across accounts: an account
     * disappearing has to take its share of the unread count with it, and a list keyed only on
     * mailboxes would keep showing the total until something else happened to touch a mailbox row.
     */
    val labels: StateFlow<List<Label>> =
        combine(labels.observeOwnLabels(), accounts.observeAccounts()) { all, _ ->
                all.withStarred()
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyList(),
            )

    /**
     * The same labels, split into the groups the drawer draws.
     *
     * Derived here rather than in the composable because the split depends on a preference, and a
     * `LazyColumn` that partitioned its own items would re-partition on every recomposition of a
     * list whose whole job is to be cheap to scroll.
     */
    val accountLabels: StateFlow<List<AccountLabels>?> =
        labels
            .observeLabelsByAccount()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = null,
            )

    /** Each account's own inbox: no row in the drawer, but a list the widget can open. */
    val accountInboxes: StateFlow<List<Label>> =
        labels
            .observeAccountInboxes()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyList(),
            )

    val sections: StateFlow<SidebarSections> =
        combine(sidebar.sections(this.labels), labels.observeAccountsListingLabels()) {
                sections,
                accounts ->
                sections.withoutLabelsListedUnder(accounts)
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue =
                    SidebarSections(inbox = null, important = emptyList(), other = emptyList()),
            )

    /** Moves a label between the two groups. */
    fun setImportant(label: Label, important: Boolean) {
        viewModelScope.launch { sidebar.setImportant(label, important) }
    }

    /**
     * Whether this server classifies mail, so the drawer knows whether to offer the category rows.
     *
     * False to start with rather than true: the rows appear once there is evidence for them, and a
     * group that flashes in and out at every launch — before the first conversation has been read
     * back off disk — is worse than one that arrives a frame late.
     */
    val hasCategories: StateFlow<Boolean> =
        labels
            .observeHasCategories()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = false,
            )

    /**
     * The inbox tabs in the order the strip draws them — see [InboxTabRepository.strip].
     *
     * The five built-ins to begin with, which is what every server has: on one that serves the
     * reader's arrangement the strip then settles into it a frame later, rather than the drawer
     * opening on no tabs at all.
     */
    val tabs: StateFlow<List<MailTab>> =
        tabs.strip.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = MailTab.BUILT_IN,
        )

    /**
     * Whether the user wants the inbox in tabs at all. True until told otherwise, so a saved tab is
     * not thrown away on the frame before the accounts have been read.
     */
    val wantsTabs: StateFlow<Boolean> =
        tabs.wantsTabs.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = true,
        )

    /**
     * Which tabs are worth a row, by key, as [CategoryDigest.populated] decides.
     *
     * Primary alone to begin with, which is the set that is always true: it is drawn whatever the
     * cache holds, so the drawer never opens on a gap where the inbox should be and then fills it
     * in.
     */
    val populatedTabs: StateFlow<Set<String>> =
        digest.populated.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = setOf(MailCategory.PRIMARY.wire),
        )

    /** The unread count of each tab over every account, or empty where it is not wanted (#257). */
    val tabUnread: StateFlow<Map<String, Int>> =
        tabs.unread
            .map { it.summed() }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyMap(),
            )

    /** Which tabs carry a new-mail dot, by key. */
    val newTabs: StateFlow<Set<String>> =
        digest.hasNew.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            // Empty rather than unknown: a dot that appears a frame late is a
            // dot arriving with its evidence, and one that appears and vanishes
            // teaches people not to trust it.
            initialValue = emptySet(),
        )

    init {
        // Asked again whenever an inbox's own unread count moves, which is what
        // reading and arriving mail both do to it. A moment later rather than at
        // once, so a run of rows read in a row is one question, and it is asked
        // after the server was told.
        viewModelScope.launch {
            combine(
                    tabs.wantsCounts(),
                    labels.observeAccountInboxes().map { all -> all.map { it.unreadThreads } },
                ) { wanted, unread ->
                    unread.takeIf { wanted }
                }
                .distinctUntilChanged()
                .collectLatest { unread ->
                    if (unread != null) {
                        delay(COUNT_AFTER_MILLIS)
                        tabs.countUnread()
                    }
                }
        }
    }

    private companion object {
        const val COUNT_AFTER_MILLIS = 1_500L
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

/** What the label dialog is doing, and what the server said about it. */
/**
 * One unified inbox's row in the drawer: its unread count, and the tabs worth a row under it while
 * it is the one open — counted over its own accounts only.
 */
data class SidebarInbox(
    val inbox: MailInbox,
    val unread: Int,
    val populatedTabs: Set<String>,
    val newTabs: Set<String>,
    /** The unread count of each tab, where the person wants the numbers (#257). */
    val tabUnread: Map<String, Int> = emptyMap(),
)

private fun Map<String, Map<String, Int>>.summed(): Map<String, Int> =
    values
        .flatMap { it.entries }
        .groupBy({ it.key }, { it.value })
        .mapValues { (_, counts) -> counts.sum() }

data class LabelEditorState(
    val isWorking: Boolean = false,
    val isDone: Boolean = false,
    val deleted: Label? = null,
    val error: String? = null,
)

/**
 * Create, rename and delete, against the server rather than against the cache.
 *
 * Not local-first, unlike every mail action. A created label has no id until the server assigns
 * one, and the id is what every subsequent apply is addressed to — a locally invented label could
 * be ticked onto a conversation before it existed, and there would be nothing to send.
 */
@HiltViewModel
class LabelEditorViewModel
@Inject
constructor(private val labels: LabelRepository, private val actions: MailActions) : ViewModel() {

    private val _state = MutableStateFlow(LabelEditorState())
    val state: StateFlow<LabelEditorState> = _state.asStateFlow()

    /** Each row's labels one by one, by row id, for the row dialog (#293). */
    val members: StateFlow<Map<String, List<Label>>> =
        labels
            .observeRowMembers()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** A row's own colour and whether it is hidden (#293). */
    fun saveRow(row: Label, color: String?, hidden: Boolean) = work {
        labels.setRowLook(row, color, hidden)
    }

    /**
     * Creates a label — and, when the dialog was opened from "Label as", puts it on the mail that
     * was being labelled.
     *
     * Somebody who taps "New label" under a list of labels they were choosing from is still
     * labelling that mail; a dialog that made the label and went back to the list having applied
     * nothing left them to open the sheet again and find the thing they had just made.
     *
     * Created in the account the mail is in rather than in the primary one, because a label is
     * applied through its binding and a label made somewhere else has none there. A selection
     * across two accounts gets it in both, one account at a time, and each account's mail gets the
     * label that account made — which is one label wherever the server collapses them, and two
     * correctly-applied ones where it does not.
     *
     * A refusal to apply is reported in the dialog like any other failure, though the label then
     * exists: the user asked for two things and should hear that one of them did not happen.
     */
    fun create(name: String, color: String?, applyTo: List<ActionTarget> = emptyList()) = work {
        if (applyTo.isEmpty()) {
            labels.create(name.trim(), color)

            return@work
        }

        applyTo
            .groupBy { it.accountKey }
            .forEach { (accountKey, targets) ->
                val created = labels.createIn(accountKey, name.trim(), color)
                val label =
                    labels.observeLabels().first().firstOrNull { label ->
                        label.bindings.any {
                            it.accountKey == accountKey && it.mailboxId == created.value
                        }
                    } ?: error("The label was created but has not reached this device yet.")

                val outcome = actions.apply(MailAction.SetLabel(label, applied = true), targets)

                if (outcome is ActionOutcome.Rejected) error(outcome.reason)
            }
    }

    /**
     * Rename and recolour in one patch.
     *
     * The name is withheld for a label the server will not rename. Colour is the *one* property
     * `Mailbox/set` accepts on a system label — Inbox may be recoloured, never renamed — and
     * sending an unchanged `name` alongside it would be refused with `forbidden` for the whole
     * patch, silently taking the colour with it.
     */
    fun save(label: Label, name: String, color: String?) = work {
        labels.update(label, name.trim().takeIf { label.mayRename }, color)
    }

    fun delete(label: Label, all: List<Label>) = work(deleted = label) { labels.delete(label, all) }

    fun acknowledge() {
        _state.value = LabelEditorState()
    }

    private fun work(deleted: Label? = null, block: suspend () -> Unit) {
        _state.value = LabelEditorState(isWorking = true)

        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { _state.value = LabelEditorState(isDone = true, deleted = deleted) }
                .onFailure {
                    _state.value = LabelEditorState(error = it.message ?: "That did not work.")
                }
        }
    }
}
