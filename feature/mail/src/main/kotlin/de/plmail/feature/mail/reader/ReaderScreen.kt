package de.plmail.feature.mail.reader

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.Forward
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.automirrored.outlined.ReplyAll
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.FileProvider
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import de.plmail.core.data.ImageTrust
import de.plmail.core.data.Label
import de.plmail.core.data.MailAction
import de.plmail.core.data.UnreactOutcome
import de.plmail.core.data.people
import de.plmail.core.database.AccountEntity
import de.plmail.core.database.AttachmentEntity
import de.plmail.core.designsystem.PlMailDivider
import de.plmail.core.designsystem.PlMailSurface
import de.plmail.core.designsystem.PlMailSurfaceKind
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.core.ui.R as UiR
import de.plmail.core.ui.SenderAvatar
import de.plmail.core.ui.asListDate
import de.plmail.feature.mail.R
import de.plmail.feature.mail.SnoozeMenu
import de.plmail.feature.mail.SnoozePicker
import de.plmail.jmap.mail.EmailAddress
import de.plmail.jmap.methods.Integration
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The letter shown on a sender's avatar. Skips punctuation, so "+ada@…" is still an A.
 *
 * The **display name** is preferred over the address here, which is the opposite of what the avatar
 * *colour* is hashed from and deliberately so. Colour has to be stable for a person, so it comes
 * from the address; the letter is a label for a human reading it, and "Anthropic, PBC" showing an I
 * because the address is `invoice+statements@…` reads as a bug rather than as a hash.
 */
private fun avatarInitial(name: String?, address: String?): String =
    (name.orEmpty() + address.orEmpty()).firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"

