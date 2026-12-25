package de.plmail.core.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.net.toUri
import dagger.hilt.android.qualifiers.ApplicationContext
import de.plmail.core.database.AccountEntity
import de.plmail.core.database.IdentityEntity
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import de.plmail.core.datastore.CredentialStore
import de.plmail.core.datastore.EncryptionRules
import de.plmail.crypto.EncryptedMessages
import de.plmail.crypto.OpenedPart
import de.plmail.crypto.OutgoingFile
import de.plmail.jmap.client.JmapClient
import de.plmail.jmap.mail.DraftComposer
import de.plmail.jmap.mail.Email
import de.plmail.jmap.mail.EmailAddress
import de.plmail.jmap.mail.EmailBodyPart
import de.plmail.jmap.mail.EmailBodyValue
import de.plmail.jmap.mail.Keyword
import de.plmail.jmap.methods.BlobCopy
import de.plmail.jmap.methods.CANNOT_UNSEND
import de.plmail.jmap.methods.DraftAttachment
import de.plmail.jmap.methods.DraftEmail
import de.plmail.jmap.methods.EmailGet
import de.plmail.jmap.methods.EmailImport
import de.plmail.jmap.methods.EmailPatch
import de.plmail.jmap.methods.EmailSet
import de.plmail.jmap.methods.EmailSubmissionChanges
import de.plmail.jmap.methods.EmailSubmissionGet
import de.plmail.jmap.methods.EmailSubmissionSet
import de.plmail.jmap.methods.FORBIDDEN_FROM
import de.plmail.jmap.methods.IdentityGet
import de.plmail.jmap.methods.ImportedEmail
import de.plmail.jmap.methods.SendHold
import de.plmail.jmap.methods.SetError
import de.plmail.jmap.methods.SubmissionRecord
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.BlobId
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.EmailId
import de.plmail.jmap.protocol.IdentityId
import de.plmail.jmap.protocol.JmapError
import de.plmail.jmap.protocol.MailboxId
import de.plmail.jmap.protocol.RequestBuilder
import de.plmail.jmap.protocol.SubmissionCapability
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Saving, sending and discarding what the composer is holding.
 *
 * Three server behaviours shape everything below, all three established by probing the running
 * server rather than by reading the PHP:
 *
 * 1. **`attachments` on an update is whole-value.** The array sent is the complete set: a part left
 *    out is removed, a part kept is named by the `p-` blobId `Email/get` handed out and costs no
 *    upload. An unresolvable blobId refuses the *whole* patch with `invalidProperties` and writes
 *    nothing — so there is never anything to roll back, and the draft is exactly as it was. This
 *    used to be a silent no-op, which is why saving an attachment once meant recreating the draft
 *    and binning the old one; that machinery is gone.
 * 2. **`destroy` on a draft leaves it in Drafts.** It adds the Trash label and removes Inbox, and a
 *    draft never had Inbox — so a "deleted" draft comes back with `mailboxIds: {drafts, trash}` and
 *    still appears in the Drafts list. Discarding is therefore an explicit mailbox patch.
 * 3. **`identityId` decides the From address.** `EmailSubmission/set` resolves it through the same
 *    list `Identity/get` publishes, so an id the server offered is an id it accepts and an id it
 *    did not is `forbiddenFrom` rather than a mail quietly sent as the account's own address. It
 *    sets the *address* only — the display name still comes from the account, on the web path too.
 */
