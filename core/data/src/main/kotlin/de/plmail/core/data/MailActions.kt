package de.plmail.core.data

import android.content.Context
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import de.plmail.core.database.EmailEntity
import de.plmail.core.database.FeedEntryEntity
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import de.plmail.core.database.ThreadEntity
import de.plmail.jmap.methods.EmailPatch
import de.plmail.jmap.methods.EmailSet
import de.plmail.jmap.methods.ThreadGet
import de.plmail.jmap.methods.ThreadPatch
import de.plmail.jmap.methods.ThreadSet
import de.plmail.jmap.methods.isUnsupportedMove
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.EmailId
import de.plmail.jmap.protocol.JmapError
import de.plmail.jmap.protocol.MailboxId
import de.plmail.jmap.protocol.RequestBuilder
import de.plmail.jmap.protocol.ThreadId
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Applies an action locally, then tells the server.
 *
 * **Local first, always.** The list has to move under the user's thumb at the moment they swipe;
 * waiting for a NAS on the end of a domestic uplink turns every archive into a visible pause. The
 * consequence is that a rejection arrives after the row has already gone, which is why
 * [ActionOutcome.Rejected] exists and why the UI must show it rather than log it.
 *
 * Nothing here is a hard delete. Trash goes through `Email/set` `destroy`, which in plMail moves
 * the message to Trash; its undo restores the Inbox label like any other move.
 */
