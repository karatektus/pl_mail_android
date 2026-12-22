package de.plmail.core.data

import androidx.paging.PagingSource
import de.plmail.core.database.MailboxEntity
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.ThreadEntity
import de.plmail.core.datastore.CredentialStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** One list a home-screen widget can show (#244), under the words the drawer has for it. */
data class WidgetPlace(
    val view: MailView,
    /** What the person or the server called it, or null for an inbox nobody named. */
    val name: String?,
    val role: String?,
    /** The inbox of the accounts that are in no other one. */
    val isOther: Boolean = false,
    /** Whose inbox this is, where it is one account's. */
    val account: String? = null,
    /** The tab of the inbox [name] names, or null for all of its mail. */
    val tab: MailTab? = null,
    val unread: Int = 0,
) {
    /** What a widget remembers its list by. It outlives the label's name and its counts. */
    val key: String
        get() = view.toKey()
}

data class WidgetMail(val place: WidgetPlace, val rows: List<ThreadEntity>)

/**
 * What the mail widget draws (#244): the first rows of a list, out of the tables the app's own
 * lists are drawn from, so the two cannot disagree.
 */
@Singleton
class WidgetMailRepository
@Inject
constructor(
    private val database: PlMailDatabase,
    private val credentials: CredentialStore,
    private val inboxes: UnifiedInboxRepository,
) {
    /**
     * The inbox's tabs, or none where the person reads it as one list or the server sorts nothing.
     */
    private val tabs: Flow<List<MailTab>> =
        combine(
            database.inboxTabs().observeAll(),
            database.threads().observeHasCategories(),
            database.accounts().observeAll(),
        ) { rows, classifies, accounts ->
            when {
                !accounts.wantInboxTabs() || (rows.isEmpty() && !classifies) -> emptyList()
                rows.isEmpty() -> MailTab.BUILT_IN
                else -> rows.distinctBy { it.tabId }.toStrip()
            }
        }

    /**
     * Every list on offer: the inboxes, tab by tab where they have tabs, then the whole inbox and
     * each account's own where there are several, then the folders and labels.
     */
    val places: Flow<List<WidgetPlace>> =
        combine(
                inboxes.navigable,
                database.mailboxes().observeAll(),
                database.accounts().observeAll(),
                tabs,
            ) { navigable, mailboxes, accounts, strip ->
                val inEmails = accounts.inEmails()
                val unread =
                    mailboxes
                        .filter { it.role == INBOX_ROLE }
                        .groupBy { it.accountKey }
                        .mapValues { (_, boxes) -> boxes.sumOf { it.unreadShown(inEmails) } }
                val (shared, own) = accounts.sortedBy { it.sortIndex }.partition { it.isShared }
                // A shared mailbox's folders are listed under it in the drawer, not among these.
                val sharedKeys = shared.map { it.uid }.toSet()
                val ownLabels =
                    mailboxes.filterNot { it.accountKey in sharedKeys }.asLabels(inEmails)

                val together =
                    navigable
                        .map { inbox ->
                            WidgetPlace(
                                view = MailView.Category(MailCategory.PRIMARY, inbox.id),
                                name = inbox.name,
                                role = INBOX_ROLE,
                                isOther = inbox.isOther,
                                unread = inbox.accountKeys.sumOf { unread[it] ?: 0 },
                            )
                        }
                        .ifEmpty {
                            listOf(
                                WidgetPlace(
                                    view = MailView.START,
                                    name = null,
                                    role = INBOX_ROLE,
                                    unread = unread.values.sum(),
                                )
                            )
                        }

                val lists =
                    if (strip.isEmpty()) together
                    else together.flatMap { inbox -> strip.map { inbox.on(it) } }

                // With tabs, a list of its own: Primary is only a part of the inbox.
                val whole =
                    if (strip.isEmpty()) emptyList()
                    else ownLabels.filter { it.isInbox }.map { it.asPlace() }

                val single =
                    if (own.size < 2) emptyList()
                    else {
                        own.mapNotNull { account ->
                            mailboxes.inboxOf(account.uid, inEmails)?.asPlace(account.name)
                        }
                    }

                lists +
                    whole +
                    single +
                    ownLabels.withStarred().filterNot { it.isInbox }.map { it.asPlace() }
            }
            .distinctUntilChanged()

    /**
     * Something the widget draws may have changed. The tables rather than a query, because it is
     * asked for by a list per widget, and only to know that it is worth asking again.
     */
    val changes: Flow<Unit> =
        database.invalidationTracker
            .createFlow(
                "feed_entries",
                "threads",
                "emails",
                "mailboxes",
                "accounts",
                "unified_inboxes",
                "inbox_tabs",
            )
            .map {}

    /**
     * The first [count] rows of the list [key] names, or of where the app opens for a key that is
     * none or no longer names one. Null before a server is connected.
     */
    suspend fun read(key: String?, count: Int = ROWS): WidgetMail? {
        if (credentials.connection.first() == null) return null

        val offered = places.first()
        val place = offered.firstOrNull { it.key == key } ?: offered.first()
        val page =
            database
                .feed()
                .pagingSource(place.view.feedId)
                .load(PagingSource.LoadParams.Refresh(null, count, placeholdersEnabled = false))

        val counted =
            if (place.tab == null) place
            else place.copy(unread = database.feed().unreadIn(place.view.feedId))

        return WidgetMail(counted, (page as? PagingSource.LoadResult.Page)?.data.orEmpty())
    }

    /** One tab of an inbox's list, whose own count is of the rows here: see [read]. */
    private fun WidgetPlace.on(tab: MailTab): WidgetPlace {
        val inbox = view.inbox
        val list = tab.builtIn?.let { MailView.Category(it, inbox) }

        return copy(
            view = list ?: MailView.Tab(tab.key, tab.name.orEmpty(), inbox),
            tab = tab,
            unread = 0,
        )
    }

    private fun Label.asPlace(account: String? = null) =
        WidgetPlace(
            view = MailView.Labelled(this),
            name = path.takeUnless { isInbox },
            role = role,
            account = account,
            unread = unreadThreads,
        )

    private companion object {
        /** More than a tall widget shows, and small enough to cross to the launcher. */
        const val ROWS = 25
    }
}

private const val INBOX_ROLE = "inbox"

/** One account's inbox as a list of its own, null where it lists none. */
internal fun List<MailboxEntity>.inboxOf(account: String, inEmails: Boolean): Label? = filter {
    it.accountKey == account
}
    .asLabels(inEmails)
    .firstOrNull { it.isInbox }
    ?.copy(account = account)