@Singleton
class ComposeRepository
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val database: PlMailDatabase,
    private val clients: AccountClients,
    private val serverPreferences: ServerPreferencesRepository,
    private val credentials: CredentialStore,
    private val mail: MailRepository,
    private val accounts: AccountsRepository,
    private val sealing: OutgoingEncryption,
    private val decryptor: MessageDecryptor,
    private val decryptedFiles: DecryptedFiles,
    private val projection: FeedProjection,
) : DraftSender, SubmissionDirectory, ReplySource {

    /**
     * Every address the user can send as, across every account.
     *
     * Read from the cache rather than the network so the composer opens with a From row already
     * filled in. [refreshIdentities] keeps it current.
     */
    fun identities(): Flow<List<SendIdentity>> =
        combine(database.identities().observeAll(), accounts.ordered, ::senders)

    /**
     * The same list, resolved once, for a caller with no screen to keep up to date.
     *
     * The notification shade's reply needs to know which address answers and then never hear about
     * it again — see [ReplySource]. Collecting [identities] for that would leave a Room observer
     * open behind a broadcast receiver that is about to stop existing.
     */
    override suspend fun sendingIdentities(): List<SendIdentity> = identities().first()

    /**
     * Re-reads `Identity/get` for every account, in one request.
     *
     * Excluded from push and from delta sync on purpose: identities change only when the user edits
     * their own addresses, and the directory refresh reads them beside the mailboxes anyway. This
     * is for the two moments a stale list is in the way: the From menu's refresh, and a send the
     * server refused for an address it no longer allows. Not the composer opening — that waited on
     * one round trip per account before it drew anything.
     */
    suspend fun refreshIdentities() {
        val client = clients.current() ?: return
        // The same origin the account keys were built from, taken from the
        // stored connection rather than re-derived from a session URL: the
        // session reports whatever host the request arrived on, so a phone on
        // the LAN and the same phone on a VPN would compute two different
        // account keys for one account and the identities would attach to
        // neither of them.
        val server = credentials.connection.first()?.address?.origin ?: return

        client.session().mailAccountIds.chunked(RequestBuilder.DEFAULT_MAX_CALLS).forEach { chunk ->
            val request = RequestBuilder()
            val gets = chunk.map { it to request.add(IdentityGet(AccountId(it.value))) }
            val results = client.send(request)

            // Each account's answer on its own: one that failed keeps the
            // addresses it had rather than taking the others' with it.
            gets.forEach { (accountId, get) ->
                results.resultOrNull(get)?.let {
                    mail.replaceIdentities(StoreKey.account(server, accountId.value), it.list)
                }
            }
        }
    }

    /**
     * The message a reply or forward is built from, with its body, from the cache or the server.
     *
     * The cache first — see [cachedOriginal] for when it can answer — because this stands between
     * tapping Reply and seeing the composer.
     */
    override suspend fun original(accountKey: String, emailId: String): Email? {
        database.cachedOriginal(accountKey, emailId)?.let {
            return it
        }

        val account = database.accounts().byUid(accountKey) ?: return null
        val client = clients.forAccount(accountKey) ?: return null

        val request = RequestBuilder()
        val get =
            request.add(
                EmailGet(
                    accountId = AccountId(account.accountId),
                    ids = listOf(EmailId(emailId)),
                    // With `replyFrom`: every caller of this is about to write
                    // an answer, a forward or the draft itself, and that is
                    // the server saying who it is from.
                    properties = EmailGet.REPLY_PROPERTIES,
                    fetchTextBodyValues = true,
                    fetchHtmlBodyValues = true,
                )
            )

        return client.send(request).result(get).list.firstOrNull()
    }

    /**
     * Reopens a draft that is already on the server.
     *
     * Its attachments come back as blob ids rather than as files to pick again, which is what makes
     * "undo send, change a word, send" cost nothing and re-upload nothing.
     */
    suspend fun loadDraft(accountKey: String, emailId: String): ComposeDraft? =
        reopen(accountKey, emailId)?.draft

    /**
     * [loadDraft], with the sender the draft is on when that is not one of the listed identities.
     *
     * The server names the identity a draft is written from in `replyFrom`, and that is taken
     * first: it is the only way a draft sent from a catch-all address — held, called back with
     * undo, reopened — comes back on that address, since no entry of `Identity/get` matches it.
     * [ReopenedDraft.sender] carries it for the picker, which would otherwise have no row for the
     * id the draft names.
     */
    suspend fun reopen(accountKey: String, emailId: String): ReopenedDraft? {
        val email = original(accountKey, emailId) ?: return null
        val known = database.identities().forAccount(accountKey)

        // Without the server's answer: matched on the address the draft
        // already carries rather than taking the first of the account's
        // identities. Now that there is one identity per sendable alias, "the
        // first" is the primary — so reopening a draft written from an alias
        // and saving it again would silently move it back to the main address.
        val from = email.from.firstOrNull()?.email?.trim()?.lowercase()
        val named = email.replyFrom
        val identity =
            named?.id?.value
                ?: known.firstOrNull { it.email.trim().lowercase() == from }?.identityId
                ?: known.firstOrNull()?.identityId
                ?: return null

        val sender =
            named
                ?.takeIf { known.none { listed -> listed.identityId == it.id.value } }
                ?.let {
                    SendIdentity(
                        accountKey = accountKey,
                        accountName = database.accounts().byUid(accountKey)?.name.orEmpty(),
                        identityId = it.id.value,
                        name = it.name,
                        email = it.email,
                        htmlSignature = it.htmlSignature,
                        replyHtmlSignature = it.replyHtmlSignature,
                        replyTo = it.replyTo.orEmpty().mapNotNull { address -> address.email },
                        takesReplyTo = it.replyToInherited != null,
                    )
                }

        val plain = draft(accountKey, emailId, identity, email)

        if (email.sealedDraft) {
            return ReopenedDraft(plain, sender, ReopenedEncryption.SEALED_ON_WEB)
        }
        // Signed (#274) and readable, but still a message built and imported whole: the server
        // sends that one, whatever is patched into the draft. So it is replaced, not patched.
        if (!email.needsDecryption) {
            return if (email.cryptoType == null) ReopenedDraft(plain, sender)
            else ReopenedDraft(plain.copy(savedSealed = true), sender, ReopenedEncryption.SIGNED)
        }

        // An encrypted draft this device (or another) imported: the text is
        // in the ciphertext, encrypted to the person's own key among others.
        val content =
            (decrypted(accountKey, email) as? DecryptionResult.Opened)?.content
                ?: return ReopenedDraft(plain, sender, ReopenedEncryption.UNREADABLE)
        val files = content.attachments.map(::outgoingAttachment)

        return ReopenedDraft(
            plain.copy(
                subject =
                    content.subject
                        ?: email.subject
                            .orEmpty()
                            .takeUnless {
                                EncryptedMessages.isPlaceholderSubject(it)
                            }
                            .orEmpty(),
                bodyHtml = content.html.withSignatureMarker(),
                attachments = files,
                savedAttachments = files,
                savedSealed = true,
            ),
            sender,
            ReopenedEncryption.OPENED,
        )
    }

    /**
     * What the server knows about the keys of [addresses], for a message from [from] (#9). See
     * [OutgoingEncryption.keysFor]; throws when the server cannot be asked.
     */
    suspend fun recipientKeys(
        accountKey: String,
        from: String,
        addresses: List<String>,
        lookUp: Boolean,
    ): RecipientKeys {
        val account = database.accounts().byUid(accountKey) ?: return RecipientKeys.Unavailable

        return sealing.keysFor(account.accountId, from, addresses, lookUp)
    }

    /** See [OutgoingEncryption.setPolicy]. */
    suspend fun setRecipientPolicy(email: String, encrypt: String): String =
        sealing.setPolicy(email, encrypt)

    /** How the person wants mail encrypted and signed, as last read from the server (#274). */
    suspend fun encryptionRules(): EncryptionRules = serverPreferences.current().encryption

    /** See [OutgoingEncryption.openKeys]. */
    suspend fun openSigningKeys(): Boolean = sealing.openKeys()

    /**
     * [email], an end-to-end encrypted message, decrypted: the original of a reply or forward, or a
     * draft being reopened.
     */
    suspend fun decrypted(accountKey: String, email: Email): DecryptionResult =
        decryptor.open(accountKey, email.blobId?.value, email.from.firstOrNull()?.email)

    /**
     * A decrypted file as an attachment of a new message: written where the send queue can read it
     * again after the composer has gone, and named by that file.
     */
    fun outgoingAttachment(part: OpenedPart): StagedAttachment {
        val file = decryptedFiles.writeOutgoing(part)

        return StagedAttachment(
            name = file.name,
            type = part.type,
            size = part.bytes.size.toLong(),
            uri = Uri.fromFile(file).toString(),
        )
    }

    private fun draft(
        accountKey: String,
        emailId: String,
        identity: String,
        email: Email,
    ): ComposeDraft =
        ComposeDraft(
            accountKey = accountKey,
            identityId = identity,
            to = email.to,
            cc = email.cc,
            bcc = email.bcc,
            replyTo = email.replyTo,
            subject = email.subject.orEmpty(),
            bodyHtml = email.htmlContent ?: email.textContent.orEmpty(),
            inReplyTo = email.inReplyTo,
            references = email.references,
            attachments = email.attachments.toStaged(),
            emailId = emailId,
            savedAttachments = email.attachments.toStaged(),
        )

    /**
     * Writes the draft to the server and returns it carrying its id.
     *
     * Autosave calls this on a debounce; the send path calls it once more before submitting, so the
     * mail exists in Drafts before anything can go wrong with the submission.
     *
     * A draft that has never been saved is created; everything else is a patch, **attachments
     * included**. The attachment array is only sent when the set has actually changed — it is
     * whole-value, so re-stating a dozen blob ids on every keystroke would be pure cost, and an
     * absent key means "leave them alone".
     */
    // An image taken out of the text is taken out of the message (#153).
    override suspend fun save(draft: ComposeDraft): ComposeDraft =
        saveWhole(draft.withoutUnusedImages())

    /**
     * [saveHere], for a draft that may have moved accounts (#178): its attachments still in the old
     * account are copied over first, and the drafts it left behind are cleared away after.
     */
    private suspend fun saveWhole(draft: ComposeDraft): ComposeDraft {
        val saved = saveHere(bringAttachmentsAlong(draft))

        if (saved.leftBehind.isEmpty()) return saved

        // After the save and never before it: until the message is in its new
        // account, the old draft is the only copy of it. One that cannot be
        // cleared now is tried again on the next save.
        val remaining =
            saved.leftBehind.filterNot { left ->
                runCatching { discardDraft(left.accountKey, left.emailId) }.isSuccess
            }

        return saved.copy(leftBehind = remaining)
    }

    /**
     * Copies attachments whose blobs are in another of the user's accounts into [draft]'s (#178):
     * `Blob/copy` on the server, so nothing passes through the phone. A server without it gets them
     * downloaded from the one account and uploaded to the other instead.
     */
    private suspend fun bringAttachmentsAlong(draft: ComposeDraft): ComposeDraft {
        val stranded = draft.strandedAttachments
        if (stranded.isEmpty()) return draft

        val client =
            clients.forAccount(draft.accountKey) ?: error("There is no connection to this server.")
        val to =
            AccountId(
                database.accounts().byUid(draft.accountKey)?.accountId
                    ?: error("This account is no longer connected.")
            )

        val moved = mutableMapOf<StagedAttachment, String>()

        stranded
            .groupBy { it.blobAccountKey!! }
            .forEach { (home, attachments) ->
                val from =
                    AccountId(
                        database.accounts().byUid(home)?.accountId
                            ?: error(
                                "\"${attachments.first().name}\" is in an account that is no " +
                                    "longer connected. Attach it again."
                            )
                    )

                val copies = copyBlobs(client, from, to, attachments.mapNotNull { it.blobId })

                attachments.forEach { attachment ->
                    moved[attachment] =
                        copies[attachment.blobId] ?: reupload(client, from, to, attachment)
                }
            }

        return draft.copy(
            attachments =
                draft.attachments.map { attachment ->
                    moved[attachment]?.let { attachment.copy(blobId = it, blobAccountKey = null) }
                        ?: attachment
                }
        )
    }

    /** `Blob/copy`'s answer, or nothing from a server that does not have it. */
    private suspend fun copyBlobs(
        client: JmapClient,
        from: AccountId,
        to: AccountId,
        blobIds: List<String>,
    ): Map<String, String> {
        val request = RequestBuilder(using = listOf(Capability.CORE))
        val copy = request.add(BlobCopy(from, to, blobIds))

        return try {
            client.send(request).result(copy).copied.orEmpty()
        } catch (failure: JmapError.MethodFailed) {
            if (failure.type == "unknownMethod") emptyMap() else throw failure
        }
    }

    /**
     * The slow way round, for a blob `Blob/copy` did not copy: down from one account, up to the
     * other.
     */
    private suspend fun reupload(
        client: JmapClient,
        from: AccountId,
        to: AccountId,
        attachment: StagedAttachment,
    ): String {
        val blobId = attachment.blobId ?: error("\"${attachment.name}\" is not on the server.")
        val out = ByteArrayOutputStream()

        try {
            client.download(from, blobId, attachment.name, attachment.type, out)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            error(
                "\"${attachment.name}\" could not be brought over from the other account. " +
                    "Attach it again. (${failure.message})"
            )
        }

        return client.upload(out.toByteArray(), attachment.type, to).blobId
    }

    private suspend fun saveHere(draft: ComposeDraft): ComposeDraft {
        val account =
            database.accounts().byUid(draft.accountKey)
                ?: error("This account is no longer connected.")
        val client =
            clients.forAccount(draft.accountKey) ?: error("There is no connection to this server.")

        val accountId = AccountId(account.accountId)

        draft.sealAs?.let { from ->
            return saveSealed(client, accountId, draft, from)
        }

        if (draft.savedSealed) {
            // The draft on the server is encrypted and this save is not to
            // be: a plain draft replaces it, written from scratch, and the
            // encrypted one goes to Trash.
            val replaced = draft.emailId
            val saved =
                save(
                    draft.copy(emailId = null, savedAttachments = emptyList(), savedSealed = false)
                )

            replaced?.let { runCatching { moveToTrash(client, accountId, draft.accountKey, it) } }

            return saved
        }

        if (draft.needsCreate) {
            val uploaded = upload(client, accountId, draft.attachments, draft.imageSize)
            val created = create(client, accountId, draft, uploaded)
            val attached =
                readBack(client, accountId, created).keepingOriginals(draft.attachments, draft)

            return draft.copy(
                emailId = created,
                attachments = attached,
                savedAttachments = attached,
            )
        }

        if (!draft.attachmentsChanged) {
            update(client, accountId, draft, attachments = null)
            return draft
        }

        val uploaded = upload(client, accountId, draft.attachments, draft.imageSize)

        update(client, accountId, draft, attachments = uploaded)

        val attached =
            readBack(client, accountId, draft.emailId!!).keepingOriginals(draft.attachments, draft)

        return draft.copy(attachments = attached, savedAttachments = attached)
    }

    /**
     * Saves an end-to-end encrypted draft (#9, phase 4), or a signed message about to be sent
     * (#274): the whole message built here, uploaded, and imported into Drafts.
     *
     * The server cannot patch what it cannot read, so there is no update: each save is a new import
     * and the draft it replaces goes to Trash. That is also why the composer saves an encrypted
     * draft when it closes and when it sends, not as the person types — every save would leave a
     * copy in Trash.
     *
     * The import names every key the message is encrypted to, and the server refuses it unless
     * those are each recipient's current key; the send checks the same again. Either way nothing
     * leaves that a recipient cannot read.
     */
    private suspend fun saveSealed(
        client: JmapClient,
        accountId: AccountId,
        draft: ComposeDraft,
        from: SealAs,
    ): ComposeDraft {
        // Any mailbox of the account will do: the server files a `$draft`
        // import under Drafts whatever this names, but refuses an empty set.
        // Drafts when this device knows it; a freshly paired one may not yet.
        val drafts =
            binding(draft.accountKey, DRAFTS_ROLE)
                ?: database.mailboxes().forAccount(draft.accountKey).firstOrNull()?.let {
                    MailboxId(it.mailboxId)
                }
                ?: error("This account's mailboxes have not been loaded yet. Try again shortly.")

        val files =
            draft.attachments.map { attachment ->
                val content = contentOf(client, accountId, attachment)
                // A picked image at the chosen size (#100); one only on the server stays as it is.
                val scaled =
                    if (attachment.uri != null) scaled(content, attachment, draft.imageSize)
                    else null

                OutgoingFile(
                    scaled?.name ?: attachment.originalName,
                    scaled?.type ?: attachment.originalType,
                    scaled?.bytes ?: content,
                    cid = attachment.cid,
                )
            }

        val sealed = sealing.seal(client, accountId, draft, from, files, encryptionRules())
        val blob = client.upload(sealed.raw, MESSAGE_TYPE, accountId)

        val request = RequestBuilder(listOf(Capability.CORE, Capability.MAIL, Capability.KEYS))
        val import =
            request.add(
                EmailImport(
                    accountId = accountId,
                    emails =
                        mapOf(
                            CREATION_ID to
                                ImportedEmail(
                                    blobId = BlobId(blob.blobId),
                                    mailboxIds = listOf(drafts),
                                    keywords = setOf(Keyword.DRAFT.wire, Keyword.SEEN.wire),
                                    fingerprints = sealed.fingerprints,
                                    signer = sealed.signer,
                                )
                        ),
                )
            )

        val result = client.send(request).result(import)

        result.notCreated[CREATION_ID]?.let { failure ->
            // `forbidden` names `fingerprints`: a recipient's current key is not
            // among them, which after the lookup a moment ago means it changed.
            // A signed one names none: there it is the sender's own key or certificate.
            if (failure.type == "forbidden") {
                throw if (from.encrypt) EncryptionRefused.KeysChanged
                else EncryptionRefused.SignerRefused
            }

            error(
                failure.description ?: failure.type.ifBlank { "The server refused to save this." }
            )
        }

        val created =
            result.created[CREATION_ID]?.id?.takeIf { it.isNotBlank() }
                ?: error("The server saved the draft without telling us its id.")

        draft.emailId?.let { runCatching { moveToTrash(client, accountId, draft.accountKey, it) } }

        return draft.copy(
            emailId = created,
            savedAttachments = draft.attachments,
            savedSealed = true,
        )
    }

    /**
     * [bytes], the original of [attachment], at [size] (#100); null where they go as they are. A
     * photo that fails to scale is sent as it is rather than not at all.
     */
    private suspend fun scaled(
        bytes: ByteArray,
        attachment: StagedAttachment,
        size: ImageSize,
    ): ScaledImage? {
        val side = size.maxSide ?: return null

        return withContext(Dispatchers.Default) {
            runCatching {
                ImageScaler.scale(
                    bytes,
                    attachment.originalType,
                    attachment.originalName,
                    side,
                )
            }
                .getOrNull()
        }
    }

    /**
     * What [attachments] come to at [size] (#100), for the composer to show beside the choice: each
     * image scaled to learn its size, the rest as they are. Images whose file is gone count as they
     * were.
     */
    suspend fun sizeAt(attachments: List<StagedAttachment>, size: ImageSize): Long =
        attachments.sumOf { attachment ->
            if (attachment.uri == null || !ImageScaler.isScalable(attachment.originalType)) {
                return@sumOf attachment.size
            }

            val bytes =
                withContext(Dispatchers.IO) { bytesOf(attachment) } ?: return@sumOf attachment.size

            scaled(bytes, attachment, size)?.bytes?.size?.toLong() ?: bytes.size.toLong()
        }

    /**
     * The bytes of an attachment going into an encrypted message: a picked file, a decrypted one,
     * or one on a draft already on the server, downloaded — the ciphertext has to carry it.
     */
    private suspend fun contentOf(
        client: JmapClient,
        accountId: AccountId,
        attachment: StagedAttachment,
    ): ByteArray {
        attachment.uri?.let { _ ->
            return bytesOf(attachment)
                ?: error(
                    "\"${attachment.name}\" could not be read. It may have been moved or " +
                        "deleted since you attached it."
                )
        }

        val blobId = attachment.blobId ?: error("\"${attachment.name}\" is not on this device.")
        val out = ByteArrayOutputStream()
        client.download(accountId, blobId, attachment.name, attachment.type, out)

        return out.toByteArray()
    }

    /**
     * Submits a draft that is already saved, now or at [hold].
     *
     * Separate from [save] so the draft is on the server before anything asks for it to leave: the
     * worst case of a failure here is a message still in Drafts, which is what the user would
     * expect to find.
     *
     * The returned [Submitted] carries the server's own `sendAt`, which is the only trustworthy
     * release time — a `HOLDFOR` is counted from when the request arrived, and a phone whose clock
     * is fast would otherwise promise a moment that has not happened.
     */
    override suspend fun submit(draft: ComposeDraft, hold: SendHold?): Submitted {
        val emailId = draft.emailId ?: error("This message has not been saved yet.")
        val account =
            database.accounts().byUid(draft.accountKey)
                ?: error("This account is no longer connected.")
        val client =
            clients.forAccount(draft.accountKey) ?: error("There is no connection to this server.")

        val request = RequestBuilder(Capability.USING_MAIL_SUBMISSION)
        val submission =
            request.add(
                EmailSubmissionSet.send(
                    accountId = AccountId(account.accountId),
                    emailId = EmailId(emailId),
                    identityId = IdentityId(draft.identityId),
                    drafts = binding(draft.accountKey, DRAFTS_ROLE),
                    sent = binding(draft.accountKey, SENT_ROLE),
                    hold = hold,
                )
            )

        val result = client.send(request).result(submission)

        result.failure?.let { failure -> throw refusal(draft, failure) }

        val created = result.submission

        return Submitted(
            submissionId = created?.id?.takeIf { it.isNotBlank() } ?: emailId,
            sendAt = created?.sendAt,
        )
    }

    /**
     * Declines a send the server has not released yet.
     *
     * Not an error path: a cancel that arrives too late is an ordinary outcome of a race the user
     * started, and [CancelOutcome.AlreadySent] is what says so honestly. Anything else — a
     * connection that failed, a server that refused for a reason this client did not anticipate —
     * is thrown, because "cancelled" must never be shown for a message that is on its way.
     *
     * A successful cancel leaves the draft in Drafts.
     *
     * ## The server's `updated` is advisory, and this is why it is checked
     *
     * plMail's *web* cancel became atomic in v0.0.35: `MessageRepository::cancelSend()` is one
     * conditional `UPDATE … WHERE send_claimed_at IS NULL AND sent_at IS NULL` and it reports
     * whether it won, so the browser now says "too late, already sent" instead of confirming a
     * cancellation that did not happen. **`EmailSubmissionSetMethod` was not given the same
     * treatment.** It is a plain ORM write with no claim guard, so it answers `updated` for a
     * submission the send worker has already claimed and is delivering — and the mail goes out
     * under a message this app has just told the user was called back.
     *
     * So the set is treated as a request and `EmailSubmission/get` as the answer. That read is the
     * one the reconciler already relies on and its behaviour is probed rather than assumed — see
     * [ScheduledSendReconciler]: a cancelled submission comes back `canceled`, keeping its
     * `sendAt`. Anything else that still resolves means the mail is on its way, which is
     * [CancelOutcome.AlreadySent] — the same outcome the server's own `cannotUnsend` produces, and
     * a state the user can act on.
     *
     * A confirmation that cannot be *fetched* is not treated as a failure. `notFound` is what an
     * older plMail answers for a cancelled submission, having no row to hold the state, and a read
     * that throws is a connection that dropped after a write the server accepted. Neither is
     * evidence the mail went, and reporting "already sent" for a cancel that worked would be the
     * same lie in the other direction.
     */
    override suspend fun cancel(accountKey: String, submissionId: String): CancelOutcome {
        val account =
            database.accounts().byUid(accountKey) ?: error("This account is no longer connected.")
        val client =
            clients.forAccount(accountKey) ?: error("There is no connection to this server.")

        val request = RequestBuilder(Capability.USING_MAIL_SUBMISSION)
        val set = request.add(EmailSubmissionSet.cancel(AccountId(account.accountId), submissionId))

        val result = client.send(request).result(set)

        result.updateFailure?.let { failure ->
            if (failure.type == CANNOT_UNSEND) return CancelOutcome.AlreadySent

            error(
                failure.description
                    ?: failure.type.ifBlank { "The server refused to cancel this send." }
            )
        }

        // Swallowed rather than propagated: see above. The write was accepted,
        // and a read that fails afterwards says nothing about whether it stuck.
        val confirmed = runCatching { releasedAt(accountKey, submissionId) }.getOrNull()

        return if (confirmed != null && !confirmed.isCanceled) CancelOutcome.AlreadySent
        else CancelOutcome.Cancelled
    }

    /**
     * What the server says this submission is doing, or null when it has never heard of it.
     *
     * **This used to be able to say only one thing.** A held submission and a cancelled one both
     * answered `notFound`, so a record coming back meant "it went" and nothing else. It now reports
     * all three states, which is why the caller has to read [SubmissionRecord.undoStatus] rather
     * than treat a non-null answer as a completed send — and why null no longer means "cancelled or
     * held or failed" but only "never submitted, or an older plMail".
     */
    override suspend fun releasedAt(accountKey: String, submissionId: String): SubmissionRecord? =
        submissions(accountKey, listOf(submissionId)).found.firstOrNull()

    override suspend fun accountKeys(): List<String> = database.accounts().all().map { it.uid }

    override suspend fun submissions(
        accountKey: String,
        ids: List<String>,
    ): SubmissionSnapshot {
        if (ids.isEmpty()) return SubmissionSnapshot()

        val account = database.accounts().byUid(accountKey) ?: return SubmissionSnapshot()
        val client = clients.forAccount(accountKey) ?: return SubmissionSnapshot()

        val request = RequestBuilder(Capability.USING_MAIL_SUBMISSION)
        val get = request.add(EmailSubmissionGet(AccountId(account.accountId), ids))
        val result = client.send(request).result(get)

        return SubmissionSnapshot(found = result.list, notFound = result.notFound)
    }

    override suspend fun submissionChanges(
        accountKey: String,
        sinceState: String,
    ): SubmissionDelta {
        val account =
            database.accounts().byUid(accountKey) ?: return SubmissionDelta(newState = sinceState)
        val client = clients.forAccount(accountKey) ?: return SubmissionDelta(newState = sinceState)

        val request = RequestBuilder(Capability.USING_MAIL_SUBMISSION)
        val changes = request.add(EmailSubmissionChanges(AccountId(account.accountId), sinceState))
        val result = client.send(request).result(changes)

        return SubmissionDelta(
            newState = result.newState.ifBlank { sinceState },
            changed = result.changed,
            hasMore = result.hasMoreChanges,
        )
    }

    /**
     * Subjects for messages this device did not compose.
     *
     * `Email/get` for the one property the scheduled-send bar draws. A message the account can no
     * longer see is simply absent from the map; the bar has a name for that already.
     */
    override suspend fun subjects(
        accountKey: String,
        emailIds: List<String>,
    ): Map<String, String> {
        if (emailIds.isEmpty()) return emptyMap()

        val account = database.accounts().byUid(accountKey) ?: return emptyMap()
        val client = clients.forAccount(accountKey) ?: return emptyMap()

        val request = RequestBuilder()
        val get =
            request.add(
                EmailGet(
                    accountId = AccountId(account.accountId),
                    ids = emailIds.map(::EmailId),
                    properties = listOf("id", "subject"),
                )
            )

        return client
            .send(request)
            .result(get)
            .list
            .mapNotNull { email ->
                email.subject?.takeIf { it.isNotBlank() }?.let { email.id.value to it }
            }
            .toMap()
    }

    /**
     * How far ahead this account will let a send be scheduled, from the session.
     *
     * Zero hides the feature. Read per account rather than per server because that is where RFC
     * 8621 puts it — and because a login that reaches two mailboxes can genuinely have two answers.
     */
    suspend fun sendWindow(accountKey: String): SubmissionCapability {
        val account = database.accounts().byUid(accountKey) ?: return SubmissionCapability()
        val client = clients.forAccount(accountKey) ?: return SubmissionCapability()

        return runCatching { client.session().submission(AccountId(account.accountId)) }
            .getOrDefault(SubmissionCapability())
    }

    override suspend fun undoWindow(): UndoWindow =
        UndoWindow.of(serverPreferences.current().undoSendSeconds)

    /** Whether a forward starts with the original folded away, as the person has it on the web. */
    suspend fun forwardStartsFolded(): Boolean = serverPreferences.current().forwardQuoteFolded

    /**
     * The domains each account may write from any address of (#246), by account key. Read from the
     * session; an account without any, or a server that does not say, is left out.
     */
    suspend fun catchAllDomains(): Map<String, List<String>> {
        val session =
            try {
                clients.current()?.session()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } ?: return emptyMap()

        return database
            .accounts()
            .all()
            .associate { it.uid to session.catchAllDomains(AccountId(it.accountId)).orEmpty() }
            .filterValues { it.isNotEmpty() }
    }

    /**
     * Whether this account's undo window can be the server's hold.
     *
     * The ceiling has to cover the window itself, which on any plMail built since the scheduling
     * batch it does by four orders of magnitude — but reading it is what makes the fallback real
     * rather than dead code, and an instance that switched delayed send off has to keep sending.
     */
    override suspend fun submissionMode(accountKey: String, holdSeconds: Long): SubmissionMode {
        val capability = sendWindow(accountKey)

        return if (capability.supportsHoldFor && capability.maxDelayedSend >= holdSeconds) {
            SubmissionMode.SERVER_HOLD
        } else {
            SubmissionMode.LOCAL_DELAY
        }
    }

    /**
     * A refused submission, as a sentence naming what the user actually chose.
     *
     * `forbiddenFrom` is the one worth translating rather than passing through: it means the alias
     * in the From row is not one this account may send as — a stale `Identity/get` list, or an
     * alias deleted on the web since the composer opened — and the server's own wording names an
     * id, which is not a thing anybody picked. The list is re-read in the same breath so the picker
     * stops offering it.
     */
    private suspend fun refusal(draft: ComposeDraft, failure: SetError): Throwable {
        if (failure.type != FORBIDDEN_FROM) {
            return IllegalStateException(
                failure.description ?: failure.type.ifBlank { "The server refused to send this." }
            )
        }

        val address =
            database
                .identities()
                .forAccount(draft.accountKey)
                .firstOrNull { it.identityId == draft.identityId }
                ?.email

        runCatching { refreshIdentities() }

        return IllegalStateException(
            if (address == null) {
                "This account may not send as the address you chose. Pick another and try again."
            } else {
                "This account may not send as \"$address\" any more. Pick another address and " +
                    "try again."
            }
        )
    }

    /**
     * Throws the draft away.
     *
     * An explicit move, never `Email/set` `destroy` — reason (2) at the top of this file.
     * Destroying a draft adds Trash without removing Drafts, so the discarded message stays in the
     * Drafts list and looks like a discard that did nothing.
     *
     * The cached copy goes too, for the reason [forgetLocally] gives.
     */
    suspend fun discard(draft: ComposeDraft) {
        val emailId = draft.emailId ?: return
        val account = database.accounts().byUid(draft.accountKey) ?: return
        val client = clients.forAccount(draft.accountKey) ?: return

        moveToTrash(client, AccountId(account.accountId), draft.accountKey, emailId)

        forgetLocally(draft.accountKey, emailId)
    }

    /**
     * [discard] for a draft the composer does not hold: one listed in a conversation, thrown away
     * from the reader.
     *
     * The cached copy goes too, for the reason [forgetLocally] gives. Thrown when the server could
     * not be asked, so the reader can say so.
     */
    suspend fun discardDraft(accountKey: String, emailId: String) {
        val account =
            database.accounts().byUid(accountKey)
                ?: error("This account is no longer on the phone.")
        val client =
            clients.forAccount(accountKey) ?: error("There is no connection to this server.")

        moveToTrash(client, AccountId(account.accountId), accountKey, emailId)

        forgetLocally(accountKey, emailId)
    }

    /**
     * Takes a discarded draft out of the cache and out of every list showing it.
     *
     * **The lists, not only the message.** They read `feed_entries`, and deleting the message row
     * left the conversation's row there: the draft stayed in Drafts — from the composer, where the
     * cache was not touched at all, and from the reader, where only the message went — until the
     * next sync came round to it. Without push that is up to fifteen minutes of a delete that looks
     * like it did nothing. Archive, trash and spam have always taken their row out on the spot
     * (`MailActions.applyLocally`); a discarded draft never did.
     *
     * The conversation's labels are recomputed from the messages left, then the conversation goes
     * through [FeedProjection.reconcile], the same decision the sync makes, rather than a row being
     * deleted by hand: a reply drafted inside a conversation leaves Drafts and stays in the inbox,
     * and a draft that was the whole conversation leaves every list. The next sync brings the
     * message back as it now is on the server, in Trash.
     */
    private suspend fun forgetLocally(accountKey: String, emailId: String) {
        val uid = StoreKey.objectKey(accountKey, emailId)
        val threadId = database.emails().byUid(uid)?.threadId

        database.emails().delete(listOf(uid))

        if (threadId == null) return

        mail.refreshLabelsOf(accountKey, threadId)
        projection.reconcile(accountKey, setOf(threadId))
    }

    /** Reads the bytes of a picked file. Null when the URI has been revoked since it was staged. */
    private fun bytesOf(attachment: StagedAttachment): ByteArray? {
        val uri = attachment.uri ?: return null

        return runCatching {
            context.contentResolver.openInputStream(uri.toUri())?.use { it.readBytes() }
        }
            .getOrNull()
    }

    /**
     * Describes a picked file without reading it.
     *
     * The name and size come from the provider rather than the URI: a content URI's last path
     * segment is an opaque id on most providers, so a document called "Rechnung.pdf" would be
     * attached as "1000000042".
     */
    fun describe(uri: Uri): StagedAttachment {
        val type = context.contentResolver.getType(uri) ?: "application/octet-stream"

        val described = runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null

                val nameColumn =
                    cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf {
                        it >= 0
                    }
                val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }

                val name = nameColumn?.let { cursor.getString(it) }
                val size =
                    sizeColumn?.takeIf { !cursor.isNull(it) }?.let { cursor.getLong(it) } ?: 0L

                name to size
            }
        }
            .getOrNull()

        return StagedAttachment(
            name = described?.first?.takeIf { it.isNotBlank() } ?: FALLBACK_NAME,
            type = type,
            size = described?.second ?: 0L,
            uri = uri.toString(),
        )
    }

    /**
     * Whether the server keeps a draft's Reply-To (#264): it says so on the account's addresses.
     */
    private suspend fun keepsReplyTo(accountKey: String): Boolean =
        database.identities().forAccount(accountKey).any { it.replyToInherited != null }

    /**
     * Whether a save may name the draft's identity. See
     * [de.plmail.jmap.protocol.Session.draftsKeepIdentity].
     *
     * A session that cannot be read counts as no. The save is about to make its own request and
     * will report an unreachable server in its own words; what must not happen is a guess that
     * turns a save an older server would have accepted into one it refuses.
     */
    private suspend fun keepsIdentity(client: JmapClient, accountId: AccountId): Boolean =
        runCatching {
            client.session().draftsKeepIdentity(accountId)
        }
        .getOrDefault(false)

    private suspend fun create(
        client: JmapClient,
        accountId: AccountId,
        draft: ComposeDraft,
        attachments: List<DraftAttachment>,
    ): String {
        val request = RequestBuilder()
        val set =
            request.add(
                EmailSet(
                    accountId = accountId,
                    create =
                        mapOf(
                            CREATION_ID to
                                draft.toWire(attachments, keepsIdentity(client, accountId))
                        ),
                )
            )

        val result = client.send(request).result(set)

        result.notCreated.values.firstOrNull()?.let { failure ->
            error(
                failure.description ?: failure.type.ifBlank { "The server refused to save this." }
            )
        }

        return result.created[CREATION_ID]?.id?.value
            ?: error("The server saved the draft without telling us its id.")
    }

    private suspend fun update(
        client: JmapClient,
        accountId: AccountId,
        draft: ComposeDraft,
        attachments: List<DraftAttachment>?,
    ) {
        val request = RequestBuilder()
        val set =
            request.add(
                EmailSet(
                    accountId = accountId,
                    update =
                        mapOf(
                            EmailId(draft.emailId!!) to
                                draft.toPatch(
                                    attachments,
                                    keepsIdentity(client, accountId),
                                    withReplyTo = keepsReplyTo(draft.accountKey),
                                )
                        ),
                )
            )

        val result = client.send(request).result(set)

        // `Email/set` reports per-message refusals inside a perfectly successful
        // 200. An autosave that ignored them would show "Saved" over a draft the
        // server had rejected.
        result.notUpdated.values.firstOrNull()?.let { failure ->
            // A patch carrying attachments is refused whole — subject, body and
            // all — when one blob cannot be resolved, and nothing is written. So
            // there is no rollback to do and no partial save to explain; what
            // the user needs is the name of the problem, because the server's
            // wording is an array index.
            if (attachments != null && failure.type == "invalidProperties") {
                error(
                    "One of the attached files is no longer on the server, so nothing was " +
                        "saved. Remove it and attach it again."
                )
            }

            error(
                failure.description ?: failure.type.ifBlank { "The server refused to save this." }
            )
        }
    }

    /**
     * Uploads the staged files, at send time and not before.
     *
     * Sequential rather than concurrent: the session advertises `maxConcurrentUpload`, the request
     * gate already holds callers to `maxConcurrentRequests`, and the audience runs this on hardware
     * where four simultaneous multi-megabyte POSTs is the difference between a send and a timeout.
     */
    private suspend fun upload(
        client: JmapClient,
        accountId: AccountId,
        staged: List<StagedAttachment>,
        imageSize: ImageSize,
    ): List<DraftAttachment> = staged.map { attachment ->
        // Already on the server: re-sending the id re-attaches the same
        // bytes, so reopening a draft does not make the user pick its files
        // again — and does not re-upload megabytes over someone's uplink.
        // Unless it is an image at another size than the one now chosen (#100).
        attachment.blobId
            ?.takeUnless { attachment.needsResizing(imageSize) }
            ?.let { existing ->
                return@map DraftAttachment(
                    blobId = BlobId(existing),
                    type = attachment.type,
                    name = attachment.name,
                    cid = attachment.cid,
                    isInline = attachment.isInline,
                )
            }

        val bytes =
            bytesOf(attachment)
                ?: error(
                    "\"${attachment.name}\" could not be read. It may have been moved or " +
                        "deleted since you attached it."
                )

        // Scaled from the original every time, never from an earlier smaller copy (#100).
        val scaled = scaled(bytes, attachment, imageSize)

        val blob =
            client.upload(
                scaled?.bytes ?: bytes,
                scaled?.type ?: attachment.originalType,
                accountId,
            )

        DraftAttachment(
            blobId = BlobId(blob.blobId),
            // The server's own answer, not the type guessed from the file
            // name: it stores what it was sent and echoes that back, and
            // disagreeing with it here achieves nothing.
            type = blob.type,
            name = scaled?.name ?: attachment.originalName,
            cid = attachment.cid,
            isInline = attachment.isInline,
        )
    }

    /**
     * Moves a message out of Drafts and into Trash.
     *
     * Both halves in one patch. Removing Drafts alone would leave the message in no mailbox, which
     * the server refuses outright with "An Email must belong to at least one Mailbox".
     */
    private suspend fun moveToTrash(
        client: JmapClient,
        accountId: AccountId,
        accountKey: String,
        emailId: String,
    ) {
        // Thrown rather than returned quietly: every caller that may shrug it
        // off already wraps this, and the one that must not -- a draft deleted
        // from the reader -- has to be able to say it stayed where it was.
        val trash =
            binding(accountKey, TRASH_ROLE)
                ?: error("This account has no Trash yet. Its labels have not been synced.")
        val drafts = binding(accountKey, DRAFTS_ROLE)
        // Inbox off too, as the server's own trash takes it off. A draft has
        // no business in the inbox, but one that got there -- an undone trash
        // of its whole conversation used to put it there -- stayed listed
        // after a discard that left it.
        val inbox = binding(accountKey, INBOX_ROLE)

        val patch = EmailPatch.build {
            addMailbox(trash)
            drafts?.let { removeMailbox(it) }
            inbox?.let { removeMailbox(it) }
        }

        val request = RequestBuilder()
        val set =
            request.add(EmailSet(accountId = accountId, update = mapOf(EmailId(emailId) to patch)))

        val result = client.send(request).result(set)

        if (result.hasFailures) {
            val failure = result.firstFailure()

            error(failure?.description ?: failure?.type ?: "The server refused to move the draft.")
        }
    }

    /**
     * What a saved draft actually carries, by the ids the server will keep.
     *
     * Read back rather than assumed, and worth the round trip. The ids that went out name *staged
     * uploads*, which the server copies into its own attachment store and then reclaims on a timer;
     * the ids that come back are the permanent `p-` ones, and re-sending those on the next save
     * keeps the part rather than uploading it again. It also confirms the attachments landed at
     * all, which is the one thing a success response does not say.
     */
    private suspend fun readBack(
        client: JmapClient,
        accountId: AccountId,
        emailId: String,
    ): List<StagedAttachment> {
        val request = RequestBuilder()
        val get =
            request.add(
                EmailGet(
                    accountId = accountId,
                    ids = listOf(EmailId(emailId)),
                    properties = listOf("id", "attachments"),
                )
            )

        return client.send(request).result(get).list.firstOrNull()?.attachments.orEmpty().toStaged()
    }

    private suspend fun binding(accountKey: String, role: String): MailboxId? =
        database.mailboxes().byRole(accountKey, role)?.let { MailboxId(it.mailboxId) }

    private companion object {
        const val CREATION_ID = "c1"
        const val MESSAGE_TYPE = "message/rfc822"
        const val FALLBACK_NAME = "attachment"
        const val DRAFTS_ROLE = "drafts"
        const val SENT_ROLE = "sent"
        const val TRASH_ROLE = "trash"
        const val INBOX_ROLE = "inbox"
    }
}

