package de.plmail.feature.compose

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import de.plmail.core.data.AiRefused
import de.plmail.core.data.AiRepository
import de.plmail.core.data.AiService
import de.plmail.core.data.CancelOutcome
import de.plmail.core.data.ComposeDraft
import de.plmail.core.data.ComposeRepository
import de.plmail.core.data.ContactSuggestions
import de.plmail.core.data.ConversationTeam
import de.plmail.core.data.DecryptedContent
import de.plmail.core.data.DecryptionResult
import de.plmail.core.data.EncryptionBlock
import de.plmail.core.data.EncryptionMode
import de.plmail.core.data.EncryptionPlan
import de.plmail.core.data.ImageSize
import de.plmail.core.data.IntegrationsRepository
import de.plmail.core.data.MailKind
import de.plmail.core.data.RecipientKeys
import de.plmail.core.data.ReopenedEncryption
import de.plmail.core.data.ScheduledSend
import de.plmail.core.data.ScheduledSends
import de.plmail.core.data.SealAs
import de.plmail.core.data.SendIdentity
import de.plmail.core.data.SendQueue
import de.plmail.core.data.SharedAs
import de.plmail.core.data.StagedAttachment
import de.plmail.core.data.TemplateRepository
import de.plmail.core.data.TemplateWrite
import de.plmail.core.data.including
import de.plmail.core.data.replySender
import de.plmail.core.data.switchingDefaults
import de.plmail.core.data.typedSender
import de.plmail.core.data.withDecrypted
import de.plmail.feature.compose.templates.TemplateMarkup
import de.plmail.jmap.mail.DraftComposer
import de.plmail.jmap.mail.Email
import de.plmail.jmap.mail.EmailAddress
import de.plmail.jmap.mail.Quotes
import de.plmail.jmap.mail.Signatures
import de.plmail.jmap.mail.ThreadPresence
import de.plmail.jmap.methods.AiJob
import de.plmail.jmap.methods.Integration
import de.plmail.jmap.methods.IntegrationEntry
import de.plmail.jmap.methods.Template
import de.plmail.jmap.methods.TemplateFields
import de.plmail.jmap.methods.TemplatePlacement
import de.plmail.jmap.methods.TemplateRecipient
import de.plmail.jmap.methods.TimelineBucket
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The composer's state and everything that writes to the server on its behalf.
 *
 * Two decisions here are not obvious from the screen.
 *
 * **The quoted original is not in the editor.** It is held beside the draft and appended when the
 * message is saved or sent. Loading someone else's HTML — a marketing mail with a table layout, a
 * newsletter with inline styles — into a rich-text editor means round-tripping it through that
 * editor's parser, which reflows it into something the sender never wrote. Gmail collapses the
 * quote behind a chip for the same reason. It also keeps the editor's HTML support narrow enough to
 * be trustworthy: it only ever has to serialise what this user typed.
 *
 * **Nor is the signature.** The same reasoning, for the user's own HTML this time: a sign-off is
 * often a table with a logo, and it carries the marker the web swaps it by. It is held as
 * [ComposeUiState.signatureHtml] and joined on with the quote, in [outgoing].
 *
 * **Autosave writes to the server, not to a local table.** Everything in the local database is a
 * cache that can be dropped and re-synced; a draft that existed only there would be the one row
 * that could not. So the draft goes to Drafts, where the web UI and every other device can see it,
 * and process death costs at most the last few seconds of typing.
 */
