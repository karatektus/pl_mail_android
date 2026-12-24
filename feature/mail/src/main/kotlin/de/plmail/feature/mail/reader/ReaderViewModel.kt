package de.plmail.feature.mail.reader

import android.content.Context
import android.net.Uri
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import de.plmail.core.data.ActionOutcome
import de.plmail.core.data.ActionTarget
import de.plmail.core.data.AiService
import de.plmail.core.data.BlobStore
import de.plmail.core.data.ComposeRepository
import de.plmail.core.data.ConversationOrderRepository
import de.plmail.core.data.ConversationTeam
import de.plmail.core.data.DecryptedContent
import de.plmail.core.data.DecryptedFiles
import de.plmail.core.data.DecryptedHtml
import de.plmail.core.data.DecryptionProblem
import de.plmail.core.data.DecryptionResult
import de.plmail.core.data.ImageTrust
import de.plmail.core.data.IntegrationSave
import de.plmail.core.data.IntegrationsRepository
import de.plmail.core.data.LabelRepository
import de.plmail.core.data.MailAction
import de.plmail.core.data.MailActions
import de.plmail.core.data.MailRepository
import de.plmail.core.data.MessageDecryptor
import de.plmail.core.data.MessageLoader
import de.plmail.core.data.ReactOutcome
import de.plmail.core.data.ReactionChips
import de.plmail.core.data.Reactions
import de.plmail.core.data.RemoteImagesRepository
import de.plmail.core.data.ServerPreferencesRepository
import de.plmail.core.data.UnreactOutcome
import de.plmail.core.data.messagesShown
import de.plmail.core.data.toEmailAddresses
import de.plmail.core.database.AttachmentEntity
import de.plmail.core.database.EmailEntity
import de.plmail.core.database.StoreKey
import de.plmail.crypto.EncryptedMessages
import de.plmail.jmap.mail.EmailAddress
import de.plmail.jmap.mail.ReactionChip
import de.plmail.jmap.mail.ThreadPresence
import de.plmail.jmap.methods.Integration
import de.plmail.jmap.protocol.EmailId
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where decrypting one end-to-end encrypted message stands. */
sealed interface MessageEncryption {
    data object Decrypting : MessageEncryption

    data class Opened(val content: DecryptedContent) : MessageEncryption

    data class Failed(val problem: DecryptionProblem) : MessageEncryption
}

/**
 * The reader's own uids for the parts of a decrypted message, so they can be told from cached ones.
 */
internal object DecryptedParts {
    private const val PREFIX = "decrypted:"

    fun uid(emailUid: String, index: Int): String = "$PREFIX$index:$emailUid"

    /** The message and part index a [uid] names, or null for an ordinary attachment. */
    fun parse(uid: String): Pair<String, Int>? {
        if (!uid.startsWith(PREFIX)) return null
        val rest = uid.removePrefix(PREFIX)
        val index = rest.substringBefore(':').toIntOrNull() ?: return null

        return rest.substringAfter(':') to index
    }
}

/** A message's recipients, per header, in the order the header lists them. */
data class Recipients(
    val to: List<EmailAddress> = emptyList(),
    val cc: List<EmailAddress> = emptyList(),
    val bcc: List<EmailAddress> = emptyList(),
) {
    val all: List<EmailAddress>
        get() = to + cc + bcc

    val isEmpty: Boolean
        get() = all.isEmpty()
}

