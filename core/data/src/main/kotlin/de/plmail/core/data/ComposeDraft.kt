package de.plmail.core.data

import de.plmail.core.database.AccountEntity
import de.plmail.jmap.mail.Email
import de.plmail.jmap.mail.EmailAddress
import de.plmail.jmap.mail.Signatures
import java.util.Base64

/**
 * What is being written, independent of both the screen and the wire.
 *
 * Held by value and copied on every edit rather than mutated, so the send path is handed the exact
 * draft the user was looking at when they tapped Send — a composer that kept editing a shared
 * object would send whatever the field happened to contain a keystroke later.
 */
data class ComposeDraft(
    /** Which account sends. Also decides the server the draft is written to. */
    val accountKey: String,
    val identityId: String,
    val to: List<EmailAddress> = emptyList(),
    val cc: List<EmailAddress> = emptyList(),
    val bcc: List<EmailAddress> = emptyList(),
    /**
     * Where answers go instead of the sender (#264), empty for the sender. Nobody here receives the
     * message, so it neither makes a draft sendable nor needs a key.
     */
    val replyTo: List<EmailAddress> = emptyList(),
    val subject: String = "",
    /** Always HTML. plMail stores and round-trips HTML bodies; text is derived server-side. */
    val bodyHtml: String = "",
    val inReplyTo: List<String>? = null,
    val references: List<String>? = null,
    val attachments: List<StagedAttachment> = emptyList(),
    /**
     * The server's id for this draft, once it has one.
     *
     * Null until the first successful save. A reply that has never been saved and a reply being
     * re-edited take different paths through [ComposeRepository], and this is what tells them
     * apart.
     */
    val emailId: String? = null,
    /**
     * The attachment list as the saved draft actually has it.
     *
     * The comparison against [attachments] decides whether a save has to *say anything* about them.
     * `Email/set` update takes the whole set, and an absent key means "leave them alone" — so
     * sending the array on every keystroke would re-state a dozen blob ids per autosave for
     * nothing, on a link that may be someone's uplink. Kept for that, not for the
     * recreate-the-draft workaround it was originally added for.
     */
    val savedAttachments: List<StagedAttachment> = emptyList(),
    /**
     * Set when the message is to be saved and sent end-to-end encrypted (#9), or signed (#274),
     * from this address.
     *
     * The composer decides it — by the recipients' keys and the person's choice — and sets it on
     * the draft it hands over, so the save that follows encrypts exactly what was decided for the
     * draft it is given.
     */
    val sealAs: SealAs? = null,
    /**
     * Whether the draft on the server is an encrypted or a signed one.
     *
     * Such a draft is a message this device built and imported, not fields the server holds, so it
     * cannot be patched: every save replaces it with a new one and moves the old one to Trash.
     */
    val savedSealed: Boolean = false,
    /**
     * The size images go out at (#100). Original by default. Applies to every image in the draft
     * this phone still has the file of, and to images added after it was picked.
     */
    val imageSize: ImageSize = ImageSize.ORIGINAL,
    /**
     * Drafts this message was saved as in accounts it has since left (#178), From having moved to
     * another account. Moved to Trash once the message is saved where it is now, so it is in one
     * Drafts and not two.
     */
    val leftBehind: List<LeftBehindDraft> = emptyList(),
) {
    /**
     * This message, from an identity of [accountKey] (#178). Nothing in it is lost: attachments
     * already on the server note the account their blobs are in, for the next save to copy them
     * over, and the draft saved in the old account is left for that save to clear away.
     */
    fun movingTo(accountKey: String, identityId: String): ComposeDraft {
        if (accountKey == this.accountKey) return copy(identityId = identityId)

        return copy(
            accountKey = accountKey,
            identityId = identityId,
            emailId = null,
            savedSealed = false,
            attachments =
                attachments.map { attachment ->
                    val home =
                        if (attachment.blobId == null) null
                        else attachment.blobAccountKey ?: this.accountKey

                    // Back where its blob is: nothing to copy.
                    attachment.copy(blobAccountKey = home?.takeUnless { it == accountKey })
                },
            savedAttachments = emptyList(),
            leftBehind =
                leftBehind + listOfNotNull(emailId?.let { LeftBehindDraft(this.accountKey, it) }),
        )
    }

    /** Attachments whose blobs are still in another account, to copy before a save. */
    val strandedAttachments: List<StagedAttachment>
        get() = attachments.filter { it.blobId != null && it.blobAccountKey != null }

    /**
     * Whether saving means creating a new message rather than patching the one that exists.
     *
     * True only for a draft that has never been saved. Attachments used to force a create as well,
     * because update dropped them; it applies them now.
     */
    val needsCreate: Boolean
        get() = emailId == null

    /** Whether the next patch has to carry the attachment set. */
    val attachmentsChanged: Boolean
        get() = attachments != savedAttachments || attachments.any { it.needsResizing(imageSize) }

    val hasRecipients: Boolean
        get() = to.isNotEmpty() || cc.isNotEmpty() || bcc.isNotEmpty()

    /**
     * Whether there is anything worth saving.
     *
     * A composer opened and closed again must not litter Drafts with an empty message, and a reply
     * carries a quoted body from the first frame — so the quote alone does not count as content.
     *
     * **Nor does the signature**, for exactly the same reason and it is the newer half of this: a
     * composer now opens with the sending address's sign-off already in the body, so a body that is
     * *only* a signature is still a message nobody has written. Without this every opened-and-
     * abandoned composer would leave a draft behind containing the user's own name.
     */
    fun isEmpty(quotedHtml: String): Boolean =
        !hasRecipients && subject.isBlank() && attachments.isEmpty() && hasNoTypedBody(quotedHtml)

    /**
     * Whether this is still exactly the draft the composer opened with, nothing typed into it.
     *
     * [isEmpty] is no help for a reply: it opens with a recipient and a subject already filled in,
     * so by that test it is content from the first frame — and tapping Reply and going back left a
     * draft behind every time, autosaved three seconds after the composer opened. The fields are
     * compared without the body because the editor reports its empty first frame as `<p></p>`
     * rather than the empty string the draft was opened with.
     */
    fun isUnchangedFrom(opened: ComposeDraft, quotedHtml: String): Boolean =
        copy(bodyHtml = "") == opened.copy(bodyHtml = "") && hasNoTypedBody(quotedHtml)

    private fun hasNoTypedBody(quotedHtml: String): Boolean =
        Signatures.replaceSignature(bodyHtml.removeSuffix(quotedHtml), null).isBlankHtml()
}