/**
 * One conversation.
 *
 * Newest expanded, older collapsed. A thread of thirty is otherwise a wall of quoted text, and the
 * newest message is nearly always why it was opened.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    accountKey: String,
    threadId: String,
    subject: String?,
    onReply: (emailId: String, all: Boolean) -> Unit,
    onForward: (emailId: String) -> Unit,
    /** Opens one of the conversation's drafts in the composer. */
    onEditDraft: (emailId: String) -> Unit = {},
    /** Opened from Trash: shows the messages thrown away rather than the ones kept. */
    fromBin: Boolean = false,
    /** Whether the server offers pins (#105); the pin button is hidden without them. */
    canPin: Boolean = false,
    /** The conversation's account, for what may be done in it (#193). */
    account: AccountEntity? = null,
    /**
     * Opened from a list of single emails (#106): this email alone, with a way to the whole
     * conversation. Null shows the conversation.
     */
    emailId: String? = null,
    /** Null where the list is already on screen beside this, and there is nothing to go back to. */
    onBack: (() -> Unit)? = null,
    /**
     * Applies an action to the conversation on screen.
     *
     * Hoisted rather than owned, and the reason is the undo. Archiving from here closes the reader,
     * so a snackbar hosted *by* the reader would leave with it — taking the way back with it, on
     * exactly the actions where the way back matters most. [MailPane] outlives both panes and is
     * where the announcement belongs.
     */
    onAction: (MailAction) -> Unit = {},
    /** Opens the "Label as" sheet, which is hosted a level up for the same reason. */
    onLabel: () -> Unit = {},
    /** Opens the "Move to" sheet, hosted beside it. */
    onMove: () -> Unit = {},
    /** Goes to a label's own list, from a chip under the subject. */
    onOpenLabel: (Label) -> Unit = {},
    /**
     * Opens the conversation below this one in the list it was opened from, on a swipe left. Null
     * where there is none, or where this was not opened from a list.
     */
    onNext: (() -> Unit)? = null,
    /** The conversation above, on a swipe right. Null as for [onNext]. */
    onPrevious: (() -> Unit)? = null,
    /**
     * Opens a message's sender in the contacts (#117): their page, or a new contact for them. Null
     * where the server has no contacts, which hides the menu entry.
     */
    onSenderContact: ((name: String?, address: String) -> Unit)? = null,
    viewModel: ReaderViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val header by viewModel.header.collectAsStateWithLifecycle()
    val working by viewModel.working.collectAsStateWithLifecycle()
    val people =
        remember(account?.peopleJson) {
            account?.people().orEmpty().associate { it.id to it.name }
        }
    val ai by viewModel.ai.collectAsStateWithLifecycle()
    val replyAllFirst by viewModel.replyAllFirst.collectAsStateWithLifecycle()
    val readAfterMillis by viewModel.readAfterMillis.collectAsStateWithLifecycle()

    // Opens at the first message that was unread (#58), once. The subject row
    // is item 0, so a message's item is its index plus one. Keyed on the uid,
    // which the view model decides once per conversation, so a rebuild once
    // bodies arrive does not pull the list back while it is being read. Only
    // into this conversation: the view model outlives a swipe, and until it has
    // opened the next one its state still holds the last.
    val listState = rememberLazyListState()
    // The conversation with its middle folded (#138). The list walks these,
    // not the messages, so a message's item is its place among them.
    // Folded in conversation order and only then turned round, so newest first
    // folds the same middle and expands the same messages (#192).
    val order by viewModel.newestFirst.collectAsStateWithLifecycle()
    val newestFirst = order == true
    val entries =
        remember(state.messages, state.openFolds, newestFirst) {
            state.messages.folded(state.openFolds).drawn(newestFirst)
        }
    // Newest first opens at the top, where the newest messages are: starting
    // at the oldest unread one would scroll past the newer ones above it. Not
    // before the order is known, or the list would jump for the old one.
    val firstUnread = state.firstUnread.takeIf { order == false }
    LaunchedEffect(firstUnread) {
        val at = entries.indexOfFirst { entry ->
            entry is FoldSegment.Shown &&
                entry.item.email.uid == firstUnread &&
                entry.item.email.accountKey == accountKey &&
                entry.item.email.threadId == threadId
        }
        if (at >= 0) listState.scrollToItem(at + 1)
    }

    // The *app's* scheme, never the system's. `isSystemInDarkTheme()` was here
    // and it is wrong in both directions once there are six themes: Nord on a
    // phone in light mode drew every message as sent -- a white newsletter in a
    // dark app -- and Solar on a phone in dark mode inverted messages onto a
    // near-black that the light theme around them never uses.
    val colors = PlMailTheme.colors
    val isDark = colors.isDark
    val palette = remember(colors) { MessagePalette.of(colors) }

    val context = LocalContext.current
    val snackbars = remember { SnackbarHostState() }

    LaunchedEffect(accountKey, threadId, fromBin, emailId) {
        viewModel.open(accountKey, threadId, subject, fromBin, emailId)
    }

    // Who else has it open (#255), asked only where somebody else could and only while in front.
    val hasTeam = account?.hasTeam == true
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(accountKey, threadId, hasTeam, lifecycle) {
        if (hasTeam) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                viewModel.beHere(accountKey, threadId)
            }
        }
    }

    // The attachment the save picker is currently being opened for. Held here
    // rather than passed through the launcher because `CreateDocument` hands
    // back a Uri and nothing else -- there is no room in the contract for
    // "which of the four attachments this was".
    var saving by remember { mutableStateOf<AttachmentEntity?>(null) }

    val savePicker =
        rememberLauncherForActivityResult(
            // The mime type is supplied per launch below; this one is the
            // contract's fallback and is never what the picker actually uses.
            ActivityResultContracts.CreateDocument("application/octet-stream")
        ) { destination ->
            val attachment = saving
            saving = null

            // Null means the user backed out of the picker, which is not a
            // failure and must not be announced as one.
            if (destination != null && attachment != null) {
                viewModel.saveAttachment(attachment, destination)
            }
        }

    // Collected as events rather than read off the state: opening a file is a
    // one-off, and a rotation must not relaunch the document viewer.
    LaunchedEffect(viewModel) {
        viewModel.open.collect { openable -> context.openExternally(openable) }
    }

    state.failure?.let { failure ->
        val message =
            stringResource(
                when (failure.what) {
                    FailedAt.DOWNLOAD -> R.string.attachment_download_failed
                    FailedAt.SAVE -> R.string.attachment_save_failed
                    FailedAt.SOURCE -> R.string.source_failed
                    FailedAt.DISCARD -> R.string.draft_discard_failed
                    FailedAt.IMAGE_TRUST -> R.string.image_trust_failed
                    FailedAt.INTEGRATION_SAVE -> R.string.attachment_save_to_failed
                    FailedAt.REACT -> R.string.reaction_failed
                    FailedAt.REACT_NOT_EMOJI -> R.string.reaction_not_emoji
                    FailedAt.ASSIGN -> R.string.assign_failed
                }
            )

        // Keyed on the id, so two identical failures are two snackbars rather
        // than one -- `showSnackbar` suspends until dismissed, and a key on the
        // message alone would swallow the second.
        LaunchedEffect(failure.id) {
            // The server's own words after ours. This audience runs the server,
            // and "Connection refused" is the diagnosis; a translated sentence
            // on its own tells them only that something they already saw fail
            // has failed.
            snackbars.showSnackbar(
                failure.detail?.takeIf { it.isNotBlank() }?.let { "$message $it" } ?: message
            )
            viewModel.failureShown(failure.id)
        }
    }

    state.savedTo?.let { saved ->
        val message = stringResource(R.string.attachment_saved_to, saved.name)

        LaunchedEffect(saved.id) {
            snackbars.showSnackbar(message)
            viewModel.savedShown(saved.id)
        }
    }

    // A reaction is held by the server for a moment (#240): Undo is offered for
    // exactly the window it said, and the snackbar goes when the window does,
    // so it never offers what the server would refuse.
    state.reactionSent?.let { notice ->
        val message = stringResource(R.string.reaction_sent)
        val undo = stringResource(R.string.undo)

        LaunchedEffect(notice.id) {
            if (notice.reactionId == null) {
                snackbars.showSnackbar(message)
            } else {
                val result =
                    withTimeoutOrNull(notice.undoWindowMs) {
                        snackbars.showSnackbar(
                            message = message,
                            actionLabel = undo,
                            duration = SnackbarDuration.Indefinite,
                        )
                    }

                if (result == SnackbarResult.ActionPerformed) {
                    viewModel.undoReaction(notice)
                }
            }
            viewModel.reactionSentShown(notice.id)
        }
    }

    state.reactionUndo?.let { undone ->
        val message =
            stringResource(
                when (undone.outcome) {
                    UnreactOutcome.Undone -> R.string.reaction_undone
                    UnreactOutcome.TooLate -> R.string.reaction_too_late
                    UnreactOutcome.Failed -> R.string.reaction_undo_failed
                }
            )

        LaunchedEffect(undone.id) {
            snackbars.showSnackbar(message)
            viewModel.reactionUndoShown(undone.id)
        }
    }

    state.source?.let { source ->
        MessageSourceSheet(
            source = source,
            onClose = viewModel::closeSource,
            onShare = { source.text?.let { context.shareText(source.title, it) } },
        )
    }

    // A Scaffold rather than a bare LazyColumn: the reader is a top-level pane
    // and nothing above it applies window insets, so without this the subject
    // renders underneath the status bar.
    // The user's reading density, where they have chosen one differing from the
    // overall setting. Around the Scaffold rather than around the message body:
    // the toolbar, the header block and the attachment strip are all part of
    // reading a message, and a density that moved only the prose would leave
    // the furniture around it at gaps chosen for a different one.
    PlMailSurface(PlMailSurfaceKind.READING) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                ReaderBar(
                    account = account,
                    isSnoozed = state.snoozedUntil != null,
                    isStarred = header.isStarred,
                    isPinned = header.isPinned.takeIf { canPin },
                    onBack = onBack,
                    onAction = onAction,
                    onLabel = onLabel,
                    onMove = onMove,
                )
            },
            snackbarHost = { SnackbarHost(snackbars) },
            bottomBar = {
                // The conversation's newest message, expanded or not. A thread is
                // answered at its end; the per-message row inside each card is what
                // answers a particular one. Not counting the user's own drafts: a
                // reply sitting unsent at the end of the thread is nobody to answer,
                // and answering it addressed the next reply to nobody.
                (state.messages.lastOrNull { !it.email.isDraft } ?: state.messages.lastOrNull())
                    ?.takeIf { account?.mayDraft != false }
                    ?.let { newest ->
                        ReaderActionBar(
                            canReplyAll = newest.canReplyAll,
                            replyAllFirst = replyAllFirst,
                            onReply = { onReply(newest.email.emailId, false) },
                            onReplyAll = { onReply(newest.email.emailId, true) },
                            onForward = { onForward(newest.email.emailId) },
                        )
                    }
            },
        ) { insets ->
            LazyColumn(
                state = listState,
                modifier =
                    Modifier.fillMaxSize()
                        .padding(insets)
                        .swipeBetweenConversations(onNext = onNext, onPrevious = onPrevious),
            ) {
                // The subject, on the page rather than in the bar. In the bar it
                // had one line between the back arrow and the actions, which on
                // a phone is about twenty characters of a subject that is
                // usually longer -- and it took the room the actions wanted.
                // Here it wraps to whatever it needs and scrolls away with the
                // conversation it names.
                item(key = SUBJECT_KEY) {
                    ReaderHeader(
                        subject =
                            state.subject?.takeIf { it.isNotBlank() }
                                ?: stringResource(UiR.string.no_subject),
                        state = header,
                        onOpenLabel = onOpenLabel,
                        onRemoveLabel = { onAction(MailAction.SetLabel(it, applied = false)) },
                        onAddLabel = onLabel.takeIf { account?.mayOrganize != false },
                        onSnooze = { onAction(MailAction.Snooze(it?.toEpochMilli())) },
                        others = working.others,
                        onAssign = viewModel::assign,
                    )
                }

                // What a model made of the conversation (#184), where the server
                // offers it and there is enough to summarise without the drafts (#250).
                val minMessages = ai.capability?.summary?.minMessages
                if (minMessages != null && state.summarisableCount >= minMessages) {
                    item(key = SUMMARY_KEY) {
                        ConversationSummary(
                            summary = ai.summary,
                            isFullRun = ai.summaryFull,
                            onSummarise = viewModel::summarise,
                            onStop = viewModel::stopSummary,
                        )
                    }
                }

                // Opened as one email of a list of single emails (#106): the rest of
                // its conversation is a tap away.
                if (state.hiddenCount > 0) {
                    item(key = WHOLE_CONVERSATION_KEY) {
                        TextButton(
                            onClick = viewModel::showWholeConversation,
                            modifier = Modifier.padding(horizontal = PlMailTheme.spacing.small),
                        ) {
                            Text(
                                pluralStringResource(
                                    R.plurals.reader_whole_conversation,
                                    state.hiddenCount,
                                    state.hiddenCount,
                                )
                            )
                        }
                    }
                }

                entries.forEach { entry ->
                    when (entry) {
                        is FoldSegment.Folded ->
                            item(key = entry.foldKey) {
                                FoldCard(
                                    messages = entry.drawn(newestFirst),
                                    onOpen = { viewModel.openFold(entry.foldKey) },
                                )
                            }
                        is FoldSegment.Shown ->
                            item(key = entry.item.email.uid) {
                                val message = entry.item
                                Message(
                                    message = message,
                                    isDark = isDark,
                                    palette = palette,
                                    busyAttachments = state.busyAttachments,
                                    onToggle = { viewModel.toggleExpanded(message.email.uid) },
                                    onShowImages = {
                                        viewModel.allowRemoteImages(message.email.uid)
                                    },
                                    onTrustImages = {
                                        viewModel.trustImagesFrom(message.email.uid)
                                    },
                                    onDistrustImages = {
                                        viewModel.distrustImagesFrom(message.email.uid)
                                    },
                                    onToggleOriginal = {
                                        viewModel.toggleOriginal(message.email.uid)
                                    },
                                    onDisplayed = { viewModel.markRead(accountKey, message.email) },
                                    readAfterMillis = readAfterMillis,
                                    onOpenAttachment = viewModel::openAttachment,
                                    onSaveAttachment = { attachment ->
                                        saving = attachment
                                        savePicker.launch(attachment.name ?: DEFAULT_SAVE_NAME)
                                    },
                                    saveTargets = state.saveTargets,
                                    onSaveTo = viewModel::saveTo,
                                    onShowSource = { viewModel.showSource(message) },
                                    onSenderContact =
                                        onSenderContact?.let { open ->
                                            message.email.fromAddress
                                                ?.takeIf { it.isNotBlank() }
                                                ?.let { address ->
                                                    { open(message.email.fromName, address) }
                                                }
                                        },
                                    onEditDraft = { onEditDraft(message.email.emailId) },
                                    onDiscardDraft = { viewModel.discardDraft(message) },
                                    onRetryDecryption = {
                                        viewModel.retryDecryption(message.email.uid)
                                    },
                                    onSwipe = { next ->
                                        (if (next) onNext else onPrevious)?.invoke()
                                    },
                                    onReact = { emoji -> viewModel.react(message, emoji) },
                                    writtenBy =
                                        writersLine(
                                            working.writers[message.email.emailId],
                                            people,
                                            message.email.isDraft,
                                        ),
                                    translation =
                                        if (ai.canTranslate) {
                                            MessageTranslation(
                                                answer = ai.translations[message.email.uid],
                                                isShowing =
                                                    message.email.uid in ai.showingTranslation,
                                                language = ai.translationLanguage,
                                                onTranslate = { viewModel.translate(message) },
                                                onOriginal = {
                                                    viewModel.showUntranslated(message.email.uid)
                                                },
                                            )
                                        } else {
                                            null
                                        },
                                )
                            }
                    }
                }
            }
        }
    }
}