/**
 * A draft read back from the server, and the entry its From row needs when the picker has none.
 *
 * [sender] is null whenever [draft] names a listed identity, which is nearly always.
 */
data class ReopenedDraft(
    val draft: ComposeDraft,
    val sender: SendIdentity? = null,
    val encryption: ReopenedEncryption = ReopenedEncryption.NONE,
)

/** What a reopened draft's encryption or signature means for the composer (#9). */
enum class ReopenedEncryption {
    NONE,

    /** An encrypted draft, decrypted here; it stays encrypted. */
    OPENED,

    /** A signed message whose sending was taken back (#274); it is signed again. */
    SIGNED,

    /** An encrypted draft this device cannot open: its keys are not here. */
    UNREADABLE,

    /** A draft the web app sealed, which only a browser can open. */
    SEALED_ON_WEB,
}

/**
 * [this] with its text replaced by what was decrypted, for a reply or forward to quote: the body as
 * [DraftComposer] reads it, and the subject the sender protected inside, unless there was none.
 */
fun Email.withDecrypted(content: DecryptedContent): Email =
    copy(
        subject = content.subject ?: subject,
        textBody = emptyList(),
        htmlBody = listOf(EmailBodyPart(partId = DECRYPTED_PART, type = "text/html")),
        // Inline images are parts of the original, not of the answer: a quote
        // that kept `cid:` references would show broken images everywhere.
        bodyValues = mapOf(DECRYPTED_PART to EmailBodyValue(content.html.replace(CID_IMAGE, ""))),
    )

