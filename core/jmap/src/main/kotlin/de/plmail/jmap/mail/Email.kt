package de.plmail.jmap.mail

import de.plmail.jmap.protocol.BlobId
import de.plmail.jmap.protocol.EmailId
import de.plmail.jmap.protocol.MailboxId
import de.plmail.jmap.protocol.ThreadId
import kotlinx.serialization.Serializable

/**
 * One message.
 *
 * Every field is optional because `Email/get` returns exactly the properties that were asked for
 * and nothing else — a list-row fetch and a reader fetch are the same type with different halves
 * populated. Modelling that with two types would double every mapper for no gain.
 */
@Serializable
data class Email(
    val id: EmailId,
    val threadId: ThreadId? = null,
    val blobId: BlobId? = null,
    val subject: String? = null,
    val from: List<EmailAddress> = emptyList(),
    val to: List<EmailAddress> = emptyList(),
    val cc: List<EmailAddress> = emptyList(),
    val bcc: List<EmailAddress> = emptyList(),
    val replyTo: List<EmailAddress> = emptyList(),
    val receivedAt: String? = null,
    val sentAt: String? = null,
    val preview: String = "",
    /**
     * Reported as `0` by a server whose size column is null, which the seeded test data is — so
     * never assert this is positive.
     */
    val size: Long = 0,
    val hasAttachment: Boolean = false,
    /**
     * This message's own inbox category, or null when it has not been classified.
     *
     * plMail's extension, and the **raw** signal rather than the value a tab is drawn from — see
     * [MailThread.category], which is this folded over the conversation most-recent-wins. The two
     * disagree whenever a conversation mixes kinds, which a newsletter somebody answered does; that
     * is the classifier working, not misfiring.
     *
     * Read-only, and deliberately not offered as an [EmailFilter] condition. Filtering it would put
     * one conversation in two tabs, and the server refuses it for that reason.
     */
    val category: String? = null,
    /**
     * A JMAP map, `{"42": true}` — and `{}` rather than `[]` when empty.
     *
     * These are mailbox **binding** ids, already translated out of the user-scoped label space, so
     * they can be passed straight back to `inMailbox` and `Email/set` with no conversion anywhere.
     */
    val mailboxIds: Map<String, Boolean> = emptyMap(),
    /** Same map shape. Only the four supported keywords ever appear. */
    val keywords: Map<String, Boolean> = emptyMap(),
    /** Bare ids, angle brackets already stripped by the server. */
    val messageId: List<String>? = null,
    val inReplyTo: List<String>? = null,
    val references: List<String>? = null,
    val textBody: List<EmailBodyPart> = emptyList(),
    val htmlBody: List<EmailBodyPart> = emptyList(),
    val attachments: List<EmailBodyPart> = emptyList(),
    val bodyValues: Map<String, EmailBodyValue> = emptyMap(),
    /**
     * The identity a reply to this message — or a forward of it — should be sent as, or null.
     *
     * plMail's extension, and **the server's answer rather than something to work out here**: it is
     * the address the mail was sent to, chosen by the same code the web composer opens a reply
     * with, so the browser and this app pick the same sender for the same mail. Reading To and Cc
     * against the identity list would be a second copy of that rule, and it could not find the case
     * that matters most — an address at a catch-all domain, which is in no list.
     *
     * For an alias this is the identity `Identity/get` lists, same id. For a catch-all address it
     * is one that list does not contain, and this object is the only place its id, name and
     * signature can be learned; the id goes into `EmailSubmission/set` like any other and the
     * server checks it there.
     *
     * On a draft it is the address the draft is already written from.
     *
     * Null three ways, all meaning "stay on the primary identity": the mail names none of the
     * account's addresses, the property was not asked for (it is never sent unasked — see
     * [de.plmail.jmap.methods.EmailGet.REPLY_PROPERTIES]), or the server predates it and ignored
     * the name.
     */
    val replyFrom: Identity? = null,
    /**
     * Whom a reply-all to this mail copies in, as the server works it out (#242, pl_mail#1251):
     * empty where Reply all would reach nobody a plain reply does not. Asked for by name; null from
     * a server that predates it.
     */
    val replyAllCc: List<EmailAddress>? = null,
    /**
     * Which of a mailbox's people wrote this in plMail (#255), asked for by name on a shared
     * mailbox. Null for mail that came in, and wherever it was not asked for.
     */
    val writers: EmailWriters? = null,
    /**
     * The picture the web shows beside the sender (pl_mail#639), as a path on this server, or null
     * for initials. A plMail extension the server sends only when asked for by name.
     *
     * The path changes whenever the picture does, so the bytes behind it can be kept for good; a
     * path that answers 404 has been replaced, and the email has to be asked for again.
     */
    val senderPicture: String? = null,
    /**
     * plMail's end-to-end encryption properties (#9). `cryptoType` is `pgp_encrypted`,
     * `pgp_inline_encrypted`, `pgp_signed`, `pgp_inline_signed`, `smime_encrypted`, `smime_signed`
     * or null for plain mail.
     */
    val cryptoType: String? = null,
    /**
     * Whether the message is end-to-end encrypted. Its bodies are then empty and its preview blank:
     * the text exists only inside the blob, for a device with the keys.
     */
    val encrypted: Boolean = false,
    /**
     * The server's verdict on a signed-only message: `valid`, `untrusted`, `invalid`,
     * `unknown_key`, `key_changed`, or null while unchecked. Always null for encrypted mail, whose
     * signature is inside the ciphertext where the server cannot see it.
     */
    val signatureState: String? = null,
    /** Who signed: a lower-case PGP fingerprint, or the address on an S/MIME certificate. */
    val signer: String? = null,
    /**
     * Whether a client has handed the server a decrypted copy, so the bodies are readable here like
     * any other message's. The mail is still end-to-end encrypted in transit.
     */
    val decryptedOnServer: Boolean = false,
    /**
     * A draft the web app sealed: its text is encrypted to the person's own keys in a form only a
     * browser opens (`draft.asc`), and no JMAP method hands it out. The app cannot edit it.
     */
    val sealedDraft: Boolean = false,
    /**
     * The emoji, when this email is a Gmail reaction (#237, pl_mail#1151); null for any other mail.
     * Like the three below, a plMail extension sent only when asked for by name, and absent on a
     * server without it.
     */
    val reaction: String? = null,
    /**
     * The email this reaction is drawn on, when that email is in its conversation. The reader then
     * hides this one, as the web does; null leaves it an ordinary message, which is what it is to
     * every program that does not know reactions.
     */
    val reactionTo: EmailId? = null,
    /** The reactions to this email, one entry per emoji, in the order they were first used. */
    val reactions: List<ReactionChip> = emptyList(),
    /**
     * Whether to offer reacting to this email. The server's answer whole — the person's "Send
     * reactions" setting, the mailbox's send right and Gmail's limits — so the app checks nothing.
     */
    val canReact: Boolean = false,
) {
    /** Whether the text has to be decrypted on this device to be read. */
    val needsDecryption: Boolean
        get() = encrypted && !decryptedOnServer

    val mailboxes: List<MailboxId>
        get() = mailboxIds.filterValues { it }.keys.map(::MailboxId)

    val isSeen: Boolean
        get() = hasKeyword(Keyword.SEEN)

    val isFlagged: Boolean
        get() = hasKeyword(Keyword.FLAGGED)

    val isDraft: Boolean
        get() = hasKeyword(Keyword.DRAFT)

    val isAnswered: Boolean
        get() = hasKeyword(Keyword.ANSWERED)

    val isPinned: Boolean
        get() = hasKeyword(Keyword.PINNED)

    fun hasKeyword(keyword: Keyword): Boolean = keywords[keyword.wire] == true

    /**
     * The text body, if it was fetched.
     *
     * Bodies are synthetic: plMail stores a flattened body rather than a MIME tree, so a message
     * publishes at most two parts with the fixed ids `text` and `html`. Look them up through the
     * part rather than assuming the id, as the spec requires — and note the `bodyValues` key is the
     * *partId*.
     */
    val textContent: String?
        get() = textBody.firstOrNull()?.let { bodyValues[it.partId]?.value }

    /** Always the server's sanitised HTML, never the raw column. */
    val htmlContent: String?
        get() = htmlBody.firstOrNull()?.let { bodyValues[it.partId]?.value }
}