@OptIn(FlowPreview::class)
@HiltViewModel
class ComposeViewModel
@Inject
constructor(
    private val compose: ComposeRepository,
    private val contacts: ContactSuggestions,
    private val sendQueue: SendQueue,
    private val scheduled: ScheduledSends,
    private val templates: TemplateRepository,
    private val integrations: IntegrationsRepository,
    private val ai: AiService,
    private val team: ConversationTeam,
) : ViewModel() {

    private val _state = MutableStateFlow(ComposeUiState())
    val state: StateFlow<ComposeUiState> = _state.asStateFlow()

    private var autosave: Job? = null
    private var keyWatch: Job? = null
    private var opening: Job? = null
    private var opened = false

    /** Set while a send is being decided, so a second tap does not send it twice. */
    private var handing = false

    /**
     * Draft saves, one at a time and never cut off. Discard, close and send wait on it before they
     * read the draft's id: see [SaveGate] for the draft a cancelled first save leaves behind.
     */
    private val saves = SaveGate()

    /**
     * Which composer a save belongs to. [finish] moves it on, and a save that comes back after that
     * — one [saves] let finish while the composer closed — writes nothing into the next composer's
     * state, which would otherwise open on the last draft's id and save over it.
     */
    private var session = 0

    /**
     * What a reply or a forward opened as, before anybody touched it.
     *
     * Those two start with fields already filled in — recipients, a subject, the original's files —
     * so [ComposeDraft.isEmpty] counts them as content, and the composer saved a draft whether or
     * not a word was written. Compared against this instead, a reply opened and left again leaves
     * nothing in Drafts. Null for the other starts: a blank composer is covered by `isEmpty`, a
     * reopened draft is already saved, and a share is somebody's content arriving from another app.
     */
    private var pristine: Pristine? = null

    /**
     * The localised text a reply and a forward are built from.
     *
     * Handed in by the screen at [open]. `:core:jmap` composes drafts and must stay Android-free,
     * so nothing down there can read a string resource — and nothing up here should be formatting
     * German on its own.
     */
    private lateinit var strings: ComposeStrings

    /**
     * Fills the composer in for [request].
     *
     * Guarded against running twice: `LaunchedEffect` re-runs on configuration changes that keep
     * the ViewModel, and a second run would overwrite everything typed since the first.
     */
    fun open(request: ComposeRequest, strings: ComposeStrings) {
        if (opened) return
        opened = true
        this.strings = strings
        answering = (request as? ComposeRequest.Reply)?.emailId

        opening = viewModelScope.launch {
            // From the cache alone. The directory refresh keeps it current, and
            // the From menu can ask again; asking here was one round trip per
            // account before the composer drew anything.
            val current = compose.identities().first()

            _state.update { it.copy(identities = current) }

            when (request) {
                ComposeRequest.New -> startBlank(current)
                is ComposeRequest.Reply -> startReply(current, request)
                is ComposeRequest.Forward -> startForward(current, request)
                is ComposeRequest.Edit -> startEdit(current, request)
                is ComposeRequest.Share -> startShare(current, request)
            }

            // The editor loads what was just put into the draft: a reopened
            // draft's text, a share's. Without this it opened empty, and the
            // first keystroke replaced the draft's body with what it held.
            _state.update { it.copy(bodyLoads = it.bodyLoads + 1) }

            readConversation(request)
            readSendWindow()
            readCatchAllDomains()
            readTemplates()
            readAttachSources()
            readWritingHelp()
            watchForAutosave()
            watchRecipientKeys()
            watchAttachmentSize()
        }
    }

    /** The conversation a reply is written in, new or a draft gone back to (#255). */
    private suspend fun readConversation(request: ComposeRequest) {
        val (accountKey, emailId) =
            when (request) {
                is ComposeRequest.Reply -> request.accountKey to request.emailId
                is ComposeRequest.Edit ->
                    if (_state.value.draft.inReplyTo.isNullOrEmpty()) return
                    else request.accountKey to request.emailId
                else -> return
            }
        val threadId = team.conversationOf(accountKey, emailId) ?: return

        _state.update { it.copy(answeringIn = AnsweringIn(accountKey, threadId)) }
    }

    /** Tells a shared mailbox's others that a reply is being written, until cancelled (#255). */
    suspend fun beReplying(conversation: AnsweringIn) =
        team.hold(conversation.accountKey, conversation.threadId, ThreadPresence.REPLYING)

    /**
     * Asks the server for every account's addresses again, for the From menu.
     *
     * The address this message is written from stays in the list whatever the answer: it may be a
     * catch-all address that is in no list, and the send is what says if it is no longer allowed.
     */
    fun refreshIdentities() {
        viewModelScope.launch {
            runCatching { compose.refreshIdentities() }

            val fresh = compose.identities().first()

            _state.update { it.copy(identities = fresh.including(it.identity)) }
        }
    }

    /** The domains the From menu offers a typed address at (#246): for a new message only. */
    private suspend fun readCatchAllDomains() {
        if (_state.value.kind != MailKind.NEW) return

        val domains = compose.catchAllDomains()

        _state.update { it.copy(catchAllDomains = domains) }
    }

    /** Writes from [typed] at [domain], one of the account's catch-all domains (#246). */
    fun setTypedSender(accountKey: String, typed: String, domain: String) {
        val default = _state.value.identities.firstOrNull { it.accountKey == accountKey } ?: return
        val sender = typedSender(typed, domain, default) ?: return

        _state.update { it.copy(identities = it.identities.including(sender)) }
        setIdentity(sender)
    }

    // ------------------------------------------------------------------ editing

    /**
     * The To line. When it gains a first address and the message still has open recipient
     * placeholders from a template, the ones that address can answer are filled — once, as text, as
     * on the web: swapping the recipient afterwards does not rewrite them.
     */
    fun setTo(addresses: List<EmailAddress>) {
        val before = _state.value.draft.to.firstOrNull()

        edit { it.copy(to = addresses) }

        val first = addresses.firstOrNull()?.takeIf { !it.email.isNullOrBlank() } ?: return
        if (first == before) return

        val state = _state.value
        if (!TemplateMarkup.hasOpen(state.draft.bodyHtml, state.draft.subject)) return

        val values = TemplateMarkup.valuesFor(first.name, first.email.orEmpty())

        _state.update {
            it.copy(
                draft =
                    it.draft.copy(subject = TemplateMarkup.fillSubject(it.draft.subject, values)),
                pendingFill = PendingFill((it.pendingFill?.serial ?: 0) + 1, values),
            )
        }
    }

    fun setCc(addresses: List<EmailAddress>) = edit { it.copy(cc = addresses) }

    fun setBcc(addresses: List<EmailAddress>) = edit { it.copy(bcc = addresses) }

    fun setReplyTo(addresses: List<EmailAddress>) = edit { it.copy(replyTo = addresses) }

    fun setSubject(subject: String) = edit { it.copy(subject = subject) }

    /**
     * What the editor holds now.
     *
     * Ignored until the draft has loaded. The editor reports its empty first frame before [open]
     * has finished, and taking that would put an empty body over the draft being opened.
     */
    fun setBody(html: String) {
        if (_state.value.isLoading) return

        edit { it.copy(bodyHtml = html) }
    }

    fun showCopyFields() = _state.update { it.copy(isShowingCopyFields = true) }

    fun showReplyTo() = _state.update { it.copy(isShowingReplyTo = true) }

    /**
     * Changes who the message comes from.
     *
     * A different identity can belong to a different account, and an account is a different server
     * object graph: the draft is saved anew in the new one, and the one in the old account goes to
     * Trash once it is (#178). Every attachment comes along — the next save copies the ones already
     * on the server into the new account; see [ComposeDraft.movingTo].
     */
    fun setIdentity(identity: SendIdentity) {
        val changedAccount = identity.accountKey != _state.value.draft.accountKey

        // The signature follows the address. It is held beside the body, so the
        // swap cannot touch a word of what has been typed.
        _state.update { state ->
            // The old address's always-Bcc and Reply-To go, the new one's come (#119, #264).
            val draft = state.draft.switchingDefaults(state.identity, identity)

            state.copy(
                isShowingCopyFields = state.isShowingCopyFields || identity.bcc.isNotEmpty(),
                isShowingReplyTo = state.isShowingReplyTo || draft.replyTo.isNotEmpty(),
                draft = draft.movingTo(identity.accountKey, identity.identityId),
                // A signature a template named stays; see isSignaturePinned.
                signatureHtml =
                    if (state.isSignaturePinned) state.signatureHtml
                    else identity.signatureFor(state.kind),
                isSaved = false,
            )
        }

        // A different account is a different `maxDelayedSend`. One login can
        // reach two mailboxes and RFC 8621 puts the ceiling per account, so
        // carrying the old answer over would offer "send later" on a mailbox
        // that would refuse it.
        if (changedAccount) viewModelScope.launch { readSendWindow() }
    }

    /**
     * Stages picked files without reading them.
     *
     * The content URIs are held as they arrived, on the transient grant the picker gives this task
     * — deliberately not `takePersistableUriPermission`. The bytes are only ever needed between
     * tapping Send and the save that precedes the undo window, which is the same process and the
     * same task; a persisted grant would buy nothing and consume one of the limited number of them
     * the platform allows an app to hold.
     */
    fun attachPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return

        edit { draft -> draft.copy(attachments = draft.attachments + uris.map(compose::describe)) }
    }

    /**
     * Puts picked images into the text at the caret (#153), each as `<img src="cid:…">` with the
     * file staged beside it under that Content-ID. Read at send time like any attachment, and at
     * the image size the message is set to.
     */
    fun insertImages(uris: List<Uri>) {
        if (uris.isEmpty()) return

        val images =
            uris
                .map(compose::describe)
                .filter { it.type.startsWith("image/") }
                .map { it.copy(cid = "${UUID.randomUUID()}@plmail") }
        if (images.isEmpty()) return

        edit { draft -> draft.copy(attachments = draft.attachments + images) }

        _state.update { state ->
            state.copy(
                pendingInsert =
                    PendingEdit(
                        (state.pendingInsert?.serial ?: 0) + 1,
                        images.joinToString("") { "<p><img src=\"cid:${it.cid}\"></p>" },
                    )
            )
        }
    }

    fun detach(attachment: StagedAttachment) {
        edit { it.copy(attachments = it.attachments - attachment) }
    }

    /** Every image in the message at [size] from now on, and images added after (#100). */
    fun setImageSize(size: ImageSize) {
        if (_state.value.draft.imageSize == size) return

        edit { it.copy(imageSize = size) }
    }

    /**
     * Keeps [ComposeState.attachmentsTotal] to the attachments and the size chosen, however they
     * changed — picked, shared, removed, read back from a save. Keyed by the original files, so a
     * save that only swaps blob ids does not scale everything again.
     */
    private fun watchAttachmentSize() {
        viewModelScope.launch {
            _state
                .map { state ->
                    state.draft.attachments.map { Triple(it.uri, it.originalType, it.size) } to
                        state.draft.imageSize
                }
                .distinctUntilChanged()
                .collectLatest {
                    _state.update { it.copy(attachmentsTotal = null) }

                    val draft = _state.value.draft
                    val total =
                        runCatching { compose.sizeAt(draft.attachments, draft.imageSize) }
                            .getOrNull() ?: draft.attachments.sumOf { it.size }

                    _state.update { it.copy(attachmentsTotal = total) }
                }
        }
    }

    /** Drops the quoted original entirely, which is a thing people do on purpose. */
    fun removeQuote() = _state.update { it.copy(quotedHtml = "", isSaved = false) }

    fun toggleQuote() = _state.update { it.copy(isQuoteExpanded = !it.isQuoteExpanded) }

    /** Sends this one message without a sign-off. The next one is signed again. */
    fun removeSignature() = _state.update {
        it.copy(signatureHtml = "", isSignaturePinned = false, isSaved = false)
    }

    // ---------------------------------------------------------------- templates

    /** Opens the picker and reads the templates afresh: nothing is pushed for them. */
    fun openTemplates() {
        _state.update { it.copy(templatePicker = TemplatePicker()) }

        viewModelScope.launch {
            val library = runCatching { templates.library() }.getOrNull()

            _state.update { state ->
                state.templatePicker?.let {
                    state.copy(
                        templatePicker = it.copy(library = library, isFailed = library == null)
                    )
                } ?: state
            }
        }
    }

    fun closeTemplates() = _state.update { it.copy(templatePicker = null) }

    /**
     * Inserts [template], rendered by the server for this message: its account, the address in
     * From, and the first To recipient. Never from its stored body, which still holds `{{tokens}}`.
     *
     * The subject fills an empty subject line only, so a template dropped into a reply does not
     * rename the conversation. A signature in it replaces the one the composer opened with rather
     * than adding a second.
     */
    fun insertTemplate(template: Template) {
        val start = _state.value
        if (start.templatePicker?.isInserting == true) return

        _state.update { it.copy(templatePicker = it.templatePicker?.copy(isInserting = true)) }

        viewModelScope.launch {
            val draft = _state.value.draft
            val first = draft.to.firstOrNull()?.takeIf { !it.email.isNullOrBlank() }
            val rendered = runCatching {
                templates.render(
                    templateId = template.id,
                    accountKey = draft.accountKey,
                    identityId = draft.identityId.ifBlank { null },
                    recipient = first?.let { TemplateRecipient(it.name, it.email.orEmpty()) },
                )
            }
                .getOrElse { failure ->
                    _state.update {
                        it.copy(
                            templatePicker = it.templatePicker?.copy(isInserting = false),
                            error = ComposeError.TemplateFailed(failure.message.orEmpty()),
                        )
                    }
                    return@launch
                }

            val insertion = TemplateMarkup.insertion(rendered)

            _state.update { state ->
                state.copy(
                    draft =
                        if (state.draft.subject.isBlank() && !insertion.subject.isNullOrBlank()) {
                            state.draft.copy(subject = insertion.subject.orEmpty())
                        } else {
                            state.draft
                        },
                    signatureHtml = insertion.signatureHtml ?: state.signatureHtml,
                    isSignaturePinned =
                        if (insertion.signatureHtml != null) insertion.isSignaturePinned
                        else state.isSignaturePinned,
                    pendingInsert =
                        PendingEdit((state.pendingInsert?.serial ?: 0) + 1, insertion.bodyHtml),
                    templatePicker = null,
                    isSaved = false,
                )
            }
        }
    }

    /** The editor has taken [serial]'s template. */
    fun inserted(serial: Int) = _state.update {
        if (it.pendingInsert?.serial == serial) it.copy(pendingInsert = null) else it
    }

    /** The editor has filled [serial]'s values. */
    fun filled(serial: Int) = _state.update {
        if (it.pendingFill?.serial == serial) it.copy(pendingFill = null) else it
    }

    /**
     * Keeps what has been written as a template: named after the subject, filed under the account
     * it is written from. The quote is left out — it is held beside the body — and the signature is
     * kept as the `{{signature}}` variable rather than today's text.
     */
    fun saveAsTemplate(fallbackName: String) {
        val state = _state.value
        val name = state.draft.subject.trim().ifEmpty { fallbackName }

        _state.update { it.copy(templatePicker = null) }

        if (TemplateMarkup.isBlank(state.draft.bodyHtml)) {
            _state.update { it.copy(error = ComposeError.NothingToSaveAsTemplate) }

            return
        }

        viewModelScope.launch {
            val write = runCatching {
                templates.save(
                    id = null,
                    fields =
                        TemplateFields(
                            name = name,
                            subject = state.draft.subject.trim(),
                            htmlBody =
                                TemplateMarkup.asTemplateBody(
                                    state.draft.bodyHtml,
                                    hasSignature = state.signatureHtml.isNotBlank(),
                                ),
                            placement =
                                TemplatePlacement(
                                    accountId = templates.accountIdOf(state.draft.accountKey)
                                ),
                        ),
                )
            }
                .getOrElse {
                    TemplateWrite.Refused(de.plmail.jmap.methods.SetError(description = it.message))
                }

            _state.update {
                when (write) {
                    is TemplateWrite.Saved -> it.copy(savedAsTemplate = name)
                    is TemplateWrite.Refused ->
                        it.copy(
                            error =
                                ComposeError.TemplateFailed(
                                    write.error.description ?: write.error.type
                                )
                        )
                }
            }
        }
    }

    fun dismissSavedAsTemplate() = _state.update { it.copy(savedAsTemplate = null) }

    /** Sends past the open placeholders the user was asked about. */
    fun sendAnyway(onHanded: () -> Unit) {
        val asked = _state.value.confirmOpenPlaceholders ?: return

        _state.update { it.copy(confirmOpenPlaceholders = null) }
        hand(asked.at, onHanded, placeholdersConfirmed = true)
    }

    fun keepEditing() = _state.update { it.copy(confirmOpenPlaceholders = null) }

    private suspend fun readAttachSources() {
        val sources = integrations.targets().filter { it.canAttach }

        _state.update { it.copy(attachSources = sources) }
    }

    // ------------------------------------------------------ help me write (#184)

    /** The email a reply answers, for the model to read on the server; null for anything else. */
    private var answering: String? = null

    private var writing: Job? = null

    private suspend fun readWritingHelp() {
        val offered = ai.capability()?.writing ?: return

        _state.update { it.copy(writingTasks = offered.tasks, writingNote = offered.systemPrompt) }
    }

    fun openWritingHelp() = _state.update {
        if (it.writingTasks.isEmpty()) it
        else it.copy(writingHelp = WritingHelp(note = it.writingNote))
    }

    /** Closes the sheet; a model still writing is stopped, since nothing would read its answer. */
    fun closeWritingHelp() {
        stopWriting()
        _state.update { it.copy(writingHelp = null) }
    }

    fun editWritingNote(note: String) = _state.update {
        it.copy(writingHelp = it.writingHelp?.copy(note = note, isNoteEdited = true))
    }

    /** Asks the model for [task] over what is written now. */
    fun write(task: String) {
        val help = _state.value.writingHelp ?: return
        val draft = _state.value.draft

        writing?.cancel()
        _state.update {
            it.copy(
                writingHelp =
                    help.copy(
                        task = task,
                        status = AiJob.WAITING,
                        text = "",
                        error = null,
                        jobId = null,
                    )
            )
        }

        // The server's own rule (WritingTask::hasEnoughToWorkFrom), said here rather than as a
        // model call that comes back with no answer: a rewrite needs a draft, a reply a draft or
        // a message to answer.
        val hasDraft = AiRepository.plainText(draft.bodyHtml).isNotBlank()
        if (!hasDraft && (task != WritingHelp.TASK_REPLY || answering == null)) {
            failWriting("empty")
            return
        }

        writing = viewModelScope.launch {
            try {
                ai.write(
                        accountKey = draft.accountKey,
                        task = task,
                        draftHtml = draft.bodyHtml,
                        subject = draft.subject,
                        inReplyToEmailId = answering,
                        note = help.note.takeIf { help.isNoteEdited },
                    )
                    .collect { job ->
                        _state.update {
                            it.copy(
                                writingHelp =
                                    it.writingHelp?.copy(
                                        status = job.status,
                                        text = job.resultFields["text"] ?: job.text,
                                        error = job.error,
                                        jobId = job.id,
                                    )
                            )
                        }
                    }
            } catch (cancellation: kotlin.coroutines.cancellation.CancellationException) {
                throw cancellation
            } catch (refused: AiRefused) {
                failWriting(refused.reason ?: refused.type)
            } catch (_: Throwable) {
                failWriting("unreachable")
            }
        }
    }

    private fun failWriting(kind: String) = _state.update {
        it.copy(writingHelp = it.writingHelp?.copy(status = AiJob.FAILED, error = kind))
    }

    /** Stops the model: what has arrived stays on the sheet, to keep or throw away. */
    fun stopWriting() {
        val help = _state.value.writingHelp ?: return
        writing?.cancel()
        writing = null

        if (!help.isRunning) return

        _state.update { it.copy(writingHelp = help.copy(status = AiJob.DONE)) }
        help.jobId?.let { id ->
            viewModelScope.launch { ai.stop(_state.value.draft.accountKey, id) }
        }
    }

    /**
     * Puts the answer into the message: a drafted reply beside what is written, a rewrite in place
     * of it, which the snackbar can take back.
     */
    fun acceptWriting() {
        val help = _state.value.writingHelp?.takeIf { it.text.isNotBlank() } ?: return
        val html = AiRepository.html(help.text)

        _state.update { state ->
            if (help.replacesDraft) {
                state.copy(
                    draft = state.draft.copy(bodyHtml = html),
                    bodyLoads = state.bodyLoads + 1,
                    writingHelp = null,
                    replacedBody = state.draft.bodyHtml,
                    isSaved = false,
                )
            } else {
                state.copy(
                    pendingInsert = PendingEdit((state.pendingInsert?.serial ?: 0) + 1, html),
                    writingHelp = null,
                    isSaved = false,
                )
            }
        }
    }

    /** Puts back the body a rewrite replaced. */
    fun undoWriting() = _state.update { state ->
        val before = state.replacedBody ?: return@update state

        state.copy(
            draft = state.draft.copy(bodyHtml = before),
            bodyLoads = state.bodyLoads + 1,
            replacedBody = null,
            isSaved = false,
        )
    }

    fun writingUndoShown() = _state.update { it.copy(replacedBody = null) }

    // ------------------------------------------------------- attach from (#176)

    private var browsing: Job? = null

    /** Opens [source] at its root, to choose files the server will attach. */
    fun openAttachFrom(source: Integration) {
        _state.update { it.copy(attachPicker = AttachPicker(source = source)) }
        browse(append = false)
    }

    fun openFolder(folder: IntegrationEntry) {
        moveTo { it.copy(path = it.path + folder) }
    }

    /**
     * Back one step: out of a search first, then out of a month the date bar opened, then one
     * folder up. At the root, nothing.
     */
    fun folderUp() {
        val picker = _state.value.attachPicker ?: return

        when {
            picker.searched != null -> moveTo { it.copy(searched = null, query = "") }
            picker.month != null -> moveTo { it.copy(month = null) }
            picker.path.isNotEmpty() -> moveTo { it.copy(path = it.path.dropLast(1)) }
        }
    }

    /**
     * A sideways jump the service offers (#182), such as a photo library's Albums or People: from
     * the root, not from inside the folder the picker is in. Null goes back to the root itself,
     * which in a photo library is all of it, newest first.
     */
    fun openShortcut(shortcut: IntegrationEntry?) {
        moveTo {
            it.copy(path = listOfNotNull(shortcut), searched = null, query = "", month = null)
        }
    }

    /** What is typed in the search field; nothing is asked until it is submitted. */
    fun typeQuery(query: String) {
        _state.update { state ->
            state.copy(attachPicker = state.attachPicker?.copy(query = query))
        }
    }

    /** Searches for what is typed, in the folder the picker is in; an empty field ends a search. */
    fun search() {
        val picker = _state.value.attachPicker ?: return
        val query = picker.query.trim().takeIf { it.isNotEmpty() }
        if (query == picker.searched) return

        moveTo { it.copy(searched = query, month = null) }
    }

    /** The photo library from [month] on, as the web's date bar opens it (#182). */
    fun jumpToMonth(month: TimelineBucket) {
        moveTo { it.copy(path = emptyList(), searched = null, query = "", month = month) }
    }

    /** Somewhere else in the connection: the listing is read afresh, the ticks are kept. */
    private fun moveTo(change: (AttachPicker) -> AttachPicker) {
        _state.update { state ->
            state.copy(
                attachPicker =
                    state.attachPicker?.let {
                        change(it).copy(entries = emptyList(), nextCursor = null)
                    }
            )
        }
        browse(append = false)
    }

    /** The next page of a long folder, under what is shown. */
    fun loadMoreFiles() {
        val picker = _state.value.attachPicker ?: return
        if (picker.nextCursor == null || picker.isLoading) return

        browse(append = true)
    }

    fun toggleFile(file: IntegrationEntry) {
        _state.update { state ->
            state.copy(
                attachPicker =
                    state.attachPicker?.let {
                        it.copy(
                            chosen =
                                if (file.id in it.chosen) it.chosen - file.id
                                else it.chosen + (file.id to file)
                        )
                    }
            )
        }
    }

    fun closeAttachPicker() {
        browsing?.cancel()
        _state.update { it.copy(attachPicker = null) }
    }

    /**
     * Has the server fetch the chosen files into this message's account and attaches them as
     * already uploaded: they never come down to the phone. Whatever did not come is named.
     */
    fun attachChosen() {
        val picker = _state.value.attachPicker ?: return
        if (picker.chosen.isEmpty() || picker.isAttaching) return

        _state.update { it.copy(attachPicker = picker.copy(isAttaching = true)) }

        viewModelScope.launch {
            val fetched = runCatching {
                integrations.fetch(
                    _state.value.draft.accountKey,
                    picker.source,
                    picker.chosen.keys.toList(),
                )
            }

            fetched.onSuccess { files ->
                if (files.attachments.isNotEmpty()) {
                    edit { it.copy(attachments = it.attachments + files.attachments) }
                }
            }

            val reasons =
                fetched.fold(
                    onSuccess = { it.failures },
                    onFailure = { listOf(it.message ?: it.javaClass.simpleName) },
                )

            _state.update { state ->
                state.copy(
                    attachPicker = null,
                    error =
                        if (reasons.isEmpty()) state.error
                        else ComposeError.AttachFromFailed(reasons),
                )
            }
        }
    }

    private fun browse(append: Boolean) {
        val picker = _state.value.attachPicker ?: return

        browsing?.cancel()
        _state.update { it.copy(attachPicker = picker.copy(isLoading = true, error = null)) }

        browsing = viewModelScope.launch {
            val result = runCatching {
                integrations.browse(
                    picker.source,
                    // A month is a place in the library's timeline, which has an id of its own.
                    folderId = picker.path.lastOrNull()?.id ?: picker.month?.let { TIMELINE },
                    cursor = if (append) picker.nextCursor else picker.month?.cursor,
                    query = picker.searched,
                )
            }

            _state.update { state ->
                val current = state.attachPicker ?: return@update state

                state.copy(
                    attachPicker =
                        result.fold(
                            onSuccess = { page ->
                                current.copy(
                                    entries =
                                        if (append) current.entries + page.entries
                                        else page.entries,
                                    nextCursor = page.nextCursor,
                                    isLoading = false,
                                    canSearch = page.canSearch,
                                    shortcuts = page.shortcuts,
                                    // Kept while paging: only the first page says where it is.
                                    buckets = if (append) current.buckets else page.buckets,
                                )
                            },
                            onFailure = {
                                current.copy(
                                    isLoading = false,
                                    error = it.message ?: it.javaClass.simpleName,
                                )
                            },
                        )
                )
            }
        }
    }

    private suspend fun readTemplates() {
        val available = runCatching { templates.capability() != null }.getOrDefault(false)

        _state.update { it.copy(hasTemplates = available) }
    }

    /**
     * The lock in the app bar (#9): from the automatic choice to the opposite of what it would do,
     * then between on and off. It does not go back to automatic, as in the web app.
     *
     * It also opens the panel of per-recipient defaults beneath it (#109), when there is anybody to
     * set one for; tapping elsewhere closes it, and nothing in it needs confirming.
     */
    fun toggleEncryption() = _state.update { state ->
        val next =
            when (state.encryptionMode) {
                EncryptionMode.AUTO ->
                    if (state.encryption.encrypt) EncryptionMode.OFF else EncryptionMode.ON
                EncryptionMode.ON -> EncryptionMode.OFF
                EncryptionMode.OFF -> EncryptionMode.ON
            }

        state.copy(
            encryptionMode = next,
            isSaved = false,
            isPolicyPanelOpen = state.policyRecipients.isNotEmpty(),
        )
    }

    /**
     * Sign in the menu (#274): the opposite of what would happen now. An encrypted message is
     * signed in any case, so there this only decides what happens if it ends up unencrypted.
     */
    fun toggleSigning() = _state.update { state ->
        state.copy(
            signingMode = if (state.encryption.sign) EncryptionMode.OFF else EncryptionMode.ON,
            isSaved = false,
        )
    }

    fun closePolicyPanel() = _state.update { it.copy(isPolicyPanelOpen = false) }

    /**
     * Stores whether mail to [email] is encrypted from now on (#109): `always`, `never` or `auto`.
     * Shown at once and saved at once; the message goes back to automatic so that it follows the
     * choice just made, as on the web. A refusal puts the old default back and says so.
     */
    fun setRecipientPolicy(email: String, encrypt: String) {
        val known = _state.value.recipientKeys as? RecipientKeys.Known ?: return
        val address = email.trim().lowercase()
        val before = known.byAddress[address] ?: return
        if (before.encrypt == encrypt) return

        fun withPolicy(policy: String) = _state.update { state ->
            val current = state.recipientKeys as? RecipientKeys.Known ?: return@update state
            val entry = current.byAddress[address] ?: return@update state

            state.copy(
                recipientKeys =
                    current.copy(
                        byAddress = current.byAddress + (address to entry.copy(encrypt = policy))
                    )
            )
        }

        withPolicy(encrypt)
        _state.update { it.copy(encryptionMode = EncryptionMode.AUTO, isSaved = false) }

        viewModelScope.launch {
            runCatching { compose.setRecipientPolicy(address, encrypt) }
                .onSuccess { stored -> if (stored != encrypt) withPolicy(stored) }
                .onFailure { failure ->
                    withPolicy(before.encrypt)
                    _state.update {
                        it.copy(
                            error =
                                ComposeError.PolicyFailed(
                                    failure.message ?: failure::class.java.simpleName
                                )
                        )
                    }
                }
        }
    }

    // ------------------------------------------------------------- suggestions

    fun suggest(query: String) {
        viewModelScope.launch {
            _state.update { it.copy(suggestions = contacts.suggest(query)) }
        }
    }

    fun clearSuggestions() = _state.update { it.copy(suggestions = emptyList()) }

    fun mayReadDeviceContacts(): Boolean = contacts.mayReadDeviceContacts()

    // ------------------------------------------------------------------ actions

    /**
     * Hands the message to the send queue and calls [onHanded] once it has, so the screen closes.
     *
     * The composer closes as soon as the message is handed over and the undo window runs outside it
     * — which is why the queue owns the work rather than `viewModelScope`, and why nothing here
     * waits for the send itself. What it does wait for is the encryption decision; see [hand].
     */
    fun send(onHanded: () -> Unit) = hand(at = null, onHanded)

    /**
     * Hands the message over to be released at [at] rather than now.
     *
     * Nothing here checks [at] against the ceiling beyond what the picker already bounded: the
     * ceiling is `maxDelayedSend` from the session, and a second copy of the rule in this class
     * would start refusing sends the server would accept the day an instance raised it.
     */
    fun sendLater(at: Instant, onHanded: () -> Unit) = hand(at, onHanded)

    /**
     * Decides, then hands over. The decision is whether the message goes out end-to-end encrypted,
     * and it is taken again here with the recipients' keys asked for once more — a key found or
     * accepted since the composer last asked changes it — so [onHanded] closes the screen only once
     * the message has actually been handed to the queue. A message that is to be encrypted and
     * cannot be stays open with the reason.
     */
    private fun hand(at: Instant?, onHanded: () -> Unit, placeholdersConfirmed: Boolean = false) {
        if (handing || _state.value.isUnopenable) return

        _state.value.identity
            ?.takeIf { it.sharedAs == SharedAs.DRAFT_ONLY }
            ?.let { identity ->
                _state.update { it.copy(error = ComposeError.DraftOnly(identity.accountName)) }
                return
            }

        if (!_state.value.draft.hasRecipients) {
            _state.update { it.copy(error = ComposeError.NoRecipients) }
            return
        }

        // A template's recipient placeholder still open: the message would go out
        // reading "Hi First name,". Asked, as the web asks, never silently sent.
        val draft = _state.value.draft
        if (!placeholdersConfirmed && TemplateMarkup.hasOpen(draft.bodyHtml, draft.subject)) {
            _state.update { it.copy(confirmOpenPlaceholders = OpenPlaceholders(at)) }
            return
        }

        handing = true

        viewModelScope.launch {
            try {
                val plan = decide() ?: return@launch

                plan.blocked?.let { block ->
                    _state.update { it.copy(error = ComposeError.EncryptionBlocked(block)) }
                    return@launch
                }

                // After any save already on its way: the first one is what
                // gives the draft its id, and a send read before it came back
                // went out as a new message and left the saved draft behind.
                val state = saves.afterSaves { _state.value }
                val outgoing =
                    state.draft
                        .outgoing(state.signatureHtml, state.quotedHtml)
                        .sealedFor(plan, state.identity)
                        ?: run {
                            _state.update {
                                it.copy(
                                    error = ComposeError.EncryptionBlocked(EncryptionBlock.NoOwnKey)
                                )
                            }
                            return@launch
                        }

                // Protected keys are opened here, where the person can be asked,
                // and not in the queue, which runs after the screen has gone.
                if (plan.sign && !compose.openSigningKeys()) {
                    val block =
                        if (plan.encrypt) EncryptionBlock.KeysLocked
                        else EncryptionBlock.KeysLockedForSigning
                    _state.update { it.copy(error = ComposeError.EncryptionBlocked(block)) }
                    return@launch
                }

                // Cancelled rather than left to fire: an autosave landing after
                // the queue has taken over would write the pre-send body over
                // the one being sent, and on a draft the queue may already have
                // replaced.
                autosave?.cancel()
                sendQueue.enqueue(outgoing, at)

                finish()
                onHanded()
            } finally {
                handing = false
            }
        }
    }

    /**
     * The encryption decision for the message as it stands now, with the recipients' keys asked for
     * again. Null when they could not be asked and the answer matters — the error then says so.
     *
     * Nothing is asked where encryption does not apply: a server without it, or a device without
     * keys, answered that once already.
     */
    private suspend fun decide(): EncryptionPlan? {
        val rules = compose.encryptionRules()
        _state.update { it.copy(encryptionRules = rules) }

        val state = _state.value
        if (state.recipientKeys == RecipientKeys.Unavailable) return state.encryption

        val from = state.identity?.email ?: return state.encryption
        val addresses = (state.draft.to + state.draft.cc + state.draft.bcc).mapNotNull { it.email }

        val keys = runCatching {
            compose.recipientKeys(
                state.draft.accountKey,
                from,
                addresses,
                lookUp = state.encryption.pending,
            )
        }
            .getOrElse {
                _state.update { it.copy(error = ComposeError.KeysUnchecked) }
                return null
            }

        _state.update { it.copy(recipientKeys = keys) }

        return _state.value.encryption
    }

    /**
     * Calls back a schedule from the composer the draft was reopened in.
     *
     * The draft stays in Drafts either way — a cancelled submission leaves the message exactly as
     * it was — so the composer stays open on it and the user can send, edit or reschedule. What
     * changes is only whether this device still has a promise to keep.
     */
    fun cancelSchedule() {
        val send = _state.value.scheduled ?: return

        viewModelScope.launch {
            runCatching { sendQueue.cancelScheduled(send) }
                .onSuccess { outcome ->
                    _state.update {
                        it.copy(
                            scheduled = null,
                            error =
                                if (outcome == CancelOutcome.AlreadySent) ComposeError.AlreadySent
                                else null,
                        )
                    }
                }
                .onFailure { failure ->
                    _state.update {
                        it.copy(
                            error =
                                ComposeError.CancelFailed(
                                    failure.message
                                        ?: "The scheduled send could not be called back."
                                )
                        )
                    }
                }
        }
    }

    /**
     * Leaves the composer, saving if there is anything worth saving.
     *
     * An empty composer is *discarded* rather than saved: opening the composer, thinking better of
     * it and going back must not leave a blank draft behind, and a reply's quoted original does not
     * count as content the user produced.
     */
    fun close(onClosed: () -> Unit) {
        autosave?.cancel()

        viewModelScope.launch {
            // Read after any save already on its way, for its id: saving without
            // it created a second copy of the draft, and only one was ever thrown
            // away.
            saves.afterSaves { closeAs(_state.value) }

            finish()
            onClosed()
        }
    }

    /** What closing does with the composer as it stood once no save was in flight. */
    private suspend fun closeAs(state: ComposeUiState) {
        when {
            // Saving would put an empty message over the one that could not
            // be opened.
            state.isUnopenable -> Unit
            state.draft.isEmpty(state.quotedHtml) ||
                isUntouched(state.draft, state.signatureHtml, state.quotedHtml) ->
                runCatching { compose.discard(state.draft) }
            else -> {
                // An encrypted message that cannot be encrypted right now is
                // not saved at all: saving it in the clear is the one thing
                // that must not happen to it. What was saved before stays.
                val plan = runCatching { decide() }.getOrNull()
                val current = _state.value

                // Nor saved again when nothing changed: each save of an
                // encrypted draft is a new import, and the old one goes to
                // Trash for nothing.
                val unchanged =
                    plan?.encrypt == true && current.draft.savedSealed && current.isSaved

                val worthSaving =
                    plan != null && !(plan.encrypt && plan.blocked != null) && !unchanged

                // Protected keys are asked for only when there is something to
                // save with them, and a person who declines saves nothing.
                if (plan != null && worthSaving && (!plan.encrypt || compose.openSigningKeys())) {
                    current.draft
                        .outgoing(current.signatureHtml, current.quotedHtml)
                        // Signed when it is sent, not while it is a draft: a signature over a
                        // text that is still being written says nothing.
                        .sealedFor(plan.copy(sign = plan.encrypt), current.identity)
                        ?.let { runCatching { compose.save(it) } }
                }
            }
        }
    }

    fun discard(onDiscarded: () -> Unit) {
        autosave?.cancel()

        viewModelScope.launch {
            // The draft as the last save left it. Read before that save came
            // back, a first save in flight had no id yet: nothing was moved to
            // Trash, and the draft the server then created stayed in Drafts.
            saves.afterSaves { runCatching { compose.discard(_state.value.draft) } }

            finish()
            onDiscarded()
        }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    /** An address line kept text that is not an address; see [ComposeError.NotAnAddress]. */
    fun reportNotAnAddress(text: String) = _state.update {
        it.copy(error = ComposeError.NotAnAddress(text))
    }

    /**
     * Puts the composer back to nothing once the message it held has been dealt with — saved,
     * discarded or handed to the queue.
     *
     * On a phone the composer is a screen of the mail activity rather than a destination of its
     * own, so this ViewModel belongs to the activity and outlives the screen: without this, the
     * next message written in the same session opened on the last one, and a reply opened as the
     * previous message because [open] had already run. The guard in [open] is for a configuration
     * change during one composer, which still keeps everything.
     */
    private fun finish() {
        session++
        opening?.cancel()
        autosave?.cancel()
        keyWatch?.cancel()
        opening = null
        autosave = null
        keyWatch = null
        opened = false
        pristine = null
        _state.value = ComposeUiState()
    }

    // ------------------------------------------------------------------ internals

    private fun edit(change: (ComposeDraft) -> ComposeDraft) {
        _state.update { it.copy(draft = change(it.draft), isSaved = false) }
    }

    /** Takes what a reply or forward has just been filled in with as its untouched state. */
    private fun rememberPristine() {
        val state = _state.value

        pristine = Pristine(state.draft, state.signatureHtml, state.quotedHtml)
    }

    private fun isUntouched(draft: ComposeDraft, signature: String, quote: String): Boolean {
        val opened = pristine ?: return false

        return signature == opened.signature &&
            quote == opened.quote &&
            draft.isUnchangedFrom(opened.draft, quote)
    }

    private fun startBlank(identities: List<SendIdentity>) {
        val identity =
            identities.firstOrNull()
                ?: run {
                    _state.update { it.copy(error = ComposeError.NoIdentity, isLoading = false) }
                    return
                }

        _state.update {
            it.copy(
                draft =
                    ComposeDraft(
                            accountKey = identity.accountKey,
                            identityId = identity.identityId,
                        )
                        .switchingDefaults(null, identity),
                signatureHtml = identity.htmlSignature,
                // An address that always copies somebody shows that it does (#119).
                isShowingCopyFields = identity.bcc.isNotEmpty(),
                isShowingReplyTo = identity.replyTo.isNotEmpty(),
                isLoading = false,
            )
        }
    }

    private suspend fun startReply(identities: List<SendIdentity>, request: ComposeRequest.Reply) {
        val fetched =
            compose.original(request.accountKey, request.emailId)
                ?: run {
                    _state.update {
                        it.copy(error = ComposeError.OriginalUnavailable, isLoading = false)
                    }
                    return
                }

        val (original, _) = quotable(request.accountKey, fetched)

        // Answering from the address the mail was sent to, which the server
        // names -- an alias, or an address at a catch-all domain that is in
        // no list of identities and is added to the picker for this message.
        // Failing that, from the account the message arrived in: replying to
        // a work mail from a private address is a mistake the composer should
        // not make on the user's behalf.
        val identity =
            answering(original, request.accountKey, identities)
                ?: run {
                    _state.update { it.copy(error = ComposeError.NoIdentity, isLoading = false) }
                    return
                }

        val composed =
            DraftComposer.reply(
                original = original,
                mode =
                    if (request.all) DraftComposer.ReplyMode.REPLY_ALL
                    else DraftComposer.ReplyMode.REPLY,
                // The answering account's addresses, so reply-all does not copy
                // the user in on their own reply -- the one being answered from
                // included, which for a catch-all address is in no list. That
                // account's only, as on the web: another account on the same
                // phone is somebody else as far as this conversation knows.
                self =
                    (identities.filter { it.accountKey == identity.accountKey } + identity)
                        .map { it.email }
                        .toSet(),
                attribution = strings.attribution(original),
            )

        _state.update {
            it.copy(
                draft =
                    ComposeDraft(
                            accountKey = identity.accountKey,
                            identityId = identity.identityId,
                            to = composed.to,
                            cc = composed.cc,
                            subject = composed.subject.orEmpty(),
                            inReplyTo = composed.inReplyTo,
                            references = composed.references,
                            // The images the quote shows, by blob id, so they show in the
                            // answer too (#153) rather than as broken pictures.
                            attachments = original.attachments.inlineImagesIn(composed.quotedHtml),
                        )
                        .switchingDefaults(null, identity),
                // Above the quote, which is where [outgoing] puts it. A sign-off
                // under somebody else's message is a sign-off nobody reads.
                kind = MailKind.REPLY,
                signatureHtml = identity.signatureFor(MailKind.REPLY),
                quotedHtml = composed.quotedHtml,
                isShowingCopyFields = composed.cc.isNotEmpty() || identity.bcc.isNotEmpty(),
                isShowingReplyTo = identity.replyTo.isNotEmpty(),
                isLoading = false,
            )
        }

        rememberPristine()
    }

    private suspend fun startForward(
        identities: List<SendIdentity>,
        request: ComposeRequest.Forward,
    ) {
        val fetched =
            compose.original(request.accountKey, request.emailId)
                ?: run {
                    _state.update {
                        it.copy(error = ComposeError.OriginalUnavailable, isLoading = false)
                    }
                    return
                }

        val (original, decrypted) = quotable(request.accountKey, fetched)

        // The same sender a reply would have: a forward of mail that came in
        // for an alias goes out from that alias, as it does in the browser.
        val identity =
            answering(original, request.accountKey, identities)
                ?: run {
                    _state.update { it.copy(error = ComposeError.NoIdentity, isLoading = false) }
                    return
                }

        val isFolded = compose.forwardStartsFolded()
        val composed =
            DraftComposer.forward(original, strings.forwardLabels, strings.date(original))

        _state.update {
            it.copy(
                draft =
                    ComposeDraft(
                            accountKey = identity.accountKey,
                            identityId = identity.identityId,
                            subject = composed.subject.orEmpty(),
                            // The original's own files travel with the forward, by
                            // blob id -- nothing is downloaded to the phone and
                            // re-uploaded to the server it came from. Those of an
                            // encrypted original are inside its ciphertext, so they
                            // come from what was decrypted.
                            attachments =
                                (decrypted?.attachments?.map(compose::outgoingAttachment)
                                    ?: original.attachments.toStagedAttachments(
                                        original.htmlContent
                                    )) +
                                    // And the images its text shows (#153).
                                    original.attachments.inlineImagesIn(composed.quotedHtml),
                        )
                        .switchingDefaults(null, identity),
                kind = MailKind.FORWARD,
                signatureHtml = identity.signatureFor(MailKind.FORWARD),
                quotedHtml = composed.quotedHtml,
                isQuoteExpanded = !isFolded,
                isShowingCopyFields = identity.bcc.isNotEmpty(),
                isShowingReplyTo = identity.replyTo.isNotEmpty(),
                isLoading = false,
            )
        }

        rememberPristine()
    }

    /**
     * [original] as a reply or forward can quote it (#9): decrypted when it is end-to-end
     * encrypted, with what was decrypted beside it. An answer to encrypted mail is encrypted, as in
     * the web app, so the mode is set to on here — and stays on when the original would not open,
     * because the answer is still to somebody who wrote encrypted.
     */
    private suspend fun quotable(
        accountKey: String,
        original: Email,
    ): Pair<Email, DecryptedContent?> {
        if (!original.needsDecryption) return original to null

        _state.update { it.copy(encryptionMode = EncryptionMode.ON) }

        return when (val result = compose.decrypted(accountKey, original)) {
            is DecryptionResult.Opened -> original.withDecrypted(result.content) to result.content
            is DecryptionResult.Failed -> {
                _state.update { it.copy(error = ComposeError.OriginalNotDecrypted) }
                original to null
            }
        }
    }

    /**
     * Who a reply to, or a forward of, [original] is sent as — and makes sure the picker has a row
     * for them.
     *
     * [Email.replySender] is the server's answer. The fallbacks under it are what this did before
     * the server gave one, and still what happens against a plMail that does not: the first
     * identity of the account the message is in, then the first of any.
     */
    private fun answering(
        original: Email,
        accountKey: String,
        identities: List<SendIdentity>,
    ): SendIdentity? {
        val named = original.replySender(accountKey, identities)

        if (named != null) _state.update { it.copy(identities = it.identities.including(named)) }

        return named
            ?: identities.firstOrNull { it.accountKey == accountKey }
            ?: identities.firstOrNull()
    }

    /**
     * Opens on what another app handed over.
     *
     * Closest to [startBlank] of the four: there is no original to fetch and no draft on the server
     * to load, only fields to fill in and an identity to pick. The first identity, because the
     * intent names no account — see [ComposeRequest.Share].
     *
     * The attachments are read from the cache rather than from the intent, and are already there by
     * the time this runs: [SharedAttachmentStore] copied them before the composer was mounted. A
     * directory that has since gone — swept, or reclaimed under storage pressure — yields null and
     * is dropped, which is the only case where the composer opens quieter than it should.
     * Everything else that went wrong is named in [ComposeRequest.Share.tooLarge] and
     * [ComposeRequest.Share.unreadable] and is turned into a message here.
     *
     * The draft is left `isSaved = false`, so the ordinary autosave picks it up three seconds later
     * and uploads the files. That is what eventually retires the local copies: once the save comes
     * back with blob ids, nothing reads them again.
     */
    private fun startShare(identities: List<SendIdentity>, request: ComposeRequest.Share) {
        val identity =
            identities.firstOrNull()
                ?: run {
                    _state.update { it.copy(error = ComposeError.NoIdentity, isLoading = false) }
                    return
                }

        val draft = request.asDraft(identity).switchingDefaults(null, identity)

        _state.update {
            it.copy(
                draft = draft,
                signatureHtml = identity.htmlSignature,
                // Opened when there is something in them, because a share that
                // filled a Cc line the user cannot see is a share that copies
                // somebody in silently.
                isShowingCopyFields = draft.cc.isNotEmpty() || draft.bcc.isNotEmpty(),
                isShowingReplyTo = draft.replyTo.isNotEmpty(),
                error = request.refusal(),
                isLoading = false,
            )
        }
    }

    private suspend fun startEdit(identities: List<SendIdentity>, request: ComposeRequest.Edit) {
        val reopened =
            compose.reopen(request.accountKey, request.emailId)
                ?: run {
                    _state.update {
                        it.copy(error = ComposeError.OriginalUnavailable, isLoading = false)
                    }
                    return
                }
        // The quote and the sign-off come out of the body and are held beside
        // it, as for every other draft, so the editor never rewrites them
        // (#33). The quote first: a plMail signature inside the quoted mail
        // is somebody else's, not this draft's.
        val (aboveQuote, quoted) = Quotes.split(reopened.draft.bodyHtml)
        val (typed, signature) = Signatures.split(aboveQuote)
        val draft = reopened.draft.copy(bodyHtml = typed)

        val encryption = reopened.encryption
        val unopenable =
            encryption == ReopenedEncryption.UNREADABLE ||
                encryption == ReopenedEncryption.SEALED_ON_WEB

        _state.update {
            it.copy(
                draft = draft,
                isShowingReplyTo = draft.replyTo.isNotEmpty(),
                // A forward reopened cannot be told from new mail; a reply names what it answers.
                kind =
                    if (reopened.draft.inReplyTo.isNullOrEmpty()) MailKind.NEW else MailKind.REPLY,
                signatureHtml = signature.orEmpty(),
                quotedHtml = quoted,
                encryptionMode =
                    if (encryption == ReopenedEncryption.OPENED) EncryptionMode.ON
                    else it.encryptionMode,
                // Only a send that was taken back leaves a signed draft (#274), and it is
                // signed again: going out unsigned now would be a change nobody made.
                signingMode =
                    if (encryption == ReopenedEncryption.SIGNED) EncryptionMode.ON
                    else it.signingMode,
                isUnopenable = unopenable,
                error =
                    when (encryption) {
                        ReopenedEncryption.SEALED_ON_WEB -> ComposeError.SealedOnWeb
                        ReopenedEncryption.UNREADABLE -> ComposeError.DraftNotDecrypted
                        else -> it.error
                    },
                // A draft on a catch-all address names an identity the list
                // does not have; without its row the From line would read
                // "unknown" over a draft that is perfectly sendable.
                identities = it.identities.including(reopened.sender),
                scheduled = liveSchedule(request.accountKey, request.emailId),
                isLoading = false,
                isSaved = true,
            )
        }
    }

    /**
     * The schedule this draft is still waiting on, or null.
     *
     * A record whose release time has passed is *confirmed* before it is shown, because the two
     * things it could mean look identical from here: the mail went out on time, or the worker is
     * behind. `EmailSubmission/get` resolves only a completed send, so an answer means the message
     * has left — and offering "cancel this send" over a message already delivered is the exact lie
     * this whole path exists to avoid.
     */
    private suspend fun liveSchedule(accountKey: String, emailId: String): ScheduledSend? {
        val record = scheduled.forDraft(accountKey, emailId) ?: return null

        if (record.isPendingAt(System.currentTimeMillis())) return record

        val released = runCatching { compose.releasedAt(accountKey, emailId) }.getOrNull()

        if (released != null) scheduled.forget(accountKey, emailId)

        return record.takeIf { released == null }
    }

    private suspend fun readSendWindow() {
        val capability = compose.sendWindow(_state.value.draft.accountKey)

        _state.update { it.copy(submission = capability) }
    }

    /**
     * Saves a few seconds after typing stops.
     *
     * Debounced rather than per keystroke: every save is a round trip to someone's home server, and
     * a composer that sent one per character would be both slow and rude. `distinctUntilChanged` on
     * the draft itself means moving the cursor or reopening the Cc field costs nothing.
     */
    private fun watchForAutosave() {
        autosave = viewModelScope.launch {
            _state
                .map {
                    Autosave(
                        it.draft,
                        it.signatureHtml,
                        it.quotedHtml,
                        it.encryption,
                        it.isUnopenable,
                    )
                }
                .distinctUntilChanged()
                .debounce(AUTOSAVE_DELAY_MS)
                .collect { (draft, signature, quote, encryption, unopenable) ->
                    if (unopenable || draft.isEmpty(quote) || isUntouched(draft, signature, quote))
                        return@collect

                    // An encrypted message is saved when the composer closes or
                    // sends, not as it is typed: each save is a new import that
                    // leaves the last one in Trash. And while the recipients'
                    // keys are still being asked about, nobody knows yet whether
                    // a save in the clear would be one it must not get.
                    if (encryption.encrypt || encryption.pending) return@collect

                    val startedIn = session

                    saves.save {
                        runCatching { compose.save(draft.outgoing(signature, quote)) }
                            .onSuccess { saved ->
                                if (session != startedIn) return@onSuccess

                                // The id and the attachment blobs the save
                                // assigned, folded back in without touching
                                // anything the user has typed since -- copying
                                // the whole draft back would undo those
                                // keystrokes.
                                _state.update {
                                    it.copy(
                                        draft =
                                            it.draft.copy(
                                                emailId = saved.emailId,
                                                attachments =
                                                    if (it.draft.attachments == draft.attachments) {
                                                        saved.attachments
                                                    } else {
                                                        it.draft.attachments
                                                    },
                                                savedAttachments = saved.savedAttachments,
                                                savedSealed = saved.savedSealed,
                                                // Cleared by the save, but any left since stay.
                                                leftBehind =
                                                    it.draft.leftBehind.filterNot { left ->
                                                        left in draft.leftBehind
                                                    } + saved.leftBehind,
                                            ),
                                        isSaved = true,
                                        error = null,
                                    )
                                }
                            }
                            .onFailure { failure ->
                                if (session != startedIn) return@onFailure

                                _state.update {
                                    it.copy(
                                        error =
                                            ComposeError.SaveFailed(
                                                failure.message ?: "The draft could not be saved."
                                            )
                                    )
                                }
                            }
                    }
                }
        }
    }

    /**
     * Asks the server about the recipients' keys as they are added (#9), so the chips can show a
     * lock and the composer knows whether the message will be encrypted before Send is tapped.
     *
     * With `lookup`, so the server searches WKD and the key servers for an address it holds no key
     * for. It does that once per address and caches the answer, so asking about the whole list
     * again when one address is added costs it nothing for the others.
     */
    private fun watchRecipientKeys() {
        keyWatch = viewModelScope.launch {
            val rules = compose.encryptionRules()
            _state.update { it.copy(encryptionRules = rules) }

            _state
                .map { state ->
                    Triple(
                        state.draft.accountKey,
                        state.identity?.email,
                        (state.draft.to + state.draft.cc + state.draft.bcc)
                            .mapNotNull { it.email?.trim()?.lowercase() }
                            .distinct()
                            .sorted(),
                    )
                }
                .distinctUntilChanged()
                .debounce(KEY_LOOKUP_DELAY_MS)
                .collectLatest { (accountKey, from, addresses) ->
                    if (from == null) return@collectLatest

                    runCatching {
                        compose.recipientKeys(accountKey, from, addresses, lookUp = true)
                    }
                        .onSuccess { keys -> _state.update { it.copy(recipientKeys = keys) } }
                }
        }
    }

    private data class Pristine(
        val draft: ComposeDraft,
        val signature: String,
        val quote: String,
    )

    private data class Autosave(
        val draft: ComposeDraft,
        val signature: String,
        val quote: String,
        val encryption: EncryptionPlan,
        val unopenable: Boolean,
    )

    private companion object {
        const val AUTOSAVE_DELAY_MS = 3_000L
        const val KEY_LOOKUP_DELAY_MS = 500L

        /** A photo library's timeline, the folder the date bar's months are cursors into. */
        const val TIMELINE = "timeline"
    }
}