private const val DECRYPTED_PART = "decrypted"
private val CID_IMAGE = Regex("<img[^>]*src=\"cid:[^\"]*\"[^>]*>", RegexOption.IGNORE_CASE)

/**
 * The sign-off marker as [de.plmail.jmap.mail.Signatures] finds it. The sanitiser writes the bare
 * attribute out as `data-pl-signature=""`, and the signature would then be doubled on the next save
 * rather than swapped.
 */
private fun String.withSignatureMarker(): String =
    replace("data-pl-signature=\"\"", "data-pl-signature")

/**
 * Attachment parts as things the composer can show and re-send.
 *
 * Inline parts are dropped: a `cid:` image belongs to the body that references it, and listing it
 * as an attachment shows the user a file they never attached and cannot meaningfully remove.
 */
/**
 * [this] without the images in the text that the text no longer shows (#153): deleted in the
 * editor, or in a quote that was removed. The body here is the whole message, quote included.
 */
internal fun ComposeDraft.withoutUnusedImages(): ComposeDraft {
    val kept = attachments.filter { !it.isInline || "cid:${it.cid}" in bodyHtml }

    return if (kept.size == attachments.size) this else copy(attachments = kept)
}

/**
 * The server's attachments, still pointing at the files this phone attached them from (#100).
 *
 * The server lists them in the order they were sent. Matched by position, and only where the counts
 * agree: a list that disagrees is taken as the server has it, which costs the way back to Original
 * for those images and nothing else.
 */
