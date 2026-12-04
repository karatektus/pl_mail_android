package de.plmail.jmap.methods

import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.JmapMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A connection an attachment can be saved to (#24, pl_mail#936): Paperless-ngx, Nextcloud, a photo
 * library — whichever the user set up on the web and that takes uploads. Named by [id] only; the
 * server holds the credentials and does the upload.
 */
@Serializable
data class Integration(
    val id: String,
    val name: String,
    val provider: String = "",
    val providerName: String = "",
    /** `folder`, `album` or `tag`: what a destination is on this service. */
    val destinationKind: String = "folder",
    /**
     * Media-type patterns the service takes, such as images and videos only; null takes anything.
     */
    val acceptedTypes: List<String>? = null,
    val defaultDestination: String? = null,
    val lastDestination: String? = null,
    val isHealthy: Boolean = true,
    val lastError: String? = null,
) {

    /** Whether an attachment of [type] could land here: a photo library refuses a PDF. */
    fun accepts(type: String?): Boolean {
        val patterns = acceptedTypes ?: return true
        val mime = type?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (mime.isEmpty()) return false

        return patterns.any { pattern ->
            if (pattern.endsWith("/*")) mime.startsWith(pattern.removeSuffix("*"))
            else mime == pattern.lowercase()
        }
    }
}

/** `Integration/get`: every connection "Save to…" offers, the user's and not an account's. */
class IntegrationGet : JmapMethod<IntegrationGetResult> {

    override val name = "Integration/get"

    override fun arguments(): JsonObject = buildJsonObject { put("ids", JsonNull) }

    override fun decode(json: Json, arguments: JsonObject): IntegrationGetResult =
        json.decodeFromJsonElement(IntegrationGetResult.serializer(), arguments)
}

@Serializable
data class IntegrationGetResult(val state: String = "", val list: List<Integration> = emptyList())

/**
 * `Integration/upload`: the server saves [blobIds], attachments of [accountId], to [integrationId]
 * — the file never passes through the phone. Without [destination] each goes where the connection
 * saves by default, as a save without the picker does on the web.
 */
class IntegrationUpload(
    private val accountId: AccountId,
    private val integrationId: String,
    private val blobIds: List<String>,
    private val destination: String? = null,
) : JmapMethod<IntegrationUploadResult> {

    override val name = "Integration/upload"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        put("integrationId", integrationId)
        put("blobIds", buildJsonArray { blobIds.forEach { add(it) } })
        destination?.let { put("destination", it) }
    }

    override fun decode(json: Json, arguments: JsonObject): IntegrationUploadResult =
        json.decodeFromJsonElement(IntegrationUploadResult.serializer(), arguments)
}

@Serializable
data class IntegrationUploadResult(
    val uploaded: List<String> = emptyList(),
    val notUploaded: Map<String, SetError> = emptyMap(),
)
