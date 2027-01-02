package de.plmail.jmap.methods

import de.plmail.jmap.protocol.JmapMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * `Preferences/get`: what the app acts on of a person's settings, which are one object of the
 * server's and not an account's. A property an older server does not have is null.
 */
class PreferencesGet : JmapMethod<PreferencesGetResult> {

    override val name = "Preferences/get"

    override fun arguments(): JsonObject = buildJsonObject { put("ids", JsonNull) }

    override fun decode(json: Json, arguments: JsonObject): PreferencesGetResult =
        json.decodeFromJsonElement(PreferencesGetResult.serializer(), arguments)
}

@Serializable data class PreferencesGetResult(val list: List<JmapPreferences> = emptyList())

@Serializable
data class JmapPreferences(
    /** How long a send is held so it can be called off, in seconds; 0 is Off (pl_mail#1228). */
    val undoSendSeconds: Int? = null,
    /** Whether Reply all comes before Reply where both are offered (pl_mail#1139). */
    val replyAllByDefault: Boolean? = null,
    /** Which message of an open conversation comes first (pl_mail#976). */
    val newestFirst: Boolean? = null,
    /**
     * Seconds until an open message counts as read: 0 at once, null never. An older server leaves
     * it out, which reads as at once.
     */
    val markReadAfter: Int? = 0,
    /** Whether a forward starts with the original folded away. */
    val forwardQuoteFolded: Boolean? = null,
    /** Whether encryption takes the subject inside, and says "..." outside. */
    val protectSubject: Boolean? = null,
    /** Whether the public key goes along as a file. */
    val attachPublicKey: Boolean? = null,
    /** Whether mail that is not encrypted is signed. */
    val signPlainMail: Boolean? = null,
    /** Whether mail only some recipients could get encrypted is not sent at all. */
    val blockPartialEncryption: Boolean? = null,
    val messageList: JmapMessageList? = null,
    /** The search order, `recent` or `relevance` (pl_mail#1402). */
    val searchSort: String? = null,
    /**
     * Where the app opens (pl_mail#1403): `inbox`, `all`, `starred`, `inbox:<id>` or
     * `label:<path>`. Null from a server without it.
     */
    val startMailbox: String? = null,
)

/** How the conversation list draws a row, in the server's words. */
@Serializable
data class JmapMessageList(
    val tabUnreadCount: Boolean = false,
    /** `hidden`, `icon` or `chips`. */
    val attachments: String? = null,
    /** `inline`, `line`, `dots` or `hidden`. */
    val labels: String? = null,
    /** `everyone` or `latest`. */
    val sender: String? = null,
    /** `smart` or `full`. */
    val date: String? = null,
    val messageCount: Boolean = true,
    val replied: Boolean = false,
    /** `hover` or `always`. */
    val star: String? = null,
)