/** The subject row's key in the reader's list, which no message uid can collide with. */
private const val WHOLE_CONVERSATION_KEY = "whole-conversation"

private const val SUBJECT_KEY = "reader:subject"

private const val SUMMARY_KEY = "reader:summary"

/** A message's translation (#184), as the card draws it; null where translating is off. */
internal class MessageTranslation(
    val answer: AiAnswer?,
    val isShowing: Boolean,
    /** The person's chosen language, or null for the app's. */
    val language: String?,
    val onTranslate: () -> Unit,
    val onOriginal: () -> Unit,
)

/**
 * How a conversation is answered, at the foot of the reader, shaped like Gmail's.
 *
 * With one other person in it: Reply and Forward, two pills. Reply-all is not offered at all rather
 * than greyed: a button that sends to exactly the same person under a different name teaches people
 * not to trust the difference, which is how a private reply eventually goes to a mailing list.
 *
 * With several: Reply-all is the wide pill, because answering everyone is what a conversation
 * between several people mostly wants, and Reply and Forward are round buttons either side of it.
 * Everything on the bar itself, with no overflow to open. Forward gives up its label as well as
 * Reply: "Allen antworten" beside "Weiterleiten" does not fit a 360dp phone without one of them
 * ending in an ellipsis, and the reply-all label is the one that must survive.
 *
 * @param canReplyAll whether a reply-all would reach anyone the plain reply does not.
 * @param replyAllFirst whether the person set Reply all as their default reply (#242), which puts
 *   it before Reply and changes nothing else.
 */