/**
 * A file on its way into the message, from either of the two places one can come from.
 *
 * A **picked** file is a content URI whose bytes are not uploaded until send. Uploading when the
 * file is picked would put a blob on the server that `app:prune:blobs` reclaims after seven days,
 * so a draft left open over a holiday would be sent with its attachments already collected — the
 * server refuses that with "blobId cannot be resolved" rather than sending a message with a hole in
 * it, which is better and still a failure the user can do nothing about.
 *
 * An **attached** file is one already on a saved draft, named by the blob id the server reports.
 * Re-sending that id re-attaches it, verified against the running server, which is what lets a
 * draft be reopened and saved again without its attachments having to be picked a second time.
 */
data class StagedAttachment(
    val name: String,
    val type: String,
    val size: Long,
    /** A content URI, as a string so this type stays comparable and saveable. */
    val uri: String? = null,
    /** Set once the bytes are on the server. Opaque; never parsed. */
    val blobId: String? = null,
    /**
     * The longest side [blobId] was made for (#100), null for the file as it is. A different choice
     * uploads the image again, from the original this phone kept at [uri].
     */
    val sizedFor: Int? = null,
    /**
     * The original's type and name where the server's copy differs (#100): a HEIC photo sent as a
     * JPEG is listed as one, and going back to Original sends the HEIC again.
     */
    val sourceType: String? = null,
    val sourceName: String? = null,
    /**
     * The Content-ID the body shows this image by, as `<img src="cid:…">` (#153), or null for a
     * file attached to the message. Such an image is in the text, not in the attachment list.
     */
    val cid: String? = null,
    /**
     * The account [blobId] is in when that is not the draft's (#178): From moved to another account
     * after it was uploaded. Null when the blob is where the draft is.
     */
    val blobAccountKey: String? = null,
) {
    /** An image in the body (#153) rather than an attachment. */
    val isInline: Boolean
        get() = cid != null

    /** The type of the file at [uri]. */
    val originalType: String
        get() = sourceType ?: type

    val originalName: String
        get() = sourceName ?: name

    /** Whether the server's copy is not at [size], and the original is here to make it from. */
    fun needsResizing(size: ImageSize): Boolean =
        uri != null &&
            ImageScaler.isScalable(originalType) &&
            blobId != null &&
            sizedFor != size.maxSide
}