internal fun List<StagedAttachment>.keepingOriginals(
    sent: List<StagedAttachment>,
    draft: ComposeDraft,
): List<StagedAttachment> {
    // Images in the text by their Content-ID, which the server keeps (#153); attachments by
    // position among themselves.
    val inlineSent = sent.filter { it.isInline }.associateBy { it.cid }
    val attachedSent = sent.filterNot { it.isInline }
    val attachedSaved = filterNot { it.isInline }
    val positional = attachedSaved.size == attachedSent.size

    return map { saved ->
        val source =
            if (saved.isInline) inlineSent[saved.cid]
            else if (positional) attachedSent[attachedSaved.indexOf(saved)] else null

        when {
            source == null -> saved
            source.uri == null -> saved.copy(sizedFor = source.sizedFor)
            else ->
                saved.copy(
                    uri = source.uri,
                    sizedFor =
                        draft.imageSize.maxSide?.takeIf {
                            ImageScaler.isScalable(source.originalType)
                        },
                    // The original's own type and name, for the next scaling to start from.
                    sourceType = source.originalType.takeIf { it != saved.type },
                    sourceName = source.originalName.takeIf { it != saved.name },
                )
        }
    }
}

internal fun List<de.plmail.jmap.mail.EmailBodyPart>.toStaged(): List<StagedAttachment> =
// An image the body shows by `cid:` is kept, as an image in the text (#153); an inline part
// nothing names is still left out.
filter {
    !it.isInline || !it.cid.isNullOrBlank()
}
    .mapNotNull { part ->
        val blobId = part.blobId?.value ?: return@mapNotNull null

        StagedAttachment(
            name = part.name.orEmpty().ifBlank { "attachment" },
            type = part.type,
            size = part.size,
            blobId = blobId,
            cid = part.cid?.takeIf { part.isInline && it.isNotBlank() },
        )
    }