// Internal rather than private so `ReaderActionBarScreenshotTest` can draw it.
// The alternative is screenshotting the whole reader, which needs a ViewModel,
// a database and a thread to open -- none of which this bar's appearance
// depends on, and all of which would have to keep working for a change in a
// button to be visible.
@Composable
internal fun ReaderActionBar(
    canReplyAll: Boolean,
    replyAllFirst: Boolean = false,
    onReply: () -> Unit,
    onReplyAll: () -> Unit,
    onForward: () -> Unit,
) {
    val spacing = PlMailTheme.spacing
    val colors = PlMailTheme.colors

    Column(modifier = Modifier.background(colors.surface).navigationBarsPadding()) {
        // The bar is part of the page, separated by a line rather than lifted by
        // a shadow, like every other edge in this app.
        PlMailDivider()

        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .padding(horizontal = spacing.gutter, vertical = spacing.small),
            horizontalArrangement = Arrangement.spacedBy(spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val tonal =
                ButtonDefaults.filledTonalButtonColors(
                    containerColor = colors.accentSoft,
                    contentColor = colors.accent,
                )

            if (canReplyAll) {
                if (!replyAllFirst) {
                    CompactAction(
                        icon = Icons.AutoMirrored.Outlined.Reply,
                        label = stringResource(R.string.reader_reply),
                        onClick = onReply,
                    )
                }

                ActionPill(
                    icon = Icons.AutoMirrored.Outlined.ReplyAll,
                    label = stringResource(R.string.reader_reply_all),
                    onClick = onReplyAll,
                    colors = tonal,
                )

                if (replyAllFirst) {
                    CompactAction(
                        icon = Icons.AutoMirrored.Outlined.Reply,
                        label = stringResource(R.string.reader_reply),
                        onClick = onReply,
                    )
                }

                CompactAction(
                    icon = Icons.AutoMirrored.Outlined.Forward,
                    label = stringResource(R.string.reader_forward),
                    onClick = onForward,
                )
            } else {
                ActionPill(
                    icon = Icons.AutoMirrored.Outlined.Reply,
                    label = stringResource(R.string.reader_reply),
                    onClick = onReply,
                    colors = tonal,
                )

                ActionPill(
                    icon = Icons.AutoMirrored.Outlined.Forward,
                    label = stringResource(R.string.reader_forward),
                    onClick = onForward,
                    colors = tonal,
                )
            }
        }
    }
}

/** A wide pill with its label: the answer the bar expects. */
@Composable
private fun RowScope.ActionPill(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    colors: ButtonColors,
) {
    val spacing = PlMailTheme.spacing

    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier.weight(1f).heightIn(min = spacing.touchTarget),
        colors = colors,
        // Material's own content padding is 24dp at each end, which on a phone
        // is most of what a German verb needs: "Weiterleiten" arrived as
        // "Weiterleit…" while the padding beside it sat empty. The pill is
        // already separated by its fill and sized by `weight`, so the padding is
        // decoration rather than structure -- and the label is the part that has
        // to survive.
        contentPadding = PaddingValues(horizontal = spacing.small),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.padding(end = spacing.tiny),
        )
        Text(text = label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A round button beside the wide one: the same fill, its label spoken rather than drawn. */
@Composable
private fun CompactAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    val colors = PlMailTheme.colors

    FilledTonalIconButton(
        onClick = onClick,
        modifier = Modifier.size(PlMailTheme.spacing.touchTarget),
        colors =
            IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = colors.accentSoft,
                contentColor = colors.accent,
            ),
    ) {
        Icon(imageVector = icon, contentDescription = label)
    }
}