/** What a shared mailbox lets the person do with its address. */
enum class SharedAs {
    /** As the mailbox: a recipient sees only its name. */
    SEND_AS,
    /** From the mailbox, with the person named as the one who wrote. */
    ON_BEHALF,
    /** Write only; somebody else sends it. */
    DRAFT_ONLY;

    companion object {
        fun of(account: AccountEntity): SharedAs? =
            when {
                !account.isShared -> null
                !account.maySend -> DRAFT_ONLY
                account.sendMode == "as" -> SEND_AS
                else -> ON_BEHALF
            }
    }
}

/** One address the user may send as. */
data class SendIdentity(
    val accountKey: String,
    /** What the server calls this account — shown when more than one can send. */
    val accountName: String,
    val identityId: String,
    val name: String?,
    val email: String,
    /**
     * What this address signs with, as HTML, or empty for one that signs with nothing.
     *
     * Carried on the identity rather than looked up when it is needed, because the composer swaps
     * it the instant the From menu closes — see [de.plmail.jmap.mail.Signatures]. A signature
     * fetched at that moment would arrive after the user had started typing under it.
     */
    val htmlSignature: String = "",
    /**
     * Whom mail from this address always copies (#119), put in Bcc when it is chosen. The server
     * names them per address; plMail names none today, so this is empty there.
     */
    val bcc: List<String> = emptyList(),
    /** Where answers to mail from this address go (#264); empty for the address itself. */
    val replyTo: List<String> = emptyList(),
    /** Whether the server keeps a Reply-To at all. One that does not would drop it unsaid. */
    val takesReplyTo: Boolean = false,
    /** What a reply from it signs with (#247), empty for nothing; null for [htmlSignature]. */
    val replyHtmlSignature: String? = null,
    /** How mail from a mailbox shared with the person goes out (#193); null from their own. */
    val sharedAs: SharedAs? = null,
) {
    /** What mail from this address opens signed with: a forward never is, as on the web (#247). */
    fun signatureFor(kind: MailKind): String =
        when (kind) {
            MailKind.NEW -> htmlSignature
            MailKind.REPLY -> replyHtmlSignature ?: htmlSignature
            MailKind.FORWARD -> ""
        }

    /**
     * What the From row shows.
     *
     * Not assumed to parse as an address. `SeedTestEmailCommand` puts a display name in the
     * account's email column, so a seeded server answers `Identity/get` with `{"email": "E2E
     * Mailbox"}` — anything here that split on `@` would produce nonsense.
     */
    val label: String
        get() = if (name.isNullOrBlank() || name == email) email else "$name <$email>"
}

/**
 * [this] with the Bcc of [next], the address now sending it, in place of that of [previous], the
 * one it replaces (#119): the default Bcc set in plMail's web settings (#692), as the web's
 * composer swaps it. Only the old address's defaults are taken out; one the user typed stays,
 * unless it is also such a default, which cannot be told apart. Nobody the mail already goes to is
 * added.
 */
fun ComposeDraft.switchingBcc(previous: SendIdentity?, next: SendIdentity): ComposeDraft {
    val dropped =
        previous?.bcc.orEmpty().map { it.lowercase() }.toSet() -
            next.bcc.map { it.lowercase() }.toSet()
    val kept = bcc.filterNot { it.email?.lowercase() in dropped }
    val added =
        next.bcc
            .filter { address ->
                (to + cc + kept).none { it.email.equals(address, ignoreCase = true) }
            }
            .map { EmailAddress(email = it) }

    return if (dropped.isEmpty() && added.isEmpty()) this else copy(bcc = kept + added)
}

/**
 * [this] sent by [next] instead of [previous] (#119, #264): the new address's defaults for Bcc and
 * Reply-To in place of the old one's.
 */
fun ComposeDraft.switchingDefaults(previous: SendIdentity?, next: SendIdentity): ComposeDraft =
    switchingBcc(previous, next).switchingReplyTo(previous, next)

/**
 * The Reply-To half of [switchingDefaults], as the web's composer does it. Unlike Bcc, an address
 * already in To is added all the same: a Reply-To sends nobody a second copy.
 */