/**
 * The full object, for a create.
 *
 * [withIdentity] names the identity the draft is written from, so the draft is stored from that
 * address and reopens on it — here or on another device. Without it the sender lived only in the
 * composer until the send, and a reply autosaved from an alias came back from Drafts on the primary
 * address. Only for a server that says it stores it; see
 * [de.plmail.jmap.protocol.Session.draftsKeepIdentity].
 */
internal fun ComposeDraft.toWire(
    attachments: List<DraftAttachment>,
    withIdentity: Boolean = false,
): DraftEmail =
    DraftEmail(
        // Empty rather than the Drafts binding: the server files a create into
        // Drafts itself and ignores this key entirely, so naming a binding here
        // would be a claim the client cannot check.
        mailboxIds = emptyList(),
        from = emptyList(),
        to = to,
        cc = cc,
        bcc = bcc,
        replyTo = replyTo,
        subject = subject.ifBlank { null },
        htmlBody = bodyHtml,
        inReplyTo = inReplyTo,
        references = references,
        attachments = attachments,
        identityId = identityId.takeIf { withIdentity && it.isNotBlank() },
    )

/**
 * The patch for a re-save.
 *
 * Only what a composer owns. [attachments] is null for a save that has not touched them, which
 * leaves the key out — the server reads an absent key as "leave them alone", and the array is
 * whole-value, so sending it unchanged would be a dozen blob ids per keystroke for no effect. An
 * *empty* list is different and is sent: that is how the last attachment is removed.
 *
 * [withReplyTo] only for a server that keeps a draft's Reply-To (#264): an older one refuses the
 * whole patch over a property it does not know.
 */