/**
 * One emoji under a message (#237): who chose it besides the user, and whether the user did.
 * [people] are display names, the user's own not among them.
 */
@Serializable
data class ReactionChip(
    val emoji: String,
    val count: Int = 0,
    val people: List<String> = emptyList(),
    val mine: Boolean = false,
)

@Serializable
data class EmailBodyPart(
    val partId: String? = null,
    val blobId: BlobId? = null,
    val size: Long = 0,
    val type: String = "application/octet-stream",
    val charset: String? = null,
    val name: String? = null,
    val disposition: String? = null,
    val cid: String? = null,
) {
    /**
     * Whether this part is displayed inside the message rather than listed beneath it.
     *
     * The `disposition` decides when there is one. A `cid` is what an inline image is referenced
     * by, but plenty of mailers also put a Content-ID on a part they mark `attachment` -- an
     * invoice PDF from an accounting package, a forwarded file -- and reading the cid alone hid
     * every such file from the reader's list and from a forward. Only a part with no disposition
     * falls back to the cid.
     */
    val isInline: Boolean
        get() = disposition == "inline" || (disposition == null && cid != null)

    /**
     * Whether this part is shown inside [html], the message's own HTML, rather than listed beneath
     * it as a file (#199). See [isShownInBody], which is the rule.
     */
    fun isShownIn(html: String?): Boolean = isShownInBody(cid, type, name, isInline, html)
}