/**
 * The reader's chrome: what to do with this conversation, and the way out.
 *
 * The two destructive moves are buttons and everything else is in the overflow, matching the
 * selection bar above the list — the same conversation must not offer a different set of verbs
 * depending on whether it is open. Reply is deliberately *not* here: it is in [ReaderActionBar] at
 * the foot of the screen, next to the thumb that would use it, and the two must not both offer it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderBar(
    /** What may be done here (#193); null, and everything, until it is known. */
    account: AccountEntity?,
    isSnoozed: Boolean,
    isStarred: Boolean,
    /** Null where the server offers no pins (#105). */
    isPinned: Boolean?,
    onBack: (() -> Unit)?,
    onAction: (MailAction) -> Unit,
    onLabel: () -> Unit,
    onMove: () -> Unit,
) {
    var isMenuOpen by remember { mutableStateOf(false) }
    var isSnoozeOpen by remember { mutableStateOf(false) }
    var isPickingTime by remember { mutableStateOf(false) }

    if (isPickingTime) {
        SnoozePicker(
            onDismiss = { isPickingTime = false },
            onChosen = {
                isPickingTime = false
                onAction(MailAction.Snooze(it.toEpochMilli()))
            },
        )
    }

    TopAppBar(
        colors =
            TopAppBarDefaults.topAppBarColors(
                // The bar is part of the page rather than a separate plane, as
                // everywhere else in this app: Material's default tints it as
                // the content scrolls under it, which reintroduces the elevation
                // model this design does not use.
                containerColor = PlMailTheme.colors.surface,
                scrolledContainerColor = PlMailTheme.colors.surface,
                titleContentColor = PlMailTheme.colors.ink,
                navigationIconContentColor = PlMailTheme.colors.inkSoft,
                actionIconContentColor = PlMailTheme.colors.inkSoft,
            ),
        // No title: the subject is the first thing on the page -- see
        // [ReaderHeader] -- and the bar is the actions' alone.
        title = {},
        navigationIcon = {
            onBack?.let { back ->
                IconButton(onClick = back) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.reader_back),
                    )
                }
            }
        },
        actions = {
            // The conversation's own state first, then what to do with it:
            // star and pin show whether they are on, the rest are verbs.
            val mayFlag = account?.mayFlag != false
            val mayOrganize = account?.mayOrganize != false

            if (mayFlag)
                IconButton(onClick = { onAction(MailAction.Star(flagged = !isStarred)) }) {
                    Icon(
                        imageVector =
                            if (isStarred) Icons.Filled.Star else Icons.Outlined.StarOutline,
                        contentDescription =
                            stringResource(
                                if (isStarred) R.string.action_unstar else R.string.action_star
                            ),
                        tint =
                            if (isStarred) PlMailTheme.colors.accent
                            else PlMailTheme.colors.inkSoft,
                    )
                }
            isPinned
                ?.takeIf { mayFlag }
                ?.let { pinned ->
                    IconButton(onClick = { onAction(MailAction.Pin(pinned = !pinned)) }) {
                        Icon(
                            imageVector =
                                if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                            contentDescription =
                                stringResource(
                                    if (pinned) R.string.action_unpin else R.string.action_pin
                                ),
                            tint =
                                if (pinned) PlMailTheme.colors.accent
                                else PlMailTheme.colors.inkSoft,
                        )
                    }
                }
            if (mayOrganize)
                IconButton(onClick = { onAction(MailAction.Archive) }) {
                    Icon(
                        imageVector = Icons.Outlined.Archive,
                        contentDescription = stringResource(R.string.action_archive),
                    )
                }
            if (mayOrganize)
                IconButton(onClick = { onAction(MailAction.Trash) }) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = stringResource(R.string.action_trash),
                    )
                }
            if (mayOrganize)
                IconButton(onClick = onMove) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.DriveFileMove,
                        contentDescription = stringResource(R.string.move_to),
                    )
                }
            // Marking unread is the one entry a mailbox that is only sorted by
            // others leaves; one that is only read leaves none.
            if (mayFlag || mayOrganize)
                IconButton(onClick = { isMenuOpen = true }) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.more),
                    )
                }

            DropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
                // No "Star" here: it is the bar's first button, where it can show
                // whether the conversation already is one.
                // Marking unread rather than read: the reader has just marked
                // every message it showed as read, so "mark read" here is a
                // control that never does anything.
                if (mayFlag)
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_unread)) },
                        onClick = {
                            isMenuOpen = false
                            onAction(MailAction.MarkRead(seen = false))
                        },
                    )
                if (mayOrganize)
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_spam)) },
                        onClick = {
                            isMenuOpen = false
                            onAction(MailAction.MarkSpam)
                        },
                    )
                if (mayOrganize)
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.labels_apply)) },
                        onClick = {
                            isMenuOpen = false
                            onLabel()
                        },
                    )
                if (!mayOrganize) {
                    // Snoozing moves mail, so it goes with the rest.
                } else if (isSnoozed) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.unsnooze)) },
                        onClick = {
                            isMenuOpen = false
                            onAction(MailAction.Snooze(null))
                        },
                    )
                } else {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.snooze)) },
                        onClick = {
                            isMenuOpen = false
                            isSnoozeOpen = true
                        },
                    )
                }
            }

            SnoozeMenu(
                isOpen = isSnoozeOpen,
                onDismiss = { isSnoozeOpen = false },
                onChosen = { at -> onAction(MailAction.Snooze(at.toEpochMilli())) },
                onPickExact = { isPickingTime = true },
            )
        },
    )
}