internal fun ComposeDraft.toPatch(
    attachments: List<DraftAttachment>?,
    withIdentity: Boolean = false,
    withReplyTo: Boolean = false,
): EmailPatch = EmailPatch.build {
    // Every save, not only the one after the From menu closed: the patch
    // is the whole of what the composer owns, and a save that left the
    // sender out would be the one that lost a race with another device.
    if (withIdentity && identityId.isNotBlank()) text("identityId", identityId)
    addresses("to", to)
    addresses("cc", cc)
    addresses("bcc", bcc)
    if (withReplyTo) addresses("replyTo", replyTo)
    text("subject", subject)
    html(bodyHtml)
    inReplyTo?.let { strings("inReplyTo", it) }
    references?.let { strings("references", it) }
    attachments?.let { attachments(it) }
}

/** Compares two drafts by everything that would need saving. */
internal fun ComposeDraft.sameContentAs(other: ComposeDraft): Boolean =
    to == other.to &&
        cc == other.cc &&
        bcc == other.bcc &&
        replyTo == other.replyTo &&
        subject == other.subject &&
        bodyHtml == other.bodyHtml &&
        attachments == other.attachments &&
        accountKey == other.accountKey

/** Whether a reply-all would reach anyone other than the sender. */
internal fun DraftComposer.ComposedDraft.isReplyAllUseful(): Boolean = cc.isNotEmpty()