/** One message as the reader shows it. */
data class ReaderMessage(
    val email: EmailEntity,
    val html: String?,
    val text: String?,
    val isExpanded: Boolean,
    /**
     * Whether this message stays out of a fold (#138): it was unread when the conversation opened.
     * Decided once, like [isExpanded], because reading it marks it read.
     */
    val keptInView: Boolean = false,
    /** Files this message carries. Inline parts are excluded — they are in the body. */
    val attachments: List<AttachmentEntity> = emptyList(),
    /** Per message: a plain reply and the marketing mail it quotes need different treatment. */
    val remoteImages: RemoteImages = RemoteImages.BLOCKED,
    /**
     * Where the sender stands on the user's list of senders whose images load (#57): a trusted
     * sender's message opens with its pictures, and offers to stop.
     */
    val imageTrust: ImageTrust = ImageTrust.ASK,
    /** Whether the server keeps that list, so "Always from this sender" can be offered (#57). */
    val canTrustImages: Boolean = false,
    /** Set when the user has asked to see a transformed message as it was sent. */
    val showOriginal: Boolean = false,
    /**
     * Where decrypting this message stands, for an end-to-end encrypted one (#9); null for any
     * other. The decrypted content lives here, in memory, and nowhere else.
     */
    val encryption: MessageEncryption? = null,
    /**
     * Who else it went to (#12): To, Cc and — on the user's own mail, the only kind that carries it
     * — Bcc.
     *
     * Cc from the body row where there is one, because a list page never asks for it and the next
     * sync writes the message row without it; the reader's fetch stores it beside the body.
     */
    val recipients: Recipients = Recipients(),
    /** The emoji under this message (#237), drawn as chips; empty without any. */
    val reactions: List<ReactionChip> = emptyList(),
    /** Whom Reply all copies in, by the server; null where it has not said. */
    val replyAllCc: List<EmailAddress>? = null,
) {
    /** Whether to offer reacting: the server's answer, with no rule of the app's added (#237). */
    val canReact: Boolean
        get() = email.canReact

    /**
     * The document to render, or null when there is nothing to render.
     *
     * Blank counts as nothing. A body of `""` is a real stored value — it is how the cache records
     * "asked, and this message genuinely has none" — and passing it through produced `<pre></pre>`,
     * which is a perfectly valid document that paints an empty card. Expanded, such a message
     * looked exactly like a rendering fault, and it was one of the things that made a cache bug
     * read as a broken WebView. Null here, and [isBodyFetched] tells the screen which sentence to
     * put in its place.
     */
    val body: String?
        get() =
            when {
                // Decrypted HTML is sanitised on the way in (DecryptedHtml) and
                // plain text escaped, because no server has seen either.
                encryption is MessageEncryption.Opened -> encryption.content.html
                email.needsDecryption -> null
                // Plain text escaped here too: it is text, not markup. Wrapped
                // as it was, a `<` in it started a tag, so a security alert
                // quoting `<script>` or `<!--` from a log lost everything after
                // it on screen.
                else ->
                    html?.takeIf { it.isNotBlank() }
                        ?: text?.takeIf { it.isNotBlank() }?.let(DecryptedHtml::fromText)
            }

    /**
     * The files to list under the body: the server's, or — for a decrypted message — the parts
     * inside the encryption, as rows the attachment list already knows how to draw. Their uids are
     * the reader's own ([DecryptedParts]) and never reach the cache.
     */
    val shownAttachments: List<AttachmentEntity>
        get() =
            (encryption as? MessageEncryption.Opened)?.content?.attachments?.mapIndexed {
                index,
                part ->
                AttachmentEntity(
                    uid = DecryptedParts.uid(email.uid, index),
                    emailUid = email.uid,
                    accountKey = email.accountKey,
                    partId = index.toString(),
                    blobId = "",
                    name = part.name,
                    type = part.type,
                    size = part.bytes.size.toLong(),
                )
            } ?: attachments

    /**
     * Whether a body was ever fetched for this message, as opposed to one that was and is empty.
     *
     * The two are different sentences on screen and the distinction only survives here: an
     * unfetched message has no row in `email_bodies` at all, so both fields are null, while a
     * fetched-and-empty one has a row holding the empty string.
     */
    val isBodyFetched: Boolean
        get() = html != null || text != null

    /**
     * Whether a reply-all would reach anyone a plain reply would not: the server's answer (#242),
     * which knows which of these addresses are the user's own.
     *
     * Without one — an older server, or a message not downloaded yet — counted from the stored
     * recipients. The user's own address is among them, which is why one is not enough.
     */
    val canReplyAll: Boolean
        get() =
            replyAllCc?.isNotEmpty()
                ?: ((email.toJson?.count { it == '@' } ?: 0) +
                    (email.ccJson?.count { it == '@' } ?: 0) > 1)
}

data class ReaderUiState(
    val subject: String? = null,
    val messages: List<ReaderMessage> = emptyList(),
    /**
     * How many more emails the conversation has than the one shown (#106), where it was opened from
     * a list of single emails; 0 when the whole conversation is shown.
     */
    val hiddenCount: Int = 0,
    /**
     * How many messages of the conversation a summary would read (#250): all of them but drafts and
     * reactions, which the server leaves out of the transcript and of its minimum.
     */
    val summarisableCount: Int = 0,
    /** The folds of a long conversation the user has opened, by [foldKey] (#138). */
    val openFolds: Set<String> = emptySet(),
    val isLoading: Boolean = true,
    /**
     * When this conversation is sleeping until, or null.
     *
     * Read so the reader offers the opposite verb: "snooze" on something already put away replaces
     * a time the user cannot see with another one, which is a control whose effect is invisible.
     */
    val snoozedUntil: Long? = null,
    /**
     * Attachments currently being fetched, by row uid.
     *
     * Per attachment rather than one screen-wide flag: a message can carry several, they download
     * independently, and a single spinner over the whole list cannot say which one the user is
     * waiting for.
     */
    val busyAttachments: Set<String> = emptySet(),
    /** The message source view, when it is open. */
    val source: MessageSource? = null,
    /**
     * The last thing that went wrong, for a snackbar, and null once shown.
     *
     * A download that fails silently is the worst outcome here: the row stops spinning and nothing
     * opens, which reads as a tap that did not register.
     */
    val failure: ReaderFailure? = null,
    /**
     * Where an attachment can be saved besides the phone (#24): the connections the web's "Save
     * to…" offers. Empty on a server without them.
     */
    val saveTargets: List<Integration> = emptyList(),
    /** The last save to a connection that landed, for a snackbar, and null once shown. */
    val savedTo: SavedNotice? = null,
    /** The reaction just sent, for the snackbar with its Undo (#240), and null once shown. */
    val reactionSent: ReactionNotice? = null,
    /** How taking it back went, for a snackbar, and null once shown. */
    val reactionUndo: ReactionUndoNotice? = null,
    /**
     * The message the reader starts at: the first one that was unread when the conversation was
     * first drawn, or null to start at the top (#58).
     *
     * Decided once, on the first rebuild that has messages, and carried after that. Reading marks
     * the message read, and a start recomputed from the next rebuild would move the list on to the
     * next unread one while the user is reading this one.
     */
    val firstUnread: String? = null,
)

/** An attachment saved to the connection named [name]; [id] as [ReaderFailure.id]. */
data class SavedNotice(val id: Long, val name: String)

/**
 * A reaction that was sent (#240): [reactionId] takes it back for [undoWindowMs], and is null when
 * the server offers no Undo.
 */
data class ReactionNotice(
    val id: Long,
    val emailUid: String,
    val reactionId: EmailId?,
    val undoWindowMs: Long,
)