@Composable
private fun Message(
    message: ReaderMessage,
    isDark: Boolean,
    palette: MessagePalette,
    busyAttachments: Set<String>,
    onToggle: () -> Unit,
    onShowImages: () -> Unit,
    onTrustImages: () -> Unit,
    onDistrustImages: () -> Unit,
    onToggleOriginal: () -> Unit,
    onDisplayed: () -> Unit,
    /** How long it is open before [onDisplayed]; null for never. */
    readAfterMillis: Long?,
    onOpenAttachment: (AttachmentEntity) -> Unit,
    onSaveAttachment: (AttachmentEntity) -> Unit,
    saveTargets: List<Integration>,
    onSaveTo: (AttachmentEntity, Integration) -> Unit,
    onShowSource: () -> Unit,
    onSenderContact: (() -> Unit)?,
    onEditDraft: () -> Unit,
    onDiscardDraft: () -> Unit,
    onRetryDecryption: () -> Unit,
    onSwipe: (next: Boolean) -> Unit,
    onReact: (String) -> Unit,
    /** Which of a shared mailbox's people wrote it (#255), as a sentence. */
    writtenBy: String? = null,
    translation: MessageTranslation? = null,
) {
    val context = LocalContext.current
    val body = message.body

    val profile = remember(body) { MessageColorProfile.of(body.orEmpty()) }
    val style = if (message.showOriginal) MessageRenderStyle.ORIGINAL else profile.styleFor(isDark)

    // Keyed on the message being expanded, so it fires when the body is
    // actually on screen rather than when the thread was loaded. Read-on-
    // prefetch would clear the unread badge on mail nobody has seen, and the
    // user cannot undo that because they no longer know what they missed.
    //
    // After as long as the person asked for (#257), counted while the message is
    // on screen: closing it or scrolling it away starts the count again.
    LaunchedEffect(message.email.uid, message.isExpanded, readAfterMillis) {
        if (message.isExpanded && readAfterMillis != null) {
            delay(readAfterMillis)
            onDisplayed()
        }
    }

    val spacing = PlMailTheme.spacing
    val colors = PlMailTheme.colors

    // #12: every recipient, one tap away. Per message and kept across
    // rotation; closed again for a message the user collapses and reopens
    // would be the same, so it is simply left as it was.
    var showsRecipients by rememberSaveable(message.email.uid) { mutableStateOf(false) }

    // A card, in both layouts, and it is the one place this app boxes something
    // the flat layout would otherwise leave on the page. The reason is not
    // decoration: a message body is sender-authored paper with a background of
    // its own, and running it to the screen edge means the sender's colour and
    // the app's chrome meet with nothing between them. That is what the black
    // band down the left was -- the dark style's own page colour showing through
    // the document's padding, against the app's surface, looking like a
    // rendering fault. Bounded and inset, the message reads as an object and the
    // seam has nowhere to appear.
    //
    // radii.control rather than radii.pane, because pane is zero in the flat
    // layout by design and this shape has to exist in both.
    val shape = RoundedCornerShape(PlMailTheme.radii.control)

    Column(
        modifier =
            Modifier.fillMaxWidth()
                .padding(horizontal = spacing.small, vertical = spacing.tiny)
                .background(colors.raised, shape)
                .border(spacing.hair, colors.line, shape)
                .clip(shape)
    ) {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .heightIn(min = spacing.touchTarget)
                    .padding(horizontal = spacing.medium, vertical = spacing.medium),
            horizontalArrangement = Arrangement.spacedBy(spacing.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val seed = message.email.fromAddress ?: message.email.fromName.orEmpty()

            SenderAvatar(
                seed = seed,
                label = avatarInitial(message.email.fromName, message.email.fromAddress),
                accountKey = message.email.accountKey,
                picture = message.email.senderPicture,
            )

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(spacing.small),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        // Blank counts as missing: a sender with an empty display
                        // name was drawn as a card with no sender at all.
                        text =
                            message.email.fromName?.takeIf { it.isNotBlank() }
                                ?: message.email.fromAddress.orEmpty(),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )

                    // A draft's card said nothing a sent message's did not
                    // (#248): the user's own name, a preview, the ⋮. The red
                    // word the web and the list use, beside the name it would
                    // otherwise be mistaken for having sent.
                    if (message.email.isDraft) {
                        Text(
                            text = stringResource(R.string.draft_label),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.danger,
                            maxLines = 1,
                        )
                    }
                }
                if (message.isExpanded && !message.recipients.isEmpty) {
                    RecipientSummary(
                        recipients = message.recipients,
                        isOpen = showsRecipients,
                        onToggle = { showsRecipients = !showsRecipients },
                    )
                }
                writtenBy
                    ?.takeIf { message.isExpanded || message.email.isDraft }
                    ?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkMuted,
                        )
                    }
                if (!message.isExpanded) {
                    Text(
                        // An encrypted message's preview is blank by design: its
                        // text is only inside the ciphertext. Saying so beats a
                        // line that looks like a message with nothing in it.
                        text =
                            if (message.email.needsDecryption && message.email.preview.isBlank()) {
                                stringResource(R.string.crypto_preview)
                            } else {
                                message.email.preview
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Text(
                text = (message.email.receivedAt ?: 0L).asListDate(),
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkMuted,
            )

            // Per message, not per conversation, for the same reason reply is:
            // a thread has several messages and "the source" of a conversation
            // is not a thing that exists. Only offered once a message is open,
            // because that is the one the user is looking at -- except on a
            // draft, whose edit and delete are the reason to reach for it, and
            // which nobody should have to expand first to find.
            val hasSource = message.isExpanded && message.email.blobId != null

            // The sender is offered on a draft too, whose sender is the
            // user; a contact for yourself is a thing people keep.
            if (hasSource || message.email.isDraft || onSenderContact != null) {
                MessageMenu(
                    onShowSource = onShowSource.takeIf { hasSource },
                    onSenderContact = onSenderContact,
                    draft =
                        if (message.email.isDraft) DraftActions(onEditDraft, onDiscardDraft)
                        else null,
                )
            }
        }

        // Edit and Delete on the card itself (#248), collapsed or open: they
        // are what a draft is opened for, and the ⋮ alone hid them behind a
        // menu nobody looks in on a message they wrote. Still in the ⋮ as well,
        // where somebody who learned them there will look.
        if (message.email.isDraft) {
            Row(
                modifier = Modifier.padding(horizontal = spacing.small),
                horizontalArrangement = Arrangement.spacedBy(spacing.tiny),
            ) {
                TextButton(onClick = onEditDraft) {
                    Text(stringResource(R.string.draft_card_edit))
                }
                TextButton(onClick = onDiscardDraft) {
                    Text(stringResource(R.string.draft_card_discard), color = colors.danger)
                }
            }
        }

        if (!message.isExpanded) return@Column

        if (showsRecipients) RecipientDetails(message)

        CryptoBanner(message = message, onRetry = onRetryDecryption)

        // An encrypted message that has not opened (yet) has nothing else to
        // show: the banner says why, and the empty-body sentences below would
        // describe the ciphertext's blank stand-in rather than the mail.
        if (body == null && message.encryption != null) return@Column

        if (body == null) {
            // Two different facts, and telling them apart is the whole point of
            // this branch. "Not downloaded" is a promise that something is
            // coming; a message that genuinely has no text is finished, and
            // saying the first about the second leaves the reader waiting for a
            // body that will never arrive. Before this, neither was said: an
            // empty body rendered as an empty card, which reads as a bug in the
            // app rather than as a fact about the mail.
            Text(
                text =
                    stringResource(
                        if (message.isBodyFetched) R.string.body_is_empty
                        else R.string.body_not_downloaded
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkMuted,
                modifier = Modifier.padding(horizontal = spacing.medium, vertical = spacing.small),
            )

            // Listed rather than returned past, because a message with no text
            // is very often a message that *is* its attachment -- a scan, an
            // invoice, a calendar file -- and the list is then the entire
            // content. An undownloaded message has no attachments to show
            // either way: they arrive with the body.
            Attachments(
                attachments = message.shownAttachments,
                busy = busyAttachments,
                onOpen = onOpenAttachment,
                onSave = onSaveAttachment,
                saveTargets = saveTargets,
                onSaveTo = onSaveTo,
            )

            return@Column
        }

        Row(modifier = Modifier.padding(horizontal = spacing.small)) {
            if (message.remoteImages == RemoteImages.BLOCKED && profile.hasImagery) {
                // Named rather than silent. A message with its pictures
                // suppressed and no explanation looks broken, and the reason
                // is one the user should get to weigh.
                TextButton(onClick = onShowImages) {
                    Text(stringResource(R.string.show_remote_images))
                }

                // Remembered for the sender, on the web's list too (#57).
                if (message.canTrustImages) {
                    TextButton(onClick = onTrustImages) {
                        Text(stringResource(R.string.always_show_remote_images))
                    }
                }
            }

            // Shown because the sender is on the list: say so, and offer the way
            // off it. Not for the web's "show every message's images" switch,
            // which is not this sender's to undo.
            if (
                message.remoteImages == RemoteImages.ALLOWED &&
                    message.imageTrust == ImageTrust.TRUSTED &&
                    profile.hasImagery
            ) {
                TextButton(onClick = onDistrustImages) {
                    Text(stringResource(R.string.stop_remote_images))
                }
            }

            // Offered wherever the rendering was transformed, per the product's
            // rule that a message may always be seen as it was sent.
            if (style.isTransformed || message.showOriginal) {
                TextButton(onClick = onToggleOriginal) {
                    Text(
                        stringResource(
                            if (message.showOriginal) R.string.show_adapted
                            else R.string.show_original
                        )
                    )
                }
            }
        }

        // A translation (#184), not for the user's own drafts and not for an
        // encrypted message, whose text the server does not hand a model.
        val offered = translation?.takeIf { !message.email.isDraft && message.encryption == null }
        val shown = offered?.answer?.takeIf { offered.isShowing }

        if (offered != null) {
            val translation = offered
            val target =
                languageName(
                    translation.language
                        ?: androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
                            .language
                )

            TranslationSwitch(
                showingTranslation = shown != null,
                sourceLabel = translation.answer?.fromLabel,
                targetLabel = target,
                onOriginal = translation.onOriginal,
                onTranslation = translation.onTranslate,
                modifier = Modifier.padding(horizontal = spacing.medium, vertical = spacing.tiny),
            )

            if (shown != null) {
                TranslationSheet(
                    answer = shown,
                    targetLabel = target,
                    onRetry = translation.onTranslate,
                    modifier =
                        Modifier.padding(horizontal = spacing.small, vertical = spacing.tiny),
                )

                Attachments(
                    attachments = message.shownAttachments,
                    busy = busyAttachments,
                    onOpen = onOpenAttachment,
                    onSave = onSaveAttachment,
                    saveTargets = saveTargets,
                    onSaveTo = onSaveTo,
                )

                MessageReactions(
                    chips = message.reactions,
                    canReact = message.canReact,
                    onReact = onReact,
                )

                return@Column
            }
        }

        // No horizontal padding, and that is deliberate: the document carries
        // its own 12px inset and the card carries the rest, so the message's
        // paper reaches the card's edge. Padding here would open a strip of card
        // colour between the two that the sender's own background stops short
        // of -- the band this card exists to remove.
        // A decrypted message's `cid:` images come out of memory, from inside
        // the encryption; nothing else in the reader resolves them yet.
        val inline = (message.encryption as? MessageEncryption.Opened)?.content?.inlineImages

        // Keyed on the body, so a message that is shorter in the other rendering
        // does not keep the note.
        var clipped by remember(body) { mutableStateOf(false) }

        MessageWebView(
            body = body,
            style = style,
            palette = palette,
            remoteImages = message.remoteImages,
            modifier = Modifier.fillMaxWidth(),
            inlineImage = { cid -> inline?.get(cid)?.let { InlineImage(it.bytes, it.type) } },
            onLink = context::openLink,
            onSwipe = onSwipe,
            onClipped = { clipped = it },
        )

        // Right where the text stops, which is where the reader notices it
        // stopping. The source holds the whole message.
        if (clipped) {
            Text(
                text = stringResource(R.string.body_is_clipped),
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkMuted,
                modifier = Modifier.padding(horizontal = spacing.medium, vertical = spacing.small),
            )

            if (message.email.blobId != null) {
                TextButton(
                    onClick = onShowSource,
                    modifier = Modifier.padding(horizontal = spacing.small),
                ) {
                    Text(stringResource(R.string.source_show))
                }
            }
        }

        // Under the body, which is where the eye arrives after reading: an
        // attachment list above the message competes with the message for the
        // first look, and the message is what was opened. It is the last thing
        // in the card now that the reply links are gone -- they said exactly
        // what the pinned bar under them already says, and two rows of the same
        // two verbs a thumb apart is a choice the reader was being asked to
        // make between identical options.
        Attachments(
            attachments = message.shownAttachments,
            busy = busyAttachments,
            onOpen = onOpenAttachment,
            onSave = onSaveAttachment,
            saveTargets = saveTargets,
            onSaveTo = onSaveTo,
        )

        // Last, under the files, as Gmail and the web draw them (#237).
        MessageReactions(chips = message.reactions, canReact = message.canReact, onReact = onReact)
    }
}

/** What a draft in the conversation offers, beside the source every message has. */
private class DraftActions(val onEdit: () -> Unit, val onDiscard: () -> Unit)

/**
 * The per-message overflow: the source, and for a draft, editing or deleting it.
 *
 * Delete asks nothing first. It goes to Trash, as the composer's discard does, and is taken back
 * out from there; a confirmation in front of a reversible move is a second tap on every abandoned
 * reply.
 */
@Composable
private fun MessageMenu(
    onShowSource: (() -> Unit)?,
    draft: DraftActions?,
    onSenderContact: (() -> Unit)? = null,
) {
    var isOpen by remember { mutableStateOf(false) }

    Box {
        IconButton(onClick = { isOpen = true }) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.message_more),
            )
        }

        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            draft?.let { actions ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.draft_edit)) },
                    onClick = {
                        isOpen = false
                        actions.onEdit()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.draft_discard)) },
                    onClick = {
                        isOpen = false
                        actions.onDiscard()
                    },
                )
            }

            onSenderContact?.let { open ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.sender_contact)) },
                    onClick = {
                        isOpen = false
                        open()
                    },
                )
            }

            onShowSource?.let { show ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.source_show)) },
                    onClick = {
                        isOpen = false
                        show()
                    },
                )
            }
        }
    }
}