/**
 * Whether a part is shown inside the message rather than listed beneath it as a file: the server's
 * rule since pl_mail#754, applied here as well (#199).
 *
 * A part is in the body when the body's HTML refers to it by `cid:`, and only then. Apple Mail
 * sends every file it attaches as `Content-Disposition: inline` with no Content-ID; nothing can
 * show such a part, so going by [markedInline] hid the PDF and the photos from the reader and from
 * a forward. The server repairs the parts it stored before the fix, but that repair moves no JMAP
 * state, so a phone that cached the message keeps the old `inline` — which is why the rule is
 * applied to what is cached rather than trusted to the server's disposition.
 *
 * The one exception is a calendar invite the server marked inline: it stores Gmail's invites that
 * way on purpose, they are shown as an invitation, and a row for `invite.ics` beneath it would be
 * the same thing twice.
 */
fun isShownInBody(
    cid: String?,
    type: String,
    name: String?,
    markedInline: Boolean,
    html: String?,
): Boolean {
    if (markedInline && isCalendar(type, name)) return true

    return !cid.isNullOrBlank() && html != null && "cid:$cid" in html
}

/** The server's `CalendarAttachment::is`: by type, or by the name a file was given. */
private fun isCalendar(type: String, name: String?): Boolean =
    type.substringBefore(';').trim().lowercase() in setOf("text/calendar", "application/ics") ||
        name.orEmpty().trim().lowercase().endsWith(".ics")

@Serializable
data class EmailBodyValue(
    val value: String = "",
    val isEncodingProblem: Boolean = false,
    val isTruncated: Boolean = false,
)

/** Who started a message, who saved or sent it last, and whether it went out on behalf. */
@Serializable
data class EmailWriters(
    val startedBy: String? = null,
    val sentBy: String? = null,
    val onBehalf: Boolean = false,
)