/**
 * The draft as the queue is handed it: marked to be encrypted, from the sending address, when
 * [plan] says so. Null when it is to be encrypted and there is no sending address to do it from.
 */
internal fun ComposeDraft.sealedFor(plan: EncryptionPlan, identity: SendIdentity?): ComposeDraft? =
    when {
        !plan.sign -> copy(sealAs = null)
        identity == null -> null
        else -> copy(sealAs = SealAs(identity.email, identity.name, plan.scheme, plan.encrypt))
    }

/**
 * A share as the draft it opens.
 *
 * A free function rather than four lines inside the ViewModel, because it is the whole of what
 * "another app's intent becomes a message" means and it has no collaborators: a request, an
 * identity, and files that are already on disk. That makes it the piece a test can actually hold —
 * the ViewModel around it needs a database, a client pool and a send queue to exist at all.
 *
 * Addresses go through [parseAddresses], which decides what an address is with the same rules as
 * the recipient field, so `Name <address>` and semicolon-separated lists work here for free and an
 * address that would be refused is refused by one set of rules rather than two.
 */
internal fun ComposeRequest.Share.asDraft(identity: SendIdentity): ComposeDraft =
    ComposeDraft(
        accountKey = identity.accountKey,
        identityId = identity.identityId,
        to = to.flatMap { it.parseAddresses() },
        cc = cc.flatMap { it.parseAddresses() },
        bcc = bcc.flatMap { it.parseAddresses() },
        subject = subject,
        // Escaped rather than inserted: shared text is somebody else's, and a
        // page title containing `<b>` must not start rendering as markup in the
        // editor. The signature is not part of it; the composer holds that
        // beside the editor and signs under the shared text on save.
        bodyHtml = text.asBodyHtml(),
        // Anything whose directory has gone is dropped rather than carried as a
        // row pointing at nothing. It is the one case where the composer opens
        // quieter than the share was.
        attachments = attachments.mapNotNull(::stagedAttachment),
    )

