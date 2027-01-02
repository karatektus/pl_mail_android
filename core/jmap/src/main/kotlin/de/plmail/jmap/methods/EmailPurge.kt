package de.plmail.jmap.methods

import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.EmailId
import de.plmail.jmap.protocol.JmapMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * `Email/purge` (#257, pl_mail#1401): deletes mail for good, here and at the mail provider. The
 * web's Delete forever.
 *
 * Needs [de.plmail.jmap.protocol.Capability.USING_DISPOSAL], and the person's Delete-now switch:
 * with it off the whole call is `forbidden`. Only mail already in the bin or in Spam is deleted;
 * the rest comes back in [EmailPurgeResult.notPurged] as `notDiscarded` and stays where it is,
 * which is what lets the app send every message of a conversation only part of which is in the bin.
 * At most 500 ids a call.
 */
class EmailPurge(private val accountId: AccountId, private val ids: List<EmailId>) :
    JmapMethod<EmailPurgeResult> {

    override val name = "Email/purge"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        putJsonArray("ids") { ids.forEach { add(JsonPrimitive(it.value)) } }
    }

    override fun decode(json: Json, arguments: JsonObject): EmailPurgeResult =
        json.decodeFromJsonElement(EmailPurgeResult.serializer(), arguments)

    companion object {
        /** The server's limit on [ids]; a longer list is sent in several calls. */
        const val MAX_IDS = 500
    }
}

@Serializable
data class EmailPurgeResult(
    val accountId: String = "",
    val purged: List<EmailId> = emptyList(),
    /** By id: `notFound`, or `notDiscarded` for mail outside the bin and Spam. */
    val notPurged: Map<String, SetError> = emptyMap(),
    val newState: String = "",
)
