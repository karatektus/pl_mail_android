package de.plmail.jmap.mail

import de.plmail.jmap.protocol.IdentityId
import kotlinx.serialization.Serializable

/**
 * An address the user can send from.
 *
 * These come from the same list the web composer's From dropdown shows — the account's sendable
 * aliases, primary first. An account with no alias rows yields one synthetic identity for the
 * account address itself.
 *
 * **Always show the picker and default to the first.** Multiple sending aliases per account is a
 * normal configuration, not an edge case, and silently picking one sends mail from an address the
 * user did not choose.
 *
 * Do not assume [email] parses as an address: it is whatever the account's email column holds,
 * which a misconfigured account can leave as a display name.
 */
@Serializable
data class Identity(
    val id: IdentityId,
    val name: String? = null,
    val email: String = "",
    val replyTo: List<EmailAddress>? = null,
    val bcc: List<EmailAddress>? = null,
    val textSignature: String = "",
    val htmlSignature: String = "",
    /**
     * plMail's (pl_mail#695): what a reply from this identity signs with, empty for nothing. Null
     * from a server without reply signatures, where a reply signs with [htmlSignature].
     */
    val replyHtmlSignature: String? = null,
    val mayDelete: Boolean = false,
    /**
     * plMail's (#931): true when [bcc] is the account's Always Bcc rather than this address's own.
     * Null from a server that does not say — and then cannot take a Bcc in `Identity/set` either.
     */
    val bccInherited: Boolean? = null,
    /**
     * plMail's (#264): true when [replyTo] is the account's default Reply-To rather than this
     * address's own. Null from a server without them, which drops a draft's Reply-To as well.
     */
    val replyToInherited: Boolean? = null,
) {
    val display: String
        get() = name?.takeIf { it.isNotBlank() }?.let { "$it <$email>" } ?: email
}