/**
 * What to say about the files a share could not take, or null when it took them all.
 *
 * Size first when both happened. There is one error slot on the state and a snackbar shows one
 * message, and of the two this is the one the user can act on — the file exists and is theirs, it
 * simply has to go another way.
 */
internal fun ComposeRequest.Share.refusal(): ComposeError? =
    when {
        tooLarge.isNotEmpty() -> ComposeError.AttachmentsTooLarge(tooLarge, MAX_MEGABYTES)
        unreadable.isNotEmpty() -> ComposeError.AttachmentsUnreadable(unreadable)
        else -> null
    }

/**
 * Plain text as a body the editor can hold.
 *
 * Escaped, then broken at blank lines into paragraphs with single newlines as `<br>` inside them.
 * The shape matters more than it looks: shared text is usually a URL and a title, or a quoted
 * paragraph, and collapsing all of it into one run of `<br>` produces a block the editor cannot be
 * navigated out of sensibly.
 *
 * The escaping is four lines rather than a call to `:core:jmap`'s: that one is `internal` to its
 * own module, and the ways out of that are widening the API of a module this one is not allowed to
 * touch, or copying four lines. Note the order — `&` first, or every entity written after it is
 * escaped a second time.
 */
internal fun String.asBodyHtml(): String {
    val text = replace("\r\n", "\n").replace('\r', '\n').trim()
    if (text.isEmpty()) return ""

    return text.split(Regex("\n{2,}")).joinToString("") { paragraph ->
        "<p>" + paragraph.escapedForHtml().replace("\n", "<br>") + "</p>"
    }
}