/**
 * Hands a downloaded file to whatever the user has installed for it.
 *
 * A `content://` URI from the app's own FileProvider, never a `file://` one: since Android 7 the
 * latter is a `FileUriExposedException` rather than a permission failure, so there is no version of
 * this that "mostly works". The grant travels on the intent and expires with it.
 *
 * A chooser rather than the default handler, deliberately. Attachments are frequently the one thing
 * in this product that leaves the user's own server, and silently launching whichever app claimed
 * `application/pdf` first is the moment to give them the choice.
 */
private fun Context.openExternally(openable: OpenableFile) {
    val uri = FileProvider.getUriForFile(this, "$packageName.blobs", openable.file)

    val view =
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, openable.type)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

    val chooser =
        Intent.createChooser(view, getString(R.string.attachment_open_with)).apply {
            // The chooser is started from a non-Activity context here, and
            // without this it is a "Calling startActivity() from outside of an
            // Activity context" crash rather than a chooser.
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    // A device with nothing installed for the type is a real outcome -- a
    // `.eml` or a `.ics` on a stripped-down phone -- and it must not take the
    // app down. The chooser itself reports "no apps can perform this action".
    runCatching { startActivity(chooser) }
}

/**
 * Shares the message source as text.
 *
 * `EXTRA_TEXT` rather than a file, because the only sensible destinations are a note, a chat or a
 * bug report, and every one of those wants text it can quote. A `.eml` attachment would arrive as
 * something the recipient has to open in a mail client to read.
 */
