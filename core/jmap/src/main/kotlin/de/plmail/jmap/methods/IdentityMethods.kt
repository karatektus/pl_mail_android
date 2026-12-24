package de.plmail.jmap.methods

import de.plmail.jmap.mail.Identity
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.IdentityId
import de.plmail.jmap.protocol.JmapMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * `Identity/get` — the addresses this account may send from, primary first.
 *
 * Excluded from push notifications on purpose: identities change only when the user edits their own
 * addresses, which they just did in the app.
 */
class IdentityGet(private val accountId: AccountId) : JmapMethod<IdentityGetResult> {

    override val name = "Identity/get"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        put("ids", JsonNull)
    }

    override fun decode(json: Json, arguments: JsonObject): IdentityGetResult =
        json.decodeFromJsonElement(IdentityGetResult.serializer(), arguments)
}

@Serializable
data class IdentityGetResult(
    val accountId: String = "",
    val state: String = "",
    val list: List<Identity> = emptyList(),
    val notFound: List<IdentityId> = emptyList(),
) {
    /** The default From. The server already orders primary first. */
    val primary: Identity?
        get() = list.firstOrNull()
}

/**
 * `Identity/set` — the sending addresses' names and signatures, and adding or removing an alias
 * (#119).
 *
 * plMail keeps a signature in the same per-address setting its web settings panel reads, so an edit
 * here is the signature the browser signs with too. `email` is create-only, and a new address takes
 * neither `bcc` nor `replyTo`: both start as the account's.
 */
class IdentitySet(
    private val accountId: AccountId,
    private val create: Map<String, NewIdentity> = emptyMap(),
    private val update: Map<IdentityId, IdentityPatch> = emptyMap(),
    private val destroy: List<IdentityId> = emptyList(),
) : JmapMethod<IdentitySetResult> {

    override val name = "Identity/set"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)

        if (create.isNotEmpty()) {
            put("create", buildJsonObject { create.forEach { (id, new) -> put(id, new.toJson()) } })
        }

        if (update.isNotEmpty()) {
            put(
                "update",
                buildJsonObject { update.forEach { (id, patch) -> put(id.value, patch.toJson()) } },
            )
        }

        if (destroy.isNotEmpty()) {
            put("destroy", buildJsonArray { destroy.forEach { add(it.value) } })
        }
    }

    override fun decode(json: Json, arguments: JsonObject): IdentitySetResult =
        json.decodeFromJsonElement(IdentitySetResult.serializer(), arguments)
}

data class NewIdentity(val email: String, val name: String = "", val htmlSignature: String = "") {
    fun toJson(): JsonObject = buildJsonObject {
        put("email", email)
        put("name", name)
        put("htmlSignature", htmlSignature)
    }
}

/**
 * Only what was changed: a name edit must not rewrite a signature the editor never touched.
 *
 * [bcc] is the address's own Always Bcc, an empty list for nobody; [inheritBcc] puts the account's
 * back instead. Both plMail's (#931), and only for a server that reports `bccInherited`. [replyTo]
 * and [inheritReplyTo] are the address's default Reply-To in the same way (#264), where an empty
 * list means replies go to the address itself.
 */
data class IdentityPatch(
    val name: String? = null,
    val htmlSignature: String? = null,
    val bcc: List<String>? = null,
    val inheritBcc: Boolean = false,
    val replyTo: List<String>? = null,
    val inheritReplyTo: Boolean = false,
) {
    fun toJson(): JsonObject = buildJsonObject {
        name?.let { put("name", it) }
        htmlSignature?.let { put("htmlSignature", it) }
        putList("bcc", bcc, inheritBcc)
        putList("replyTo", replyTo, inheritReplyTo)
    }

    private fun JsonObjectBuilder.putList(property: String, own: List<String>?, inherit: Boolean) {
        if (inherit) {
            put("${property}Inherited", true)
        } else {
            own?.let { list ->
                put(
                    property,
                    buildJsonArray { list.forEach { add(buildJsonObject { put("email", it) }) } },
                )
            }
        }
    }

    val isEmpty: Boolean
        get() = toJson().isEmpty()
}

@Serializable
data class IdentitySetResult(
    val accountId: String = "",
    val newState: String = "",
    val created: Map<String, CreatedIdentity> = emptyMap(),
    val notCreated: Map<String, SetError> = emptyMap(),
    val updated: Map<String, JsonElement?> = emptyMap(),
    val notUpdated: Map<String, SetError> = emptyMap(),
    val destroyed: List<IdentityId> = emptyList(),
    val notDestroyed: Map<String, SetError> = emptyMap(),
) {
    /** The first refusal, whichever part of the call it came from. */
    val firstError: SetError?
        get() = (notCreated.values + notUpdated.values + notDestroyed.values).firstOrNull()
}

@Serializable data class CreatedIdentity(val id: IdentityId)
