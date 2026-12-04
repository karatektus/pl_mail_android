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
    /** Whether the reader's "Save to" offers it. Absent on a server from before #176: true. */
    val canUpload: Boolean = true,
    /** Whether the composer's "Attach from" offers it (#176). */
    val canAttach: Boolean = false,
    /** Whether its files have previews at the session's `thumbnailUrl` (#182, pl_mail#943). */
    val canThumbnail: Boolean = false,
    /**
     * A photo library (Immich, Google Photos), which the picker draws as a grid of photos, as the
     * web's does, rather than a list of names (#182).
     */
    val isMediaLibrary: Boolean = false,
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

/**
 * One thing in a connection's folder (#176): a file, or a folder to open. Ids are opaque. [kind] is
 * `file`, `folder` or `person`: a person in a photo library opens like a folder and has a portrait.
 */
@Serializable
data class IntegrationEntry(
    val id: String,
    val name: String,
    val kind: String = "file",
    val isFolder: Boolean = false,
    val size: Long? = null,
    val type: String? = null,
    val modifiedAt: String? = null,
) {
    val isPerson: Boolean
        get() = kind == "person"
}

/** `Integration/browse`: one folder of [integrationId], its root when [folderId] is null. */
class IntegrationBrowse(
    private val integrationId: String,
    private val folderId: String? = null,
    private val cursor: String? = null,
    private val query: String? = null,
) : JmapMethod<IntegrationBrowseResult> {

    override val name = "Integration/browse"

    override fun arguments(): JsonObject = buildJsonObject {
        put("integrationId", integrationId)
        folderId?.let { put("folderId", it) }
        cursor?.let { put("cursor", it) }
        query?.let { put("query", it) }
    }

    override fun decode(json: Json, arguments: JsonObject): IntegrationBrowseResult =
        json.decodeFromJsonElement(IntegrationBrowseResult.serializer(), arguments)
}

@Serializable
data class IntegrationBrowseResult(
    val entries: List<IntegrationEntry> = emptyList(),
    /** Root first, this folder last. */
    val breadcrumb: List<IntegrationEntry> = emptyList(),
    val shortcuts: List<IntegrationEntry> = emptyList(),
    val nextCursor: String? = null,
    val canSearch: Boolean = false,
    /** A photo library's months, newest first, for the date bar (#182); empty elsewhere. */
    val buckets: List<TimelineBucket> = emptyList(),
)

/**
 * One month of a photo library (#182, pl_mail#943): browsing `timeline` from [cursor] opens the
 * library there. [label] is the year, [title] the month as the readout names it.
 */
@Serializable
data class TimelineBucket(
    val cursor: String,
    val label: String = "",
    val count: Int = 0,
    val title: String = "",
    /** The month, `2026-07`, to name in the app's language; [title] is English (pl_mail#943). */
    val month: String? = null,
)

/**
 * `Integration/fetch`: the server downloads [fileIds] from [integrationId] and keeps each as an
 * upload of [accountId] (#176), whose blob id attaches like a file sent from the phone.
 */
class IntegrationFetch(
    private val accountId: AccountId,
    private val integrationId: String,
    private val fileIds: List<String>,
) : JmapMethod<IntegrationFetchResult> {

    override val name = "Integration/fetch"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        put("integrationId", integrationId)
        put("fileIds", buildJsonArray { fileIds.forEach { add(it) } })
    }

    override fun decode(json: Json, arguments: JsonObject): IntegrationFetchResult =
        json.decodeFromJsonElement(IntegrationFetchResult.serializer(), arguments)
}

@Serializable
data class FetchedFile(
    val blobId: String,
    val type: String = "application/octet-stream",
    val size: Long = 0,
    val name: String = "",
)

@Serializable
data class IntegrationFetchResult(
    val created: Map<String, FetchedFile> = emptyMap(),
    val notCreated: Map<String, SetError> = emptyMap(),
)