@Singleton
class MailActions
@Inject
constructor(
    private val database: PlMailDatabase,
    private val clients: AccountClients,
    private val mail: MailRepository,
    private val outbox: Outbox,
    @param:ApplicationContext private val context: Context,
) {

    /**
     * Applies [action] to [targets] and reports what the server made of it.
     *
     * The local write happens first and is never rolled back automatically. Silently reverting on
     * failure would make rows move on their own some seconds after the user acted, which is more
     * confusing than the failure — the undo the caller was given is the honest way back.
     */
    suspend fun apply(action: MailAction, targets: List<ActionTarget>): ActionOutcome {
        // Asked before anything moves on screen: a shared mailbox may be one this person only
        // reads (#193). In a mixed selection, the mail they may touch is still acted on.
        val accounts = database.accounts().all().associateBy { it.uid }
        val refused = targets.filter { accounts[it.accountKey]?.allows(action) == false }

        if (refused.isNotEmpty()) {
            val rest = targets - refused.toSet()

            return if (rest.isNotEmpty()) apply(action, rest)
            else
                ActionOutcome.NotAllowed(
                    UndoableAction(action, targets, emptyList()),
                    accounts.getValue(refused.first().accountKey).name,
                )
        }

        // Before the local write, not after. The way back from a snooze is the
        // time the conversation was sleeping until beforehand, and the next line
        // overwrites it -- so reading it when undo is tapped finds the value the
        // snooze just set and "undo" restores the change it was asked to revert.
        val undoable = UndoableAction(action, targets, wayBack(action, targets))

        if (targets.isEmpty()) return ActionOutcome.Applied(undoable)

        applyLocally(action, targets)

        return try {
            send(action, targets)
            ActionOutcome.Applied(undoable)
        } catch (offline: IOException) {
            queued(action, targets, undoable, offline)
        } catch (unreachable: JmapError.Unreachable) {
            queued(action, targets, undoable, unreachable)
        } catch (rejected: Exception) {
            ActionOutcome.Rejected(undoable, rejected.message ?: "The server rejected the change.")
        }
    }

    /**
     * The change did not reach the server, so it is kept until it can.
     *
     * Split from the rejection arm above rather than folded into it, because the two are opposite
     * facts wearing the same clothes. A rejection is an *answer* — the server considered the change
     * and refused — and replaying it produces a loop that terminates never and explains nothing.
     * Nothing answering is not an answer, and the change is still true on the user's phone: they
     * archived a conversation and it left the list, so a client that forgot about it the moment the
     * request failed would be showing them a state that will never become real.
     *
     * Reported as [ActionOutcome.Queued] rather than as success, because the two are different
     * promises. "Archived" and "archived here, and on your server when it answers" are not the same
     * sentence, and the second is the honest one for a product whose server is somebody's NAS.
     */
    private suspend fun queued(
        action: MailAction,
        targets: List<ActionTarget>,
        undoable: UndoableAction,
        cause: Throwable,
    ): ActionOutcome =
        if (outbox.enqueue(action, targets, at = System.currentTimeMillis())) {
            // Asked for the moment something is queued rather than left to the
            // fifteen-minute sync. WorkManager holds the request against a
            // network constraint, so it costs nothing while the phone is in a
            // lift and runs the instant it is not — and it survives the app
            // being swiped away, which an in-process connectivity listener does
            // not.
            SyncWorker.requestFlush(context)

            ActionOutcome.Queued(undoable, host = (cause as? JmapError.Unreachable)?.host)
        } else {
            // Nothing today produces this, and it is here rather than as an
            // `error()` because the alternative is a crash on the offline path,
            // which is the path least likely to have been exercised.
            ActionOutcome.Rejected(undoable, cause.message ?: "The change could not be saved.")
        }

    /**
     * Sends everything the outbox is holding.
     *
     * Here rather than on [Outbox] because the outbox must not hold this class — it is what calls
     * `enqueue`, and the cycle would surface as a wall of generated Hilt type names naming neither.
     * Deliberately *not* re-applying anything locally: the cache already carries every one of these
     * changes, which is why they are in the queue at all.
     */
    suspend fun flush(): Outbox.DrainResult = outbox.drain { action, targets ->
        send(action, targets)
    }

    /**
     * Undo is the same path as [apply], so it can fail and be reported identically.
     *
     * Usually one step. Where the way back needs several — conversations restored to different
     * snooze times — they are applied in turn and announced as the single change the user made,
     * because they made one gesture and three snackbars for one tap is worse than none.
     */
    suspend fun undo(undoable: UndoableAction): ActionOutcome {
        val outcomes = undoable.steps.map { apply(it.action, it.targets) }

        val undone =
            UndoableAction(
                // Null where the steps disagree: a selection spanning awake and
                // sleeping conversations is genuinely "unsnoozed" for some and
                // "snoozed" for others, and naming one of those is wrong about
                // the rest.
                action = undoable.steps.map { it.action }.distinct().singleOrNull(),
                targets = undoable.targets,
                // The way back from the way back, which is the original change.
                // Taken from what each sub-apply worked out rather than rebuilt,
                // so undoing an undo is exact for the same reason undo is.
                steps = outcomes.flatMap { it.undoable.steps },
            )

        // The first refusal decides. A partial undo has still moved rows, so the
        // way back is offered either way -- the same rule as apply.
        val rejection = outcomes.filterIsInstance<ActionOutcome.Rejected>().firstOrNull()

        return rejection?.let { ActionOutcome.Rejected(undone, it.reason) }
            ?: ActionOutcome.Applied(undone)
    }

    /**
     * [wayBackFrom], with the pre-state read out of the cache.
     *
     * Only snooze and a tab move need the read, and only they pay for it: every other action's
     * inverse is a property of the action itself.
     */
    private suspend fun wayBack(action: MailAction, targets: List<ActionTarget>): List<UndoStep> {
        val before =
            if (action is MailAction.Snooze) {
                targets.associateWith {
                    database
                        .threads()
                        .byUid(StoreKey.objectKey(it.accountKey, it.threadId))
                        ?.snoozedUntil
                }
            } else {
                emptyMap()
            }

        // The same argument for a tab move: the way back is where each
        // conversation was, and the local write is about to overwrite it.
        val tabs =
            if (action is MailAction.MoveToTab) {
                targets.associateWith { target ->
                    database
                        .threads()
                        .byUid(StoreKey.objectKey(target.accountKey, target.threadId))
                        ?.tabKey(database.enabledTabKeys(target.accountKey))
                }
            } else {
                emptyMap()
            }

        // And for a move to the Inbox, whether each conversation came out of
        // Spam (#110): "Not spam" is undone by putting it back there, where an
        // archived conversation coming back is undone by archiving it again.
        val spam =
            if (action is MailAction.MoveToInbox) {
                targets.associateWith { target ->
                    val junk = database.mailboxes().byRole(target.accountKey, JUNK_ROLE)?.labelKey()
                    junk != null &&
                        database
                            .threads()
                            .byUid(StoreKey.objectKey(target.accountKey, target.threadId))
                            ?.labelKeys
                            ?.split(",")
                            ?.contains(junk) == true
                }
            } else {
                emptyMap()
            }

        return wayBackFrom(action, targets, before, tabs, spam)
    }

    /**
     * Writes the change to the cache.
     *
     * Feed rows are removed for the actions that take a conversation out of the list, because the
     * list reads the feed table: leaving the row would show an archived conversation until the next
     * refresh, which is exactly the "did that work?" moment swiping is supposed to avoid.
     */
    private suspend fun applyLocally(action: MailAction, targets: List<ActionTarget>) {
        database.withTransaction {
            targets.forEach { target ->
                val threadUid = StoreKey.objectKey(target.accountKey, target.threadId)

                // A row that is one email (#106): the action is that email's alone, here as
                // on the server. Mark-read from the reader names an email too, and is the one
                // case the conversation's own handling below already does per email.
                val emailId = target.emailId
                if (emailId != null && action !is MailAction.MarkRead) {
                    applyToEmail(action, target, emailId, threadUid)
                    return@forEach
                }

                when (action) {
                    MailAction.Archive ->
                        database.clearFromInboxLists(target.accountKey, target.threadId)

                    // Out of every list, not only the inbox's. Trash and spam
                    // take a conversation out of its labels as well, and a row
                    // swiped away in a label, in Sent or in search results
                    // stayed parked over the trash icon until the next refresh.
                    MailAction.Trash,
                    MailAction.MarkSpam ->
                        database.feed().clearThreads(target.accountKey, listOf(target.threadId))

                    // Undoing a removal has to put the row back, or the list
                    // keeps the conversation hidden until the next refresh and
                    // "undo" appears to have done nothing.
                    MailAction.MoveToInbox -> restoreToInbox(target, threadUid)

                    is MailAction.Star -> {
                        database.threads().setFlagged(threadUid, action.flagged)
                        moveInStarred(target, threadUid, emailId = null, action.flagged)
                    }

                    // The row moves to the top, or back among the dates, at once; the emails
                    // follow so a sync that rebuilds the row from them agrees.
                    is MailAction.Pin -> {
                        database.threads().setPinned(threadUid, action.pinned)

                        val messages =
                            database.emails().inThread(target.accountKey, target.threadId)
                        val changed =
                            if (action.pinned) {
                                listOfNotNull(
                                        pinTarget(messages, ownMail(target.accountKey))?.takeIf {
                                            !it.isPinned
                                        }
                                    )
                                    .map {
                                        it.copy(isPinned = true)
                                    }
                            } else {
                                messages.filter { it.isPinned }.map { it.copy(isPinned = false) }
                            }

                        if (changed.isNotEmpty()) database.emails().upsert(changed)
                    }

                    // Whole conversation, or the one message the reader has
                    // just shown. The thread's own unread flag is *recomputed*
                    // rather than assigned in the second case: a thread with
                    // three unread messages does not stop being unread because
                    // one of them was scrolled past.
                    is MailAction.MarkRead -> {
                        val messages =
                            database.emails().inThread(target.accountKey, target.threadId)

                        val changed =
                            messages
                                .filter { target.emailId == null || it.emailId == target.emailId }
                                .filter { it.isSeen != action.seen }
                                .map { it.copy(isSeen = action.seen) }

                        if (changed.isNotEmpty()) database.emails().upsert(changed)

                        val after = messages.associateBy { it.uid } + changed.associateBy { it.uid }

                        database.threads().setUnread(threadUid, after.values.any { !it.isSeen })
                    }

                    // The bindings on the message rows, so the label sheet
                    // reflects the tick the moment it is tapped rather than
                    // after a round trip -- and the label's own feed, so the
                    // conversation appears in or leaves that list at the same
                    // moment.
                    is MailAction.SetLabel -> {
                        val binding = action.label.bindings.bindingIn(target.accountKey)

                        if (binding != null) {
                            database.emails().inThread(target.accountKey, target.threadId).let {
                                messages ->
                                database
                                    .emails()
                                    .upsert(
                                        messages.map { it.withBinding(binding, action.applied) }
                                    )
                            }

                            if (!action.applied) {
                                labelFeedIds(action.label.key, target.accountKey).forEach {
                                    database.feed().clearThread(it, threadUid)
                                }
                            }

                            // And the row's own copy of which labels it carries,
                            // which is what the list draws chips from. Without
                            // this the sheet ticks the label immediately and the
                            // row behind it keeps its old chips until some later
                            // sync happens to touch the conversation -- so the
                            // two halves of the same gesture disagree, on
                            // screen, for an unpredictable length of time.
                            mail.refreshLabelsOf(target.accountKey, target.threadId)
                        }
                    }

                    // Both halves in one write, for the reason they are one
                    // patch: a conversation that gained the target and is still
                    // in the list it was moved out of has not moved.
                    is MailAction.MoveTo -> {
                        val joining = moveBinding(action.target, target.accountKey)
                        val left =
                            moveBinding(action.leaving, target.accountKey).takeIf { it != joining }

                        database.emails().inThread(target.accountKey, target.threadId).let {
                            messages ->
                            database
                                .emails()
                                .upsert(
                                    messages.map { message ->
                                        val joined =
                                            joining?.let { message.withBinding(it, true) }
                                                ?: message

                                        left?.let { joined.withBinding(it, false) } ?: joined
                                    }
                                )
                        }

                        val leaving = action.leaving

                        if (leaving == null || leaving.isInbox) clearFromInbox(threadUid)
                        else
                            labelFeedIds(leaving.key, target.accountKey).forEach {
                                database.feed().clearThread(it, threadUid)
                            }

                        if (action.target.let { it == null || it.isInbox }) {
                            restoreToInbox(target, threadUid)
                        }

                        mail.refreshLabelsOf(target.accountKey, target.threadId)
                    }

                    // Out of the tab it was in and into the one it was put in,
                    // in the same write as the column both are decided from. The
                    // new tab gets a row only while the conversation is in the
                    // inbox: a tab is an inbox idea, and filing archived mail in
                    // one changes where it would land, not what is listed.
                    is MailAction.MoveToTab -> {
                        val before = database.threads().byUid(threadUid)

                        if (before != null) {
                            val tabs = database.enabledTabKeys(target.accountKey)

                            before.tabKey(tabs)?.let { old ->
                                withInboxCopies(target.accountKey, tabFeedId(old)).forEach {
                                    database.feed().clearThread(it, threadUid)
                                }
                            }

                            database.threads().setInboxTab(threadUid, action.tab)

                            if (before.isInInbox) {
                                database
                                    .feed()
                                    .upsertEntries(
                                        withInboxCopies(target.accountKey, tabFeedId(action.tab))
                                            .map { entryFor(it, target, before) }
                                    )
                            }
                        }
                    }

                    is MailAction.Snooze -> {
                        database.threads().setSnoozedUntil(threadUid, action.until)

                        if (action.until != null) {
                            // Snoozing takes the conversation out of the inbox
                            // on the server, so the local list has to lose it
                            // too -- otherwise the row sits there until the next
                            // refresh and the snooze looks like it did nothing.
                            clearFromInbox(threadUid)
                        } else {
                            // And waking it up is the same rule in reverse, which
                            // is the half that was missing. Undoing a snooze
                            // cleared the timestamp, told the server, and left
                            // the row out of the list -- so the one gesture whose
                            // entire purpose is "no, not that one" changed
                            // nothing anybody could see until the next sync.
                            restoreToInbox(target, threadUid)

                            // And out of the Snoozed list, which is where an
                            // unsnooze is made from. Resolved through the
                            // account's own snoozed binding because the mailbox
                            // is created lazily -- an account that has never
                            // snoozed anything has no such label, and that is an
                            // ordinary state rather than a missing row.
                            snoozedFeedId(target.accountKey)?.let {
                                database.feed().clearThread(it, threadUid)
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Takes a conversation out of every list that is the inbox under another name.
     *
     * The unified inbox *and* whichever category tab it is sitting on. Category membership hangs
     * off the inbox binding — `FeedProjection.targetFeeds` derives it that way, and only that way —
     * so an action that removes the binding removes the conversation from the tab by exactly the
     * same reasoning, and the row has to go with it.
     *
     * Without this a conversation archived on the phone stayed in Promotions until some later sync
     * happened to reconcile it: the swipe worked, the tab it was swiped out of went on showing it,
     * and swiping it again did nothing visible. The unified inbox was cleared because it was the
     * only list that existed when this was written; the tabs arrived afterwards.
     */
    /**
     * The local half of [action] on one email's row (#106), where the user reads mail as single
     * emails: that email's flags and mailboxes, and its rows, leaving the rest of its conversation
     * where it is. Snooze and tabs belong to the conversation on the server too, so those still
     * move all of it.
     */
    private suspend fun applyToEmail(
        action: MailAction,
        target: ActionTarget,
        emailId: String,
        threadUid: String,
    ) {
        val messages = database.emails().inThread(target.accountKey, target.threadId)
        val email = messages.firstOrNull { it.emailId == emailId }

        suspend fun change(transform: (EmailEntity) -> EmailEntity) {
            email?.let { database.emails().upsert(listOf(transform(it))) }
        }

        when (action) {
            MailAction.Archive -> database.clearEmailFromInboxLists(target.accountKey, emailId)

            MailAction.Trash,
            MailAction.MarkSpam -> database.feed().clearEmailEverywhere(target.accountKey, emailId)

            MailAction.MoveToInbox -> restoreEmailToInbox(target, emailId, threadUid)

            is MailAction.Star -> {
                change { it.copy(isFlagged = action.flagged) }
                database
                    .threads()
                    .setFlagged(
                        threadUid,
                        messages.any {
                            if (it.emailId == emailId) action.flagged else it.isFlagged
                        },
                    )
                moveInStarred(target, threadUid, emailId, action.flagged)
            }

            is MailAction.Pin -> {
                change { it.copy(isPinned = action.pinned) }
                database
                    .threads()
                    .setPinned(
                        threadUid,
                        messages.any { if (it.emailId == emailId) action.pinned else it.isPinned },
                    )
            }

            is MailAction.MarkRead -> Unit

            is MailAction.SetLabel -> {
                val binding = action.label.bindings.bindingIn(target.accountKey) ?: return

                change { it.withBinding(binding, action.applied) }

                if (!action.applied) {
                    labelFeedIds(action.label.key, target.accountKey).forEach {
                        database.feed().clearEmail(it, target.accountKey, emailId)
                    }
                }

                mail.refreshLabelsOf(target.accountKey, target.threadId)
            }

            is MailAction.MoveTo -> {
                val joining = moveBinding(action.target, target.accountKey)
                val left = moveBinding(action.leaving, target.accountKey).takeIf { it != joining }

                change { message ->
                    val joined = joining?.let { message.withBinding(it, true) } ?: message
                    left?.let { joined.withBinding(it, false) } ?: joined
                }

                val leaving = action.leaving

                if (leaving == null || leaving.isInbox) {
                    database.clearEmailFromInboxLists(target.accountKey, emailId)
                } else {
                    labelFeedIds(leaving.key, target.accountKey).forEach {
                        database.feed().clearEmail(it, target.accountKey, emailId)
                    }
                }

                if (action.target.let { it == null || it.isInbox }) {
                    restoreEmailToInbox(target, emailId, threadUid)
                }

                mail.refreshLabelsOf(target.accountKey, target.threadId)
            }

            // The conversation's, on the server as here: every email of it leaves the inbox.
            is MailAction.Snooze -> {
                database.threads().setSnoozedUntil(threadUid, action.until)

                if (action.until != null) {
                    database.clearFromInboxLists(target.accountKey, target.threadId)
                } else {
                    restoreEmailToInbox(target, emailId, threadUid)
                    snoozedFeedId(target.accountKey)?.let {
                        database
                            .feed()
                            .clearThreadFrom(
                                accountKey = target.accountKey,
                                threadId = target.threadId,
                                feedIds = listOf(it),
                                prefix = NO_PREFIX,
                            )
                    }
                }
            }

            is MailAction.MoveToTab -> database.threads().setInboxTab(threadUid, action.tab)
        }
    }

    /**
     * Puts a row into Starred or takes it out (#224), at the moment of the tap.
     *
     * Only into a list that has been opened and paged down that far: a row above that would be the
     * whole list, and the first page still has to come from the server.
     */
    private suspend fun moveInStarred(
        target: ActionTarget,
        threadUid: String,
        emailId: String?,
        isStarred: Boolean,
    ) {
        val feedId = STARRED.feedId

        if (!isStarred) {
            if (emailId == null) database.feed().clearThread(feedId, threadUid)
            else database.feed().clearEmail(feedId, target.accountKey, emailId)

            return
        }

        val cursor = database.feed().cursor(feedId, target.accountKey) ?: return
        val thread = database.threads().byUid(threadUid) ?: return
        val email = emailId?.let { id ->
            database.emails().inThread(target.accountKey, target.threadId).firstOrNull {
                it.emailId == id
            }
        }
        val sortDate = email?.receivedAt ?: thread.latestReceivedAt
        val bin = database.mailboxes().byRole(target.accountKey, TRASH_ROLE)?.labelKey()

        if (!cursor.reaches(sortDate) || !thread.copy(isFlagged = true).isListedAsStarred(bin))
            return

        val row =
            if (emailId == null) entryFor(feedId, target, thread)
            else emailEntry(feedId, thread, emailId, sortDate)

        database.feed().upsertEntries(listOf(row))
    }

    /** [restoreToInbox] for one email's row (#106). */
    private suspend fun restoreEmailToInbox(
        target: ActionTarget,
        emailId: String,
        threadUid: String,
    ) {
        val thread = database.threads().byUid(threadUid) ?: return
        val sortDate =
            database
                .emails()
                .inThread(target.accountKey, target.threadId)
                .firstOrNull { it.emailId == emailId }
                ?.receivedAt ?: thread.latestReceivedAt

        val feeds =
            listOf(Feed.UNIFIED_INBOX.id) +
                tabFeedOf(thread)?.let { withInboxCopies(thread.accountKey, it) }.orEmpty()

        database.feed().upsertEntries(feeds.map { emailEntry(it, thread, emailId, sortDate) })
    }

    private suspend fun clearFromInbox(threadUid: String) {
        database.feed().clearThread(Feed.UNIFIED_INBOX.id, threadUid)

        // From the row's own stored placement, decided by the same rule the
        // projection places it by. A second source for "which tab is this in"
        // would eventually put a row in one list and take it out of another.
        val thread = database.threads().byUid(threadUid) ?: return

        tabFeedOf(thread)?.let { database.feed().clearThread(it, threadUid) }

        // And the unified inboxes' own lists, every one of which is an inbox list.
        database
            .feed()
            .clearThreadFrom(
                accountKey = thread.accountKey,
                threadId = thread.threadId,
                feedIds = emptyList(),
                prefix = INBOX_SCOPE_PREFIX,
            )
    }

    /**
     * [base] and each unified inbox's own copy of it that this account has been paged into
     * (pl_mail#265): where a row put into or taken out of one inbox tab goes.
     */
    private suspend fun withInboxCopies(accountKey: String, base: String): List<String> =
        listOf(base) +
            database.feed().feedsPagedBy(accountKey).filter {
                inboxOfFeed(it) != null && baseFeedId(it) == base
            }

    /** The tab list an inbox conversation sits in, by [inboxFeedId] — the projection's rule. */
    private suspend fun tabFeedOf(thread: ThreadEntity): String? =
        thread.inboxFeedId(
            enabled = database.enabledTabKeys(thread.accountKey),
            classifies = database.classifies(thread.accountKey),
            wantsTabs = database.wantsInboxTabs(thread.accountKey),
        )

    /**
     * Puts a conversation back into the unified inbox's list.
     *
     * Shared by the two ways mail returns to the inbox — undoing an archive or a trash, and waking
     * something snoozed — because the failure they share is the same one: the row left the list the
     * moment the action landed, so a way back that does not re-insert it reads as a control that
     * did nothing.
     *
     * The category tab goes back with it, mirroring [clearFromInbox]. An undo that restored only
     * the unified inbox would be a way back that puts the conversation somewhere other than where
     * it was taken from, which is the same complaint one step further along.
     */
    private suspend fun restoreToInbox(target: ActionTarget, threadUid: String) {
        val thread = database.threads().byUid(threadUid) ?: return

        val feeds =
            listOf(Feed.UNIFIED_INBOX.id) +
                tabFeedOf(thread)?.let { withInboxCopies(thread.accountKey, it) }.orEmpty()

        database.feed().upsertEntries(feeds.map { feedId -> entryFor(feedId, target, thread) })
    }

    /**
     * A feed row for one conversation, keyed exactly as [FeedMediator] writes it and `clearThread`
     * deletes it.
     */
    private fun entryFor(
        feedId: String,
        target: ActionTarget,
        thread: ThreadEntity,
    ): FeedEntryEntity =
        FeedEntryEntity(
            // Exactly the key FeedMediator writes and clearThread deletes, and it
            // has to be: a row keyed any other way is a second copy of the same
            // conversation the next time the list pages, and one nothing can ever
            // remove. This was a literal `${Feed…}#$threadUid` for a while -- the
            // same constant string for every conversation, so restoring two of
            // them left one row that matched neither.
            uid = "$feedId#${thread.uid}",
            feedId = feedId,
            sortDate = thread.latestReceivedAt,
            accountKey = target.accountKey,
            threadId = target.threadId,
            emailId = target.threadId,
        )

    /** The account's Sent and Drafts mailboxes, which a conversation's pin never goes on (#105). */
    private suspend fun ownMail(accountKey: String): Set<String> =
        listOf(SENT_ROLE, DRAFTS_ROLE)
            .mapNotNull { database.mailboxes().byRole(accountKey, it)?.mailboxId }
            .toSet()

    /** Where this account's snoozed mail is listed, or null if it has never snoozed anything. */
    private suspend fun snoozedFeedId(accountKey: String): String? =
        database.mailboxes().byRole(accountKey, SNOOZED_ROLE)?.let { labelFeedId(it.labelKey()) }

    /**
     * One `Email/set` per account.
     *
     * Grouped rather than one call per message: a bulk archive of forty conversations is one round
     * trip per account, and the server's `maxObjectsInSet` is 500.
     */
    private suspend fun send(action: MailAction, targets: List<ActionTarget>) {
        when (action) {
            is MailAction.Snooze -> sendSnooze(action, targets)
            is MailAction.MoveTo -> sendMove(action, targets)
            is MailAction.MoveToTab -> sendTab(action, targets)
            else -> sendEmailSet(action, targets)
        }
    }

    /**
     * A move, as the instruction the server carries out — or, for a server too old to know it, as
     * the patch this app used to compose.
     *
     * `Thread/set` `moveTo` hands the whole decision to `MoveToService`, which is what the web's
     * button calls: leaving the Inbox for a tag is an archive, leaving the bin is a restore, and
     * only the messages that carried the view's label lose it. The patch in [patchFor] is a plain
     * attach and detach — right for a tag on Gmail, wrong for a folder on plain IMAP and for
     * anything leaving the bin — and is kept only for a server that refuses the property by name.
     *
     * Which servers those are is remembered for the life of the process and no longer. It costs one
     * refused call per account per launch, and forgets the answer exactly when it may have changed:
     * an upgraded server is a restarted one, and the app notices on its next start.
     */
    private suspend fun sendMove(action: MailAction.MoveTo, targets: List<ActionTarget>) {
        targets
            .groupBy { it.accountKey }
            .forEach { (accountKey, forAccount) ->
                if (accountKey in withoutServerMove) {
                    return@forEach sendEmailSet(action.patchable(), forAccount)
                }

                val account = database.accounts().byUid(accountKey) ?: return@forEach
                val client = clients.forAccount(accountKey) ?: return@forEach

                val to =
                    moveBinding(action.target, accountKey)
                        ?: error(
                            "This account has nowhere called " +
                                "\"${action.target?.name ?: "Inbox"}\" to move mail to."
                        )
                // Null where the label being left is not bound here, which the
                // server reads as a list with no mailbox of its own.
                val from = moveBinding(action.leaving, accountKey)

                val request = RequestBuilder()
                val handle =
                    request.add(
                        ThreadSet(
                            accountId = AccountId(account.accountId),
                            update =
                                forAccount.associate {
                                    ThreadId(it.threadId) to ThreadPatch.moveTo(to, from)
                                },
                        )
                    )

                val result = client.send(request).result(handle)
                val failure = result.notUpdated.values.firstOrNull() ?: return@forEach

                if (!failure.isUnsupportedMove) error(failure.description ?: failure.type)

                // Refused by name, so nothing was moved for any of them: the
                // property is checked before anything is applied.
                withoutServerMove += accountKey
                sendEmailSet(action.patchable(), forAccount)
            }
    }

    /**
     * This move, if a `mailboxIds` patch can say it; an error naming why not otherwise.
     *
     * The bin is the line. Taking mail out of Trash or Spam, or putting it there, is a provider
     * operation — detaching Trash as though it were a tag tells Gmail to remove a label by a local
     * id and tells a plain IMAP server nothing useful — so against a server without `moveTo` the
     * app refuses out loud rather than doing the wrong thing quietly.
     */
    private fun MailAction.MoveTo.patchable(): MailAction.MoveTo =
        if (listOf(target, leaving).any { it?.role in BIN_ROLES }) {
            error("This server is too old to move mail in or out of the bin from the app.")
        } else {
            this
        }

    /** Accounts whose server refused `moveTo` by name. See [sendMove]. */
    private val withoutServerMove: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private suspend fun sendEmailSet(action: MailAction, targets: List<ActionTarget>) {

        targets
            .groupBy { it.accountKey }
            .forEach { (accountKey, forAccount) ->
                val account = database.accounts().byUid(accountKey) ?: return@forEach
                val client = clients.forAccount(accountKey) ?: return@forEach
                val accountId = AccountId(account.accountId)

                // Thread ids and message ids are different id spaces, and a
                // list row only knows the former. A message-scoped target names
                // its own id; a conversation's messages are asked of the server.
                //
                // Not read from the cache, which is what this did: the list
                // pages one message per conversation, so the cache holds the
                // newest and nothing older until the reader opens it. Trashing
                // a conversation from the list moved its newest message alone,
                // the rest stayed in the inbox, and the next sync put the
                // conversation back -- one message lighter each time round.
                //
                // Unless the phone holds the conversation whole: the list pages
                // and the sync record how many messages each has, and holding
                // that many, the cache is the answer and asking costs a round
                // trip before the change can be sent. Most conversations are a
                // single message, so most actions go out as one request.
                val cached =
                    forAccount
                        .filter { it.emailId == null }
                        .map { it.threadId }
                        .distinct()
                        .associateWith { database.emails().inThread(accountKey, it) }
                val heldWhole = cached.filter { (threadId, emails) ->
                    val counted = database.threads().byUid(StoreKey.objectKey(accountKey, threadId))
                    counted != null && emails.size >= counted.messageCount
                }
                val conversations = (cached.keys - heldWhole.keys).map(::ThreadId)

                val members =
                    heldWhole.mapValues { (_, emails) -> emails.map { it.emailId } } +
                        if (conversations.isEmpty()) {
                            emptyMap()
                        } else {
                            val lookup = RequestBuilder()
                            val get = lookup.add(ThreadGet(accountId, ids = conversations))

                            client.send(lookup).result(get).list.associate { thread ->
                                thread.id.value to thread.emailIds.map { it.value }
                            }
                        }

                val ids =
                    forAccount
                        .flatMap { target ->
                            target.emailId?.let { listOf(it) }
                                // A pin goes on one email of the conversation, which pins all of
                                // it: setting it on each would pin each one on its own (#105).
                                ?: if (action is MailAction.Pin && action.pinned) {
                                    listOfNotNull(
                                        pinTarget(
                                                database
                                                    .emails()
                                                    .inThread(target.accountKey, target.threadId),
                                                ownMail(target.accountKey),
                                            )
                                            ?.emailId ?: members[target.threadId]?.lastOrNull()
                                    )
                                } else {
                                    // The cache as well, for a conversation the
                                    // server no longer knows by that id: what this
                                    // phone has seen of it is still worth moving.
                                    members[target.threadId].orEmpty() +
                                        database
                                            .emails()
                                            .inThread(target.accountKey, target.threadId)
                                            .map { it.emailId }
                                }
                        }
                        .distinct()
                        .map(::EmailId)

                if (ids.isEmpty()) return@forEach

                val request = RequestBuilder()

                // No `ifInState`, deliberately. The server bumps the account's
                // Email state on every IMAP sync and flag change, and on the
                // action before this one, so a token read from the cache is
                // often stale by the time a second swipe arrives. The server
                // then answers `stateMismatch` and nothing is changed -- which
                // the user sees as "may not have reached the server" for a
                // plain archive or trash. These are relocations of named
                // messages, each one undoable; last writer wins is the right
                // answer, not a refusal.
                val set =
                    if (action == MailAction.Trash) {
                        // `destroy` is the move to Trash. The server has no
                        // hard-delete path, so this is a relocation.
                        EmailSet(accountId = accountId, destroy = ids)
                    } else {
                        // A missing binding is reported, never skipped. Silently
                        // doing nothing here is the worst possible outcome: the
                        // row has already left the list locally, so the user
                        // sees a successful archive while the server keeps the
                        // message and hands it straight back on the next sync.
                        val patch =
                            patchFor(action, accountKey)
                                ?: error(
                                    "This account has no mailbox to move ${action::class.simpleName} " +
                                        "relative to yet. Its labels have not been synced."
                                )

                        EmailSet(accountId = accountId, update = ids.associateWith { patch })
                    }

                val handle = request.add(set)
                val result = client.send(request).result(handle)

                // `Email/set` reports per-message refusals inside a perfectly
                // successful 200, so a request that "worked" can have changed
                // nothing. Ignoring notUpdated is why archiving appeared to
                // succeed while the server kept the message and handed it back
                // on the next sync.
                if (result.hasFailures) {
                    val failure = result.firstFailure()

                    error(failure?.description ?: failure?.type ?: "The server refused the change.")
                }
            }
    }

    /**
     * Snooze, which is `Thread/set` and therefore its own path.
     *
     * A conversation is the unit here, not a message, so this is the one action that does not have
     * to resolve thread ids into email ids first — and the one that would be wrong if it did, since
     * snoozing half a conversation is not a thing the product offers.
     */
    private suspend fun sendSnooze(action: MailAction.Snooze, targets: List<ActionTarget>) {
        val at = action.until?.let(::asUtcDateTime)

        targets
            .groupBy { it.accountKey }
            .forEach { (accountKey, forAccount) ->
                val account = database.accounts().byUid(accountKey) ?: return@forEach
                val client = clients.forAccount(accountKey) ?: return@forEach

                val request = RequestBuilder()
                val handle =
                    request.add(
                        ThreadSet(
                            accountId = AccountId(account.accountId),
                            update =
                                forAccount.associate {
                                    ThreadId(it.threadId) to ThreadPatch.snoozedUntil(at)
                                },
                        )
                    )

                val result = client.send(request).result(handle)

                if (result.notUpdated.isNotEmpty()) {
                    val failure = result.notUpdated.values.first()

                    error(failure.description ?: failure.type)
                }
            }
    }

    /**
     * A tab move, which is `Thread/set { inboxTab }` and declares the extension it belongs to.
     *
     * A refusal is reported rather than retried: the key is one the reader no longer has — a
     * built-in switched off on the web, a tab of their own deleted there — and the server answers
     * that with `invalidProperties` rather than filing the conversation under Primary. The local
     * write has already moved the row, so the user is shown the refusal and given the way back.
     */
    private suspend fun sendTab(action: MailAction.MoveToTab, targets: List<ActionTarget>) {
        targets
            .groupBy { it.accountKey }
            .forEach { (accountKey, forAccount) ->
                val account = database.accounts().byUid(accountKey) ?: return@forEach
                val client = clients.forAccount(accountKey) ?: return@forEach

                val request = RequestBuilder(using = Capability.USING_INBOX_TABS)
                val handle =
                    request.add(
                        ThreadSet.moveToTab(
                            accountId = AccountId(account.accountId),
                            threadIds = forAccount.map { ThreadId(it.threadId) },
                            tab = action.tab,
                        )
                    )

                val result = client.send(request).result(handle)
                val failure = result.notUpdated.values.firstOrNull() ?: return@forEach

                error(failure.description ?: failure.type)
            }
    }

    /**
     * The wire form of a snooze time: UTC, seconds, `Z`.
     *
     * Spelled out rather than left to a default formatter. JMAP's UTCDate is a specific shape and a
     * local-zone timestamp would snooze somebody's mail to the wrong hour without failing.
     */
    private fun asUtcDateTime(epochMillis: Long): String =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
            .withZone(ZoneOffset.UTC)
            .format(Instant.ofEpochMilli(epochMillis))

    /**
     * The patch for an action, resolved against this account's own bindings.
     *
     * Null when the account has no Inbox binding to move in or out of — a move with nothing to move
     * relative to is not a no-op to be sent blindly, it is a change we cannot express.
     */
    private suspend fun patchFor(action: MailAction, accountKey: String): EmailPatch? =
        when (action) {
            is MailAction.Star -> EmailPatch.build { flagged(action.flagged) }
            is MailAction.Pin -> EmailPatch.build { pinned(action.pinned) }
            is MailAction.MarkRead -> EmailPatch.build { seen(action.seen) }

            // Archiving removes Inbox and adds nothing. Adding an Archive label
            // instead leaves the message in the inbox as well, which is not
            // what anyone means by archiving.
            // Archiving removes Inbox and adds nothing -- on an account where
            // the message belongs to something else as well. JMAP requires every
            // message to be in at least one mailbox, and the server enforces it
            // ("An Email must belong to at least one Mailbox"), so on a plain
            // IMAP account whose message is *only* in Inbox that removal is
            // invalid. There the Archive binding is where it has to go, which is
            // what that binding is for: IMAP location bookkeeping.
            MailAction.Archive -> {
                val inbox = inbox(accountKey) ?: return null
                val needsSomewhere = onlyInInbox(accountKey, inbox)
                val archive = if (needsSomewhere) binding(accountKey, "archive") else null

                if (needsSomewhere && archive == null) return null

                EmailPatch.build {
                    archive?.let { addMailbox(it) }
                    removeMailbox(inbox)
                }
            }

            // Out of the bin as well as into the inbox, as the web's restore
            // does: Trash, Spam and Archive all come off. Adding Inbox alone --
            // which this did -- left an undone trash in the inbox and the bin
            // at once, and the server's own trash had already taken Inbox away,
            // so nothing else would ever clean it up.
            MailAction.MoveToInbox -> {
                val inbox = inbox(accountKey) ?: return null
                val leaving =
                    listOf("trash", "junk", "archive").mapNotNull { binding(accountKey, it) }

                EmailPatch.build {
                    addMailbox(inbox)
                    leaving.forEach { removeMailbox(it) }
                }
            }

            MailAction.MarkSpam -> {
                val junk = binding(accountKey, "junk") ?: return null
                val inbox = inbox(accountKey)

                EmailPatch.build {
                    addMailbox(junk)
                    // Removed as well as added: spam that stays in the inbox
                    // has not been marked as anything the user can see.
                    inbox?.let { removeMailbox(it) }
                }
            }

            is MailAction.SetLabel -> {
                val binding =
                    action.label.bindings.bindingIn(accountKey)
                        ?: error(
                            "\"${action.label.name}\" is not one of this account's labels, so it " +
                                "cannot be put on mail here."
                        )

                EmailPatch.build {
                    if (action.applied) addMailbox(binding) else removeMailbox(binding)
                }
            }

            is MailAction.MoveTo -> {
                // No inbox binding is a move this account cannot express, like
                // Archive's; a label it does not bind is a refusal with a name.
                val joining =
                    moveBinding(action.target, accountKey)
                        ?: if (action.target == null || action.target.isInbox) return null
                        else
                            error(
                                "\"${action.target.name}\" is not one of this account's labels, " +
                                    "so mail here cannot be moved to it."
                            )
                val leaving = action.leaving

                if (leaving == null || leaving.isInbox) {
                    // Leaving the inbox for a label is archiving with a label
                    // attached, so it is built the way Archive is: on an account
                    // with no All Mail the Archive binding goes on as well,
                    // which is what the web's move does there.
                    val inbox = inbox(accountKey) ?: return null
                    val archive =
                        if (onlyInInbox(accountKey, inbox)) binding(accountKey, "archive") else null

                    EmailPatch.build {
                        addMailbox(joining)
                        archive?.let { addMailbox(it) }
                        if (inbox != joining) removeMailbox(inbox)
                    }
                } else {
                    // A label this account does not bind has nothing to take
                    // off here, which is not a refusal: the conversation still
                    // gains the target.
                    val left = leaving.bindings.bindingIn(accountKey).takeIf { it != joining }

                    EmailPatch.build {
                        addMailbox(joining)
                        left?.let { removeMailbox(it) }
                    }
                }
            }

            // Handled by sendSnooze and sendTab, which speak Thread/set.
            is MailAction.Snooze,
            is MailAction.MoveToTab -> null

            MailAction.Trash -> null
        }

    private suspend fun inbox(accountKey: String): MailboxId? = binding(accountKey, "inbox")

    /** One side of a move in one account: the label's binding, or the inbox's for null. */
    private suspend fun moveBinding(label: Label?, accountKey: String): MailboxId? =
        if (label == null || label.isInbox) inbox(accountKey)
        else label.bindings.bindingIn(accountKey)

    /**
     * Whether this account's messages sit in the Inbox and nowhere else.
     *
     * A Gmail-backed account keeps everything in an All Mail container as well, so removing Inbox
     * leaves the message somewhere. A plain IMAP account may not, and there the same removal is
     * rejected outright.
     */
    private suspend fun onlyInInbox(accountKey: String, inbox: MailboxId): Boolean =
        database.mailboxes().forAccount(accountKey).none {
            it.mailboxId != inbox.value && it.role == "all"
        }

    private suspend fun binding(accountKey: String, role: String): MailboxId? =
        database.mailboxes().byRole(accountKey, role)?.let { MailboxId(it.mailboxId) }

    private companion object {
        /** The role plMail gives the mailbox a snoozed conversation waits in. */
        const val SNOOZED_ROLE = "snoozed"
        const val SENT_ROLE = "sent"
        const val DRAFTS_ROLE = "drafts"

        /** Spam, by the role JMAP gives it. */
        const val JUNK_ROLE = "junk"

        /** Trash and Spam, by the roles JMAP gives them. */
        val BIN_ROLES = setOf("trash", "junk")
    }
}

/** Where a label lives in one account, or null when it is not bound there at all. */
internal fun List<LabelBinding>.bindingIn(accountKey: String): MailboxId? = firstOrNull {
    it.accountKey == accountKey
}
    ?.let { MailboxId(it.mailboxId) }

/**
 * The same message with one binding added or removed.
 *
 * `mailboxIds` is stored as a comma-separated list rather than a table, because nothing joins on it
 * — but that makes naive string editing dangerous, so this goes through a set: adding twice is
 * idempotent and removing "12" must not also strike "120".
 */
internal fun EmailEntity.withBinding(binding: MailboxId, applied: Boolean): EmailEntity {
    val current = mailboxIds.split(",").filter { it.isNotBlank() }.toMutableSet()

    if (applied) current.add(binding.value) else current.remove(binding.value)

    return copy(mailboxIds = current.joinToString(","))
}

/**
 * Takes an archived conversation out of every inbox list, whichever one it is listed in.
 *
 * Not by [inboxFeedId] the way `MailActions.clearFromInbox` does it: that names where the
 * *projection* files a conversation, and a row the server's own query paged into Primary — before
 * the classification arrived, or under a tab switched off since — is in a list that rule does not
 * name, and stayed there with the row swiped aside over its icon. Labels and search results keep
 * it: archiving takes away the inbox, nothing else.
 */
internal suspend fun PlMailDatabase.clearFromInboxLists(accountKey: String, threadId: String) {
    feed()
        .clearThreadFrom(
            accountKey = accountKey,
            threadId = threadId,
            feedIds = listOf(Feed.UNIFIED_INBOX.id) + MailCategory.entries.map { it.feedId },
            prefix = TAB_FEED_PREFIX,
        )

    // Every unified inbox's own list is an inbox list.
    feed()
        .clearThreadFrom(
            accountKey = accountKey,
            threadId = threadId,
            feedIds = emptyList(),
            prefix = INBOX_SCOPE_PREFIX,
        )
}

/** [clearFromInboxLists] for one email's rows (#106), where a list shows one row per email. */
internal suspend fun PlMailDatabase.clearEmailFromInboxLists(accountKey: String, emailId: String) {
    feed()
        .clearEmailFrom(
            accountKey = accountKey,
            emailId = emailId,
            feedIds = listOf(Feed.UNIFIED_INBOX.id) + MailCategory.entries.map { it.feedId },
            prefix = TAB_FEED_PREFIX,
        )

    // Every unified inbox's own list is an inbox list.
    feed()
        .clearEmailFrom(
            accountKey = accountKey,
            emailId = emailId,
            feedIds = emptyList(),
            prefix = INBOX_SCOPE_PREFIX,
        )
}

/**
 * The email a conversation's pin goes on (#105): its newest received email that is not filed in
 * [ownMail], the account's Sent and Drafts, as the server puts a conversation's pin there. Null
 * when the cache holds none of it.
 */
internal fun pinTarget(messages: List<EmailEntity>, ownMail: Set<String>): EmailEntity? =
    messages
        .filter { email -> !email.isDraft && email.mailboxIds.splitIds().none { it in ownMail } }
        .maxByOrNull { it.receivedAt ?: Long.MIN_VALUE }

/** A `LIKE` prefix no list id starts with, for the scoped removals that name their lists. */
private const val NO_PREFIX = "\u0000"
