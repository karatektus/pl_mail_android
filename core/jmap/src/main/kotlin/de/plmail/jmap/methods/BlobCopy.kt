package de.plmail.jmap.methods

import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.JmapMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * `Blob/copy` (RFC 8620 §6.3): [blobIds] of [fromAccountId] copied into [accountId] on the server
 * (#178, pl_mail#940), for a draft whose From moved to another account.
 */
class BlobCopy(
    private val fromAccountId: AccountId,
    private val accountId: AccountId,
    private val blobIds: List<String>,
) : JmapMethod<BlobCopyResult> {

    override val name = "Blob/copy"

    override fun arguments(): JsonObject = buildJsonObject {
        put("fromAccountId", fromAccountId.value)
        put("accountId", accountId.value)
        put("blobIds", buildJsonArray { blobIds.forEach { add(it) } })
    }

    override fun decode(json: Json, arguments: JsonObject): BlobCopyResult =
        json.decodeFromJsonElement(BlobCopyResult.serializer(), arguments)
}

@Serializable
data class BlobCopyResult(
    /** Each source blob id to its copy's. */
    val copied: Map<String, String>? = null,
    val notCopied: Map<String, SetError>? = null,
)