data class ReactionUndoNotice(val id: Long, val outcome: UnreactOutcome)

/** One message's RFC822 source, as the sheet shows it. */
data class MessageSource(
    val emailUid: String,
    val title: String,
    /** Null while it is still being fetched. */
    val text: String? = null,
)

/**
 * Something that failed, with an id so the same failure is not announced twice.
 *
 * [detail] is the exception's own message rather than a translated sentence, deliberately: this
 * audience runs the server, and "connection refused" or "404" is the diagnosis. It is shown *after*
 * a translated sentence naming what was being attempted, never on its own.
 */
data class ReaderFailure(val id: Long, val what: FailedAt, val detail: String?)

enum class FailedAt {
    DOWNLOAD,
    SAVE,
    SOURCE,
    DISCARD,
    IMAGE_TRUST,
    INTEGRATION_SAVE,
    /** A reaction the server refused or never got (#237). */
    REACT,
    /** A reaction from the "More" field that was not one emoji (#237). */
    REACT_NOT_EMOJI,
    /** The server would not give the conversation to that person (#255). */
    ASSIGN,
}

private data class OpenedThread(val accountKey: String, val threadId: String)

/** Long enough to outlive a rotation, short enough not to observe a reader nobody is looking at. */
private const val MILLIS = 1_000L
const val STOP_TIMEOUT_MILLIS = 5_000L

/**
 * One conversation, opened.
 *
 * The unread messages and the newest are expanded and the rest are collapsed, because a thread of
 * thirty is a wall of quoted text otherwise, and what arrived since the last visit is the reason it
 * was opened (#58).
 */