internal fun List<EmailAddress>.addressesOnly(): Set<String> = mapNotNull {
    it.email?.trim()?.lowercase()?.takeIf(String::isNotEmpty)
}
    .toSet()

/** The addresses the person may write from, the one a new message opens with first. */
internal fun senders(
    identities: List<IdentityEntity>,
    ordered: List<AccountEntity>,
): List<SendIdentity> {
    val byKey = ordered.associateBy { it.uid }

    // Grouped by account in the user's own order rather than left in
    // the identity table's, which is the *server's*. The composer opens
    // on the first entry, so this is what decides which mailbox a new
    // message is written from — and somebody who has put their personal
    // account at the top of the settings screen has already answered
    // that question.
    return identities
        .mapNotNull { identity ->
            val account =
                byKey[identity.accountKey]?.takeIf { it.mayDraft } ?: return@mapNotNull null

            SendIdentity(
                accountKey = identity.accountKey,
                accountName = account.name,
                identityId = identity.identityId,
                name = identity.name,
                email = identity.email,
                htmlSignature = identity.htmlSignature,
                bcc = identity.bcc.split(',').filter { it.isNotBlank() },
                replyTo = identity.replyTo.split(',').filter { it.isNotBlank() },
                takesReplyTo = identity.replyToInherited != null,
                replyHtmlSignature = identity.replyHtmlSignature,
                sharedAs = SharedAs.of(account),
            )
        }
        // One's own first: a new message is never started from a shared mailbox by itself.
        .sortedWith(
            compareBy(
                { it.sharedAs != null },
                { ordered.indexOfFirst { account -> account.uid == it.accountKey } },
            )
        )
}