private fun String.escapedForHtml(): String =
    replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

/** The message with its quoted original appended, which is the form that is actually sent. */
internal fun ComposeDraft.withQuote(quotedHtml: String): ComposeDraft =
    if (quotedHtml.isBlank()) this else copy(bodyHtml = bodyHtml + quotedHtml)

/**
 * The message as it is saved and sent: what was typed, the sign-off under it, the quote under both.
 *
 * The one place the three are joined, so a save and a send cannot disagree about it.
 * [Signatures.replaceSignature] rather than a plain append, so a body that still carries a marked
 * block of its own is re-signed rather than signed twice.
 */
internal fun ComposeDraft.outgoing(signatureHtml: String, quotedHtml: String): ComposeDraft =
    copy(
            bodyHtml =
                Signatures.replaceSignature(TemplateMarkup.withoutChips(bodyHtml), signatureHtml)
        )
        .withQuote(quotedHtml)

/**
 * The files of a message whose HTML is [html], as a forward carries them: every part the body does
 * not show, Apple Mail's `inline` files without a Content-ID among them (#199).
 */
internal fun List<de.plmail.jmap.mail.EmailBodyPart>.toStagedAttachments(
    html: String?
): List<StagedAttachment> = filterNot {
    it.isShownIn(html)
}
    .mapNotNull { part ->
        val blobId = part.blobId?.value ?: return@mapNotNull null

        StagedAttachment(
            name = part.name.orEmpty().ifBlank { "attachment" },
            type = part.type,
            size = part.size,
            blobId = blobId,
        )
    }

/**
 * The images [html] shows by `cid:` among [this] message's parts (#153), to go with a quote of it:
 * on the server already, so carried by blob id and never downloaded to be sent back.
 */
internal fun List<de.plmail.jmap.mail.EmailBodyPart>.inlineImagesIn(
    html: String
): List<StagedAttachment> = filter {
    it.isInline && !it.cid.isNullOrBlank() && "cid:${it.cid}" in html
}
    .mapNotNull { part ->
        val blobId = part.blobId?.value ?: return@mapNotNull null

        StagedAttachment(
            name = part.name.orEmpty().ifBlank { "image" },
            type = part.type,
            size = part.size,
            blobId = blobId,
            cid = part.cid,
        )
    }