@HiltViewModel
class ReaderViewModel
@Inject
constructor(
    private val mail: MailRepository,
    private val actions: MailActions,
    private val loader: MessageLoader,
    private val blobs: BlobStore,
    private val decryptor: MessageDecryptor,
    private val decryptedFiles: DecryptedFiles,
    private val compose: ComposeRepository,
    private val remoteImageChoices: RemoteImagesRepository,
    private val integrations: IntegrationsRepository,
    private val reactions: Reactions,
    private val team: ConversationTeam,
    serverPreferences: ServerPreferencesRepository,
    conversationOrder: ConversationOrderRepository,
    ai: AiService,
    labels: LabelRepository,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {

    private val _state = MutableStateFlow(ReaderUiState())
    val state: StateFlow<ReaderUiState> = _state.asStateFlow()

    /**
     * How long a message is open before it counts as read (#257), or null for never — and until the
     * setting has been read, so a message is not marked on the way to finding out it should not be.
     */
    val readAfterMillis: StateFlow<Long?> =
        serverPreferences.prefs
            .map { it.markReadAfter?.times(MILLIS) }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = null,
            )

    /**
     * Whether the conversation is drawn newest first (#192), or null until the preference has been
     * read. Beside [state] rather than in it, because opening a conversation starts [state] afresh
     * and this is not the conversation's.
     */
    val newestFirst: StateFlow<Boolean?> =
        conversationOrder.newestFirst.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = null,
        )

    /** Summaries and translations (#184), kept apart from [state], which rebuilds. */
    private val readerAi = ReaderAi(ai, viewModelScope)
    val ai: StateFlow<ReaderAiState> = readerAi.state

    /** The person's default reply, set on the web or under Settings (#242). */
    val replyAllFirst: StateFlow<Boolean> =
        serverPreferences.prefs
            .map { it.replyAllByDefault }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), false)

    init {
        viewModelScope.launch {
            val targets = integrations.targets().filter { it.canUpload }
            _state.update { it.copy(saveTargets = targets) }
        }
    }

    /**
     * Files ready to hand to another app, as events rather than state.
     *
     * A download that finishes has to *open* something, which is a one-off, and holding it in the
     * UI state would reopen the file on every rotation until something cleared it.
     */
    private val _open = MutableSharedFlow<OpenableFile>(extraBufferCapacity = 4)
    val open: SharedFlow<OpenableFile> = _open.asSharedFlow()

    /** Which conversation is open, as the key the cache files it under. */
    private val opened = MutableStateFlow<OpenedThread?>(null)

    /** Whether the conversation was opened from Trash, which shows its thrown-away messages. */
    private var fromBin = false

    /**
     * Decrypted messages and decryptions under way, by message uid (#9).
     *
     * Held here, for the life of the reader, and never written down: the documented rule for
     * clients is that decrypted text does not go to disk unencrypted. Reopening the conversation
     * decrypts again, from the ciphertext the blob cache does keep.
     */
    private val encryptions = mutableMapOf<String, MessageEncryption>()

    /**
     * The heading's facts, live — see [ReaderHeaderState] for why this is not part of [state].
     *
     * Three sources because the heading says three kinds of thing: the thread row knows the star,
     * the snooze and which labels it wears; the label list turns those keys into names and colours;
     * and the account list says whether naming the account would tell anybody anything.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val header: StateFlow<ReaderHeaderState> =
        opened
            .flatMapLatest { target ->
                if (target == null) flowOf(ReaderHeaderState())
                else
                    combine(
                        mail.observeThread(StoreKey.objectKey(target.accountKey, target.threadId)),
                        labels.observeLabels(),
                        mail.observeAccounts(),
                    ) { thread, known, accounts ->
                        val carried =
                            thread
                                ?.labelKeys
                                .orEmpty()
                                .split(",")
                                .filter { it.isNotBlank() }
                                .toSet()

                        ReaderHeaderState(
                            isStarred = thread?.isFlagged == true,
                            isPinned = thread?.isPinned == true,
                            labels = known.filter { it.key in carried && !it.isSystem },
                            snoozedUntil = thread?.snoozedUntil,
                            assignment =
                                accounts
                                    .firstOrNull { it.uid == target.accountKey }
                                    ?.let { assignmentOf(it, thread?.assigneeId) },
                            messageCount = thread?.messagesShown(fromBin) ?: 0,
                            accountName =
                                accounts
                                    .takeIf { it.size > 1 }
                                    ?.firstOrNull { it.uid == target.accountKey }
                                    ?.name,
                        )
                    }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = ReaderHeaderState(),
            )

    /** Who else is here and who wrote what, in a shared mailbox (#255). */
    private val _working = MutableStateFlow(WorkingTogether())
    val working: StateFlow<WorkingTogether> = _working.asStateFlow()

    /**
     * Says that this person is reading, and learns who else is, until cancelled. The screen runs it
     * while it is in front: a conversation left open in a pocket is being read by nobody.
     */
    suspend fun beHere(accountKey: String, threadId: String) = coroutineScope {
        launch {
            state
                .map { state ->
                    state.messages
                        .map { it.email }
                        .filter { it.accountKey == accountKey && it.threadId == threadId }
                        .map { it.emailId }
                }
                .distinctUntilChanged()
                .collect { ids ->
                    val writers = team.writers(accountKey, ids)
                    if (writers.isNotEmpty()) _working.update { it.copy(writers = writers) }
                }
        }

        try {
            team.hold(accountKey, threadId, ThreadPresence.READING) { others ->
                _working.update { it.copy(others = others) }
            }
        } finally {
            // Nobody is known to be here once nothing asks.
            _working.update { it.copy(others = emptyList()) }
        }
    }

    /** Gives the open conversation to [personId], or to nobody. */
    fun assign(personId: String?) {
        val thread = opened.value ?: return

        viewModelScope.launch {
            try {
                team.assign(thread.accountKey, thread.threadId, personId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (refused: Exception) {
                announce(FailedAt.ASSIGN, refused)
            }
        }
    }

    fun open(
        accountKey: String,
        threadId: String,
        subject: String?,
        fromBin: Boolean = false,
        emailId: String? = null,
    ) {
        _state.update { ReaderUiState(subject = subject, isLoading = true) }
        _working.value = WorkingTogether()
        this.fromBin = fromBin
        this.onlyEmail = emailId
        opened.value = OpenedThread(accountKey, threadId)

        viewModelScope.launch {
            // What is cached, drawn first: a conversation opened twice must not
            // wait on the network to show what is already on disk.
            show(accountKey, threadId, subject)

            // What the server's AI offers here (#184), and a summary it already
            // has. After the cached draw, so the count is the conversation's.
            readerAi.open(
                accountKey,
                threadId,
                _state.value.summarisableCount,
            )

            // A failure here is not fatal -- the cached half is still readable
            // and the reader says which messages have no body. It is logged
            // rather than swallowed, though: a thread that silently never
            // downloads is indistinguishable from one the server has nothing
            // for, and that is exactly the diagnosis a self-hosting user has to
            // be able to make.
            runCatching { loader.loadBodies(accountKey, threadId) }
                .onFailure { Log.w(TAG, "Could not download bodies for thread $threadId", it) }

            show(accountKey, threadId, subject)
        }
    }

    /**
     * Rebuilds the visible thread from the cache, keeping what the user has done to it.
     *
     * The carry-forward is the point. This runs a second time once bodies arrive, and rebuilding
     * from scratch would collapse the message they had just expanded and re-block the pictures they
     * had just allowed — at an unpredictable moment, because it depends on the network.
     */
    /** The one email to show (#106), until the user asks for the whole conversation. */
    private var onlyEmail: String? = null

    /** From one email to its whole conversation (#106). */
    fun showWholeConversation() {
        val thread = opened.value ?: return
        onlyEmail = null

        viewModelScope.launch {
            show(thread.accountKey, thread.threadId, _state.value.subject)
        }
    }

    private suspend fun show(accountKey: String, threadId: String, subject: String?) {
        // A Gmail reaction is drawn as a chip under the email it reacts to
        // (#237), not as a message of its own with an emoji for its text. The
        // server names that email only when it is in this conversation, so
        // nothing hidden here is left without a place to show.
        val all =
            mail.messagesInThread(accountKey, threadId, fromBin).filter { it.reactionTo == null }
        // The one email, where there is one to show; the conversation where it is gone.
        val emails =
            onlyEmail?.let { only -> all.filter { it.emailId == only } }?.takeIf { it.isNotEmpty() }
                ?: all
        val thread = mail.thread(accountKey, threadId)
        val newest = emails.maxByOrNull { it.receivedAt ?: Long.MIN_VALUE }
        val existing = _state.value.messages.associateBy { it.email.uid }
        // The user's list of senders whose images load, as last read (#57).
        val imageChoices = remoteImageChoices.current()

        val messages =
            emails
                .sortedBy { email -> email.receivedAt ?: Long.MIN_VALUE }
                .map { email ->
                    val body = mail.body(email.uid)
                    val previous = existing[email.uid]

                    ReaderMessage(
                        email = email,
                        html = body?.htmlBody,
                        text = body?.textBody,
                        isExpanded = startsExpanded(email, newest?.uid, previous?.isExpanded),
                        keptInView = previous?.keptInView ?: !email.isSeen,
                        attachments = mail.attachments(email.uid),
                        // A trusted sender's pictures load from the start (#57);
                        // a choice made in this reader stands until it closes.
                        imageTrust = imageChoices.trustFor(email.fromAddress),
                        canTrustImages = imageChoices.isAvailable && email.fromAddress != null,
                        remoteImages =
                            previous?.remoteImages
                                ?: if (imageChoices.trustFor(email.fromAddress) != ImageTrust.ASK) {
                                    RemoteImages.ALLOWED
                                } else {
                                    RemoteImages.BLOCKED
                                },
                        showOriginal = previous?.showOriginal ?: false,
                        encryption =
                            if (needsOpening(email, body?.htmlBody, body?.textBody)) {
                                encryptions[email.uid] ?: MessageEncryption.Decrypting
                            } else {
                                null
                            },
                        recipients =
                            Recipients(
                                to = email.toJson.toEmailAddresses(),
                                cc =
                                    body?.ccJson.toEmailAddresses().ifEmpty {
                                        email.ccJson.toEmailAddresses()
                                    },
                                bcc = email.bccJson.toEmailAddresses(),
                            ),
                        reactions = ReactionChips.decode(email.reactionsJson),
                        replyAllCc = body?.replyAllCcJson?.toEmailAddresses(),
                    )
                }

        // Another conversation was opened while this one was being read from
        // disk or downloaded. The load is left to finish -- its bodies land in
        // the cache, and cancelling would throw away a download the user may
        // come straight back to -- but it must not draw: the reader would
        // otherwise switch back to the conversation the user just left.
        if (opened.value != OpenedThread(accountKey, threadId)) return

        _state.update { current ->
            ReaderUiState(
                // The caller's subject where there is one, the conversation's
                // own otherwise. A list row already knows it and passes it, so
                // the title is right on the first frame before anything is read
                // from disk — but a notification tap has only two ids, and
                // without this fallback it opened a perfectly good conversation
                // under the heading "(no subject)". The opening message's, not
                // the newest, matching how the list titles a thread: a reply
                // prefixed "Re:" must not rename the conversation.
                subject =
                    protectedSubject(messages)
                        ?: subject?.takeIf { it.isNotBlank() }
                        ?: messages.firstOrNull()?.email?.subject,
                messages = messages,
                hiddenCount = all.size - emails.size,
                summarisableCount = summarisable(all),
                isLoading = false,
                snoozedUntil = thread?.snoozedUntil,
                // Carried across the rebuild for the same reason expansion is.
                // This runs again when bodies arrive, at a moment nobody can
                // predict, and dropping them would stop an attachment's spinner
                // and close the source sheet the user is reading.
                busyAttachments = current.busyAttachments,
                source = current.source,
                failure = current.failure,
                // Decided by the first rebuild with something to show: a
                // conversation opened from a notification may have nothing
                // cached, and its first rebuild is the one after the download.
                firstUnread = startAt(current.messages, messages, current.firstUnread),
                // The folds the user has opened stay open across a rebuild,
                // which happens again once bodies arrive.
                openFolds = current.openFolds,
            )
        }

        messages.filter { it.isExpanded }.forEach(::decryptIfNeeded)
    }

    /**
     * The subject a sender protected inside the encryption (RFC 9788), when the conversation's own
     * is only the placeholder an encrypting client puts outside — `...`, `[...]`, `Encrypted
     * Message` — as the web app replaces it.
     */
    private fun protectedSubject(messages: List<ReaderMessage>): String? {
        val outer = messages.firstOrNull()?.email?.subject
        if (!EncryptedMessages.isPlaceholderSubject(outer)) return null

        return messages.firstNotNullOfOrNull {
            (it.encryption as? MessageEncryption.Opened)?.content?.subject
        }
    }

    /**
     * Decrypts [email] once, in the background, if it is end-to-end encrypted.
     *
     * Only when the message is opened, like marking it read: decrypting a whole conversation on the
     * way in would download every message's source for the ones nobody expands.
     */
    private fun decryptIfNeeded(message: ReaderMessage) {
        val email = message.email
        if (!needsOpening(email, message.html, message.text)) return
        if (encryptions[email.uid] != null && encryptions[email.uid] !is MessageEncryption.Failed)
            return

        encryptions[email.uid] = MessageEncryption.Decrypting
        updateEncryption(email.uid)

        viewModelScope.launch {
            val result =
                when (val outcome = decryptor.open(email)) {
                    is DecryptionResult.Opened -> MessageEncryption.Opened(outcome.content)
                    is DecryptionResult.Failed -> MessageEncryption.Failed(outcome.problem)
                }

            encryptions[email.uid] = result
            updateEncryption(email.uid)
        }
    }

    /** Tries a message that would not open again — after unlocking the keys, or reconnecting. */
    fun retryDecryption(uid: String) {
        val message = _state.value.messages.firstOrNull { it.email.uid == uid } ?: return
        encryptions.remove(uid)
        decryptIfNeeded(message)
    }

    private fun updateEncryption(uid: String) {
        _state.update { current ->
            val messages =
                current.messages.map {
                    if (it.email.uid == uid) it.copy(encryption = encryptions[uid]) else it
                }

            current.copy(
                messages = messages,
                subject = protectedSubject(messages) ?: current.subject,
            )
        }
    }

    override fun onCleared() {
        // The one place decrypted bytes reach the disk is a file handed to
        // another app to open; it goes when the reader that made it does.
        decryptedFiles.clear()
        encryptions.clear()
    }

    /**
     * Downloads an attachment and asks the screen to open it.
     *
     * The download is on the ViewModel's scope rather than the composable's, so backing out of the
     * reader by accident does not throw away a fifteen-megabyte transfer that was nearly done — and
     * so a rotation mid-download is not a restart.
     */
    fun openAttachment(attachment: AttachmentEntity) {
        fetch(attachment, FailedAt.DOWNLOAD) { file ->
            val type =
                openableType(attachment.type, attachment.name ?: file.name) {
                    MimeTypeMap.getSingleton().getMimeTypeFromExtension(it)
                }

            _open.tryEmit(OpenableFile(file = file, type = type))
        }
    }

    /**
     * Downloads if needed, then copies into wherever the user pointed the system file picker.
     *
     * A copy rather than a move: the cached file stays, so opening the attachment again after
     * saving it does not go back to the server. The picker's own Uri is written through the content
     * resolver because the destination is very often a provider — Drive, a USB stick, a NAS mount —
     * rather than a path this process could open.
     */
    fun saveAttachment(attachment: AttachmentEntity, destination: Uri) {
        fetch(attachment, FailedAt.SAVE) { file ->
            withContext(Dispatchers.IO) {
                context.contentResolver.openOutputStream(destination)?.use { sink ->
                    file.inputStream().use { it.copyTo(sink) }
                } ?: error("The place you chose could not be written to.")
            }
        }
    }

    /**
     * Has the server save [attachment] to [integration] (#24): the file goes from the server to the
     * service and never through the phone, as the web's "Save to…" does.
     *
     * Not for a part of a decrypted message: the server holds only its ciphertext, and the reader
     * does not offer it — see [canSaveTo].
     */
    fun saveTo(attachment: AttachmentEntity, integration: Integration) {
        if (attachment.uid in _state.value.busyAttachments || !canSaveTo(attachment)) return

        _state.update { it.copy(busyAttachments = it.busyAttachments + attachment.uid) }

        viewModelScope.launch {
            val outcome = runCatching {
                integrations.save(attachment.accountKey, attachment.blobId, integration)
            }
                .getOrElse { IntegrationSave.Failed(it.message) }

            _state.update { it.copy(busyAttachments = it.busyAttachments - attachment.uid) }

            when (outcome) {
                IntegrationSave.Saved ->
                    _state.update {
                        it.copy(
                            savedTo = SavedNotice(id = nextFailureId++, name = integration.name)
                        )
                    }
                is IntegrationSave.Failed ->
                    announce(FailedAt.INTEGRATION_SAVE, Exception(outcome.reason))
            }
        }
    }

    fun savedShown(id: Long) {
        _state.update { if (it.savedTo?.id == id) it.copy(savedTo = null) else it }
    }

    /**
     * A part of a decrypted message, written out for another app to open, or null for an ordinary
     * attachment. The bytes come from memory; the file goes when the reader does.
     */
    private suspend fun decryptedFile(attachment: AttachmentEntity): java.io.File? {
        val (emailUid, index) = DecryptedParts.parse(attachment.uid) ?: return null
        val opened = encryptions[emailUid] as? MessageEncryption.Opened ?: return null
        val part = opened.content.attachments.getOrNull(index) ?: return null

        return withContext(Dispatchers.IO) { decryptedFiles.write(part) }
    }

    private fun fetch(
        attachment: AttachmentEntity,
        what: FailedAt,
        then: suspend (java.io.File) -> Unit,
    ) {
        // Ignored rather than queued: a second tap on a row that is already
        // spinning means "did that work?", and answering it with a second
        // download and a second file chooser is worse than answering nothing.
        if (attachment.uid in _state.value.busyAttachments) return

        _state.update { it.copy(busyAttachments = it.busyAttachments + attachment.uid) }

        viewModelScope.launch {
            runCatching {
                then(
                    decryptedFile(attachment)
                        ?: blobs.file(
                            accountKey = attachment.accountKey,
                            blobId = attachment.blobId,
                            name = attachment.name ?: DEFAULT_NAME,
                            type = attachment.type,
                        )
                )
            }
                .onFailure { failure ->
                    Log.w(TAG, "Could not fetch attachment ${attachment.uid}", failure)
                    announce(what, failure)
                }

            _state.update { it.copy(busyAttachments = it.busyAttachments - attachment.uid) }
        }
    }

    /**
     * Opens the message's own source, downloaded from its `m-` blob.
     *
     * Deliberately per message rather than per conversation, like reply: a thread has several
     * messages and "the source" of a conversation is not a thing. The sheet opens immediately with
     * no text and fills in, because on a slow link the alternative is a menu item that appears to
     * do nothing for four seconds.
     */
    fun showSource(message: ReaderMessage) {
        val blobId = message.email.blobId ?: return
        val title = message.email.subject?.takeIf { it.isNotBlank() } ?: SOURCE_FALLBACK_NAME

        _state.update { it.copy(source = MessageSource(message.email.uid, title)) }

        viewModelScope.launch {
            runCatching {
                blobs.text(
                    accountKey = message.email.accountKey,
                    blobId = blobId,
                    name = SOURCE_FILE_NAME,
                    type = RFC822,
                )
            }
                .onSuccess { text ->
                    _state.update { current ->
                        // Only if the sheet is still showing *this* message.
                        // Closing it and opening another one while a slow
                        // download finishes would otherwise drop the wrong
                        // source into the sheet on screen.
                        if (current.source?.emailUid != message.email.uid) current
                        else current.copy(source = current.source.copy(text = text))
                    }
                }
                .onFailure { failure ->
                    Log.w(TAG, "Could not download the source of ${message.email.uid}", failure)
                    _state.update { it.copy(source = null) }
                    announce(FailedAt.SOURCE, failure)
                }
        }
    }

    /**
     * Throws away a draft listed in this conversation — a reply started and abandoned, which until
     * now could be got rid of only from the browser.
     *
     * The composer's own discard, so the draft goes to Trash exactly as it does from there and can
     * be fished back out. The conversation is redrawn from the cache afterwards, which no longer
     * holds it.
     */
    fun discardDraft(message: ReaderMessage) {
        if (!message.email.isDraft) return

        // The conversation on screen, which is the one the draft was listed in.
        val thread = opened.value ?: return

        viewModelScope.launch {
            runCatching { compose.discardDraft(thread.accountKey, message.email.emailId) }
                .onSuccess { show(thread.accountKey, thread.threadId, _state.value.subject) }
                .onFailure { failure ->
                    Log.w(TAG, "Could not discard draft ${message.email.uid}", failure)
                    announce(FailedAt.DISCARD, failure)
                }
        }
    }

    /**
     * Reacts to [message] with [emoji] (#237): a quick one, one from the picker, or the emoji of
     * someone else's chip. Redrawn from the cache afterwards, where the server's fresh chips are.
     */
    fun react(message: ReaderMessage, emoji: String) {
        val thread = opened.value ?: return

        viewModelScope.launch {
            when (val outcome = reactions.react(message.email.uid, emoji)) {
                is ReactOutcome.Sent -> {
                    show(thread.accountKey, thread.threadId, _state.value.subject)
                    _state.update {
                        it.copy(
                            reactionSent =
                                ReactionNotice(
                                    id = nextFailureId++,
                                    emailUid = message.email.uid,
                                    reactionId = outcome.reactionId,
                                    undoWindowMs = outcome.undoWindowMs,
                                )
                        )
                    }
                }
                is ReactOutcome.Refused ->
                    announce(
                        if (outcome.isNotAnEmoji) FailedAt.REACT_NOT_EMOJI else FailedAt.REACT,
                        // Ours says it all for the one a person can cause.
                        Exception(outcome.description.takeUnless { outcome.isNotAnEmoji }),
                    )
                ReactOutcome.Failed -> announce(FailedAt.REACT, Exception())
            }
        }
    }

    /**
     * Takes back the reaction [notice] announced (#240), from the snackbar's Undo while the server
     * still holds it.
     */
    fun undoReaction(notice: ReactionNotice) {
        val thread = opened.value ?: return
        val reactionId = notice.reactionId ?: return

        viewModelScope.launch {
            val outcome = reactions.unreact(notice.emailUid, reactionId)

            if (outcome == UnreactOutcome.Undone) {
                show(thread.accountKey, thread.threadId, _state.value.subject)
            }

            _state.update {
                it.copy(reactionUndo = ReactionUndoNotice(id = nextFailureId++, outcome = outcome))
            }
        }
    }

    fun reactionSentShown(id: Long) {
        _state.update { if (it.reactionSent?.id == id) it.copy(reactionSent = null) else it }
    }

    fun reactionUndoShown(id: Long) {
        _state.update { if (it.reactionUndo?.id == id) it.copy(reactionUndo = null) else it }
    }

    fun closeSource() {
        _state.update { it.copy(source = null) }
    }

    fun failureShown(id: Long) {
        _state.update { if (it.failure?.id == id) it.copy(failure = null) else it }
    }

    private fun announce(what: FailedAt, failure: Throwable) {
        _state.update {
            it.copy(
                failure =
                    ReaderFailure(
                        // Monotonic, so two identical failures are two
                        // announcements rather than one the second of which is
                        // silently deduplicated by the snackbar host.
                        id = nextFailureId++,
                        what = what,
                        detail = failure.message,
                    )
            )
        }
    }

    private var nextFailureId = 1L

    /** Opens a fold of a long conversation (#138); see [folded]. */
    fun openFold(key: String) {
        _state.update { it.copy(openFolds = it.openFolds + key) }
    }

    fun toggleExpanded(uid: String) {
        _state.update { current ->
            current.copy(
                messages =
                    current.messages.map {
                        if (it.email.uid == uid) it.copy(isExpanded = !it.isExpanded) else it
                    }
            )
        }

        _state.value.messages
            .firstOrNull { it.email.uid == uid && it.isExpanded }
            ?.let(::decryptIfNeeded)
    }

    /**
     * "Always show pictures from" this message's sender (#57): on the user's list, the web's, so
     * the browser shows them too. Every message from them in this conversation shows its pictures.
     */
    fun trustImagesFrom(uid: String) {
        val sender = senderOf(uid) ?: return

        setImages(sender, RemoteImages.ALLOWED, ImageTrust.TRUSTED)

        viewModelScope.launch {
            runCatching { remoteImageChoices.trust(sender) }
                .onFailure {
                    setImages(sender, RemoteImages.ALLOWED, ImageTrust.ASK)
                    announce(FailedAt.IMAGE_TRUST, it)
                }
        }
    }

    /** "Stop showing pictures from" this message's sender, whatever on the list trusted them. */
    fun distrustImagesFrom(uid: String) {
        val sender = senderOf(uid) ?: return

        setImages(sender, RemoteImages.BLOCKED, ImageTrust.ASK)

        viewModelScope.launch {
            runCatching { remoteImageChoices.distrust(sender) }
                .onFailure {
                    setImages(sender, RemoteImages.ALLOWED, ImageTrust.TRUSTED)
                    announce(FailedAt.IMAGE_TRUST, it)
                }
        }
    }

    private fun senderOf(uid: String): String? =
        _state.value.messages.firstOrNull { it.email.uid == uid }?.email?.fromAddress

    private fun setImages(sender: String, images: RemoteImages, trust: ImageTrust) {
        _state.update { current ->
            current.copy(
                messages =
                    current.messages.map {
                        if (it.email.fromAddress.equals(sender, ignoreCase = true)) {
                            it.copy(remoteImages = images, imageTrust = trust)
                        } else {
                            it
                        }
                    }
            )
        }
    }

    /** Per message and for as long as the reader is open: "Show pictures" once. */
    fun allowRemoteImages(uid: String) {
        _state.update { current ->
            current.copy(
                messages =
                    current.messages.map {
                        if (it.email.uid == uid) it.copy(remoteImages = RemoteImages.ALLOWED)
                        else it
                    }
            )
        }
    }

    /** Summarise the conversation (#184); [full] reads all of a long one. */
    fun summarise(full: Boolean = false) = readerAi.summarise(full)

    fun stopSummary() = readerAi.stopSummary()

    /** Shows [message] translated into the reader's language (#184), asking the first time. */
    fun translate(message: ReaderMessage) =
        readerAi.translate(
            message.email.uid,
            message.email.emailId,
            context.resources.configuration.locales[0].toLanguageTag(),
        )

    /** Back from the translation to the mail as it was sent. */
    fun showUntranslated(uid: String) = readerAi.showOriginal(uid)

    fun toggleOriginal(uid: String) {
        _state.update { current ->
            current.copy(
                messages =
                    current.messages.map {
                        if (it.email.uid == uid) it.copy(showOriginal = !it.showOriginal) else it
                    }
            )
        }
    }

    /**
     * Marks a message read once it has actually been shown.
     *
     * **After display, never on prefetch.** Paging fetches ahead of the viewport and the reader
     * loads every message in a thread, so marking on load would clear the unread badge on mail the
     * user has never seen — the one bug in a mail client that cannot be undone by the user, because
     * they no longer know what they missed.
     *
     * **Through [MailActions], not the cache.** This used to write `isSeen` locally and stop there,
     * which held for exactly as long as nothing asked the server: the next refresh read `$seen`
     * back as absent — because the server had never been told — and the conversation you had just
     * finished reading turned unread again under your thumb. The action path is local-first in the
     * same way, and additionally sends `Email/set` and queues it when the server cannot be reached.
     *
     * Scoped to the one message by [ActionTarget.emailId]. A conversation-wide mark would retire
     * the unread marker on everything below it the moment the thread opened, which is the bug the
     * paragraph above exists to prevent, arriving from the other end.
     */
    fun markRead(accountKey: String, email: EmailEntity) {
        // The message row in hand is a snapshot the reader rebuilds from cache,
        // so `isSeen` alone would let a collapse-and-reopen send the same change
        // twice before any rebuild happened. The set is what makes this idempotent
        // for as long as the reader is open, which is as long as it can repeat.
        if (email.isSeen || !marked.add(email.uid)) return

        val threadId = email.threadId ?: return

        viewModelScope.launch {
            val outcome =
                actions.apply(
                    MailAction.MarkRead(seen = true),
                    listOf(ActionTarget(accountKey, threadId, email.emailId)),
                )

            // Logged rather than shown. Every other action here is something the
            // user asked for by name and a failed one has to say so; this one is
            // a consequence of scrolling, and a snackbar for it would interrupt
            // reading to report on a thing nobody did. The local write stands
            // either way, and a queued change still reaches the server.
            if (outcome is ActionOutcome.Rejected) {
                marked.remove(email.uid)

                Log.w(TAG, "Could not mark ${email.uid} read: ${outcome.reason}")
            }
        }
    }

    /** Messages already marked read this session — see [markRead]. */
    private val marked = mutableSetOf<String>()

    private companion object {
        const val TAG = "plMail.Reader"

        /** Used when a part arrived with no filename, which happens more often than it should. */
        const val DEFAULT_NAME = "attachment"

        /**
         * The `name` and `type` the download URL is asked for a message source with.
         *
         * Both are template variables the server echoes into `Content-Disposition` and
         * `Content-Type`, so asking for the wrong type gets the right bytes labelled as something
         * else — and the file, once saved, opens in whatever handles that instead.
         */
        const val SOURCE_FILE_NAME = "message.eml"
        const val RFC822 = "message/rfc822"
        const val SOURCE_FALLBACK_NAME = "message"
    }
}

/** A downloaded file the screen is being asked to hand to another app. */
data class OpenableFile(val file: java.io.File, val type: String)

/**
 * Whether a message has to be opened on this device to be read: encrypted end to end (#9), or
 * S/MIME signed opaquely (#47) — the content inside the signature, where the server keeps no body
 * for it. The second is known only once the body has been fetched and turned out empty.
 */
internal fun needsOpening(email: EmailEntity, html: String?, text: String?): Boolean =
    email.needsDecryption ||
        (email.cryptoType == OPAQUE_SIGNED_TYPE &&
            (html != null || text != null) &&
            html.isNullOrBlank() &&
            text.isNullOrBlank())

private const val OPAQUE_SIGNED_TYPE = "smime_signed"

/** Whether the server holds [attachment] as it reads: not a part of a decrypted message (#9). */
internal fun canSaveTo(attachment: AttachmentEntity): Boolean =
    DecryptedParts.parse(attachment.uid) == null

/** How many of a conversation's mails a summary would read: a draft is not one of them (#250). */
internal fun summarisable(messages: List<EmailEntity>): Int = messages.count { !it.isDraft }