private fun Context.shareText(title: String, text: String) {
    val send =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, text)
        }

    runCatching {
        startActivity(
            Intent.createChooser(send, title).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        )
    }
}

/** What the save picker suggests for a part that arrived with no filename. */
private const val DEFAULT_SAVE_NAME = "attachment"

/**
 * Opens a link the user tapped in a message.
 *
 * The scheme has already been filtered to one worth leaving the app for — see [linkToOpen], which
 * is where the reasoning about untrusted content lives. What is left here is the launch, and two
 * details that are easy to get wrong.
 *
 * **No chooser**, unlike an attachment. An attachment leaving the user's own server is a moment to
 * offer the choice; a web link is not, and a chooser on every tap is the kind of friction people
 * route around by stopping using the app. The system's default handler is the browser the user
 * already chose.
 *
 * **`NEW_TASK`, because this may be reached from a non-Activity context**, and without it the
 * launch is a "calling startActivity() from outside of an Activity context" crash rather than a
 * browser. And a device with nothing registered for the scheme is a real outcome — a phone with no
 * browser, a `tel:` on a tablet — so the failure is caught and reported rather than allowed to take
 * the reader down over a link.
 */
private fun Context.openLink(url: Uri) {
    val view = Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    try {
        startActivity(view)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, getString(R.string.link_no_handler), Toast.LENGTH_SHORT).show()
    }
}

/**
 * "to Anna, Ben +3" under the sender of an open message (#12), and the way to the full list.
 *
 * Names only, as many as fit on the line; the count says how many more there are, so a mail sent to
 * forty people does not read as one sent to two.
 */
@Composable
private fun RecipientSummary(recipients: Recipients, isOpen: Boolean, onToggle: () -> Unit) {
    val names = recipients.all.map { it.display }
    val shown = names.take(SUMMARY_NAMES)
    val more = names.size - shown.size
    val text =
        stringResource(R.string.reader_to_summary, shown.joinToString(", ")) +
            if (more > 0) " " + stringResource(R.string.reader_more_recipients, more) else ""
    val action =
        stringResource(
            if (isOpen) R.string.reader_hide_recipients else R.string.reader_show_recipients
        )

    Row(
        modifier =
            Modifier.clickable(onClickLabel = action, role = Role.Button, onClick = onToggle),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = PlMailTheme.colors.inkMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(
            imageVector = if (isOpen) Icons.Filled.ArrowDropUp else Icons.Filled.ArrowDropDown,
            contentDescription = null,
            tint = PlMailTheme.colors.inkMuted,
        )
    }
}

/** From, To, Cc and Bcc in full, name and address, one line per person. */
@Composable
private fun RecipientDetails(message: ReaderMessage) {
    val spacing = PlMailTheme.spacing
    val from =
        listOfNotNull(
            message.email.fromAddress?.let {
                EmailAddress(message.email.fromName, it)
            }
        )

    Column(
        modifier =
            Modifier.fillMaxWidth()
                .padding(start = spacing.medium, end = spacing.medium, bottom = spacing.small),
        verticalArrangement = Arrangement.spacedBy(spacing.tiny),
    ) {
        RecipientLine(stringResource(R.string.reader_from), from)
        RecipientLine(stringResource(R.string.reader_to), message.recipients.to)
        RecipientLine(stringResource(R.string.reader_cc), message.recipients.cc)
        RecipientLine(stringResource(R.string.reader_bcc), message.recipients.bcc)
    }
}

@Composable
private fun RecipientLine(header: String, people: List<EmailAddress>) {
    if (people.isEmpty()) return

    Row(horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.small)) {
        Text(
            text = header,
            style = MaterialTheme.typography.bodySmall,
            color = PlMailTheme.colors.inkMuted,
            modifier = Modifier.widthIn(min = PlMailTheme.spacing.touchTarget),
        )
        // Selectable, so an address can be copied out of the reader.
        SelectionContainer {
            Column {
                people.forEach { person ->
                    Text(
                        text =
                            if (person.name.isNullOrBlank()) person.email.orEmpty()
                            else "${person.name} <${person.email.orEmpty()}>",
                        style = MaterialTheme.typography.bodySmall,
                        color = PlMailTheme.colors.inkSoft,
                    )
                }
            }
        }
    }
}

/** How many names the one-line summary spells out before it counts the rest. */
private const val SUMMARY_NAMES = 3
