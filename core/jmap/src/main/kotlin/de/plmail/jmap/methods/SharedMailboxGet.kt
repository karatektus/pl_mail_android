package de.plmail.jmap.methods

import de.plmail.jmap.protocol.JmapMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * `SharedMailbox/get`: what this person set for each mailbox shared with them (#193). One object
 * per mailbox, its id the mailbox's account id, and no `accountId` argument.
 */
class SharedMailboxGet : JmapMethod<SharedMailboxGetResult> {

    override val name = "SharedMailbox/get"

    override fun arguments(): JsonObject = buildJsonObject { put("ids", JsonNull) }

    override fun decode(json: Json, arguments: JsonObject): SharedMailboxGetResult =
        json.decodeFromJsonElement(SharedMailboxGetResult.serializer(), arguments)
}

@Serializable data class SharedMailboxGetResult(val list: List<SharedMailboxSettings> = emptyList())

@Serializable
data class SharedMailboxSettings(
    val id: String,
    /** The person's unified inbox that also lists its mail, or null for its own inbox alone. */
    val unifiedInboxId: String? = null,
)