private fun ComposeDraft.switchingReplyTo(
    previous: SendIdentity?,
    next: SendIdentity,
): ComposeDraft {
    val incoming = next.replyTo.distinctBy { it.lowercase() }
    val dropped =
        previous?.replyTo.orEmpty().map { it.lowercase() }.toSet() -
            incoming.map { it.lowercase() }.toSet()
    val kept = replyTo.filterNot { it.email?.lowercase() in dropped }
    val added =
        incoming
            .filter { address -> kept.none { it.email.equals(address, ignoreCase = true) } }
            .map { EmailAddress(email = it) }

    return copy(replyTo = kept + added)
}

/**
 * Who answers this message, when the server says: [Email.replyFrom] as an entry for the From row.
 *
 * Null means the server named nobody — or is too old to — and the caller stays on the account's
 * first identity, which is what every reply did before.
 *
 * The entry from [known] when the server named an identity this device already lists, so the
 * picker's own row is the one selected. Otherwise one built from what the server sent: an address
 * at a catch-all domain is an identity `Identity/get` never lists, and the same construction covers
 * an alias added on the web a moment ago that the cache has not caught up with. Either way nothing
 * here decides whether the address may be used — the server chose it, and checks it again when the
 * mail is submitted.
 */
fun Email.replySender(accountKey: String, known: List<SendIdentity>): SendIdentity? {
    val named = replyFrom ?: return null
    val ofAccount = known.filter { it.accountKey == accountKey }

    return ofAccount.firstOrNull { it.identityId == named.id.value }
        ?: SendIdentity(
            accountKey = accountKey,
            accountName = ofAccount.firstOrNull()?.accountName.orEmpty(),
            identityId = named.id.value,
            name = named.name,
            email = named.email,
            htmlSignature = named.htmlSignature,
            replyHtmlSignature = named.replyHtmlSignature,
            replyTo = named.replyTo.orEmpty().mapNotNull { it.email },
            takesReplyTo = named.replyToInherited != null,
        )
}

/** What a message being written is, which decides how it is signed (#247). */
enum class MailKind {
    NEW,
    REPLY,
    FORWARD,
}

/**
 * The identity for an address typed at one of the account's catch-all [domain]s (#246): what stands
 * before the `@`, with everything else as the account's [default] address has it. Null for nothing
 * typed. The id is the server's own spelling of the address, and the server is who decides whether
 * the address will do, when the mail is submitted.
 */
fun typedSender(typed: String, domain: String, default: SendIdentity): SendIdentity? {
    val local = typed.trim().substringBefore('@').lowercase()
    if (local.isEmpty()) return null

    val address = "$local@$domain"
    val id = Base64.getUrlEncoder().withoutPadding().encodeToString(address.encodeToByteArray())

    return default.copy(identityId = "addr-$id", email = address)
}

/**
 * The picker's list with [sender] in it.
 *
 * A no-op for an identity already listed. One that is not — a catch-all address — goes *after* its
 * account's own entries, never before them: the first entry of an account is what the rest of the
 * composer reads as that account's default, and an address that exists for one message must not
 * become it.
 */
fun List<SendIdentity>.including(sender: SendIdentity?): List<SendIdentity> {
    if (sender == null) return this
    if (any { it.accountKey == sender.accountKey && it.identityId == sender.identityId })
        return this

    val after = indexOfLast { it.accountKey == sender.accountKey }

    return if (after < 0) this + sender else take(after + 1) + sender + drop(after + 1)
}

/**
 * Whether an HTML body carries anything the user typed.
 *
 * A rich-text editor emits `<p></p>`, `<br>` and non-breaking spaces for an empty field, so a naive
 * `isBlank()` on the HTML sees content in a composer nobody has typed into and saves an empty draft
 * on every open.
 */
internal fun String.isBlankHtml(): Boolean =
    replace(Regex("<[^>]*>"), " ")
        .replace("&nbsp;", " ")
        // As an escape rather than the character itself: a literal U+00A0 in
        // source is invisible, and the next person to touch this line deletes it
        // without knowing it was there.
        .replace('\u00A0', ' ')
        .isBlank()

/** A saved draft in an account the message has moved out of (#178). */
data class LeftBehindDraft(val accountKey: String, val emailId: String)
