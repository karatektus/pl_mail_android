package de.plmail.jmap.methods

import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.JmapMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * `AttachmentPreview/get` (#285, #286, pl_mail#1404): what the server can show of attachments.
 *
 * The server decides, so the app keeps no list of formats: a [AttachmentPreview.KIND_PAGE] is a
 * document to open in a WebView at [AttachmentPreview.url], an [AttachmentPreview.KIND_ARCHIVE]
 * comes with its listing, and [AttachmentPreview.KIND_NONE] says why not, after which the app hands
 * the file to another one as before. Needs
 * [de.plmail.jmap.protocol.Capability.USING_ATTACHMENT_PREVIEW].
 */
class AttachmentPreviewGet(private val accountId: AccountId, private val blobIds: List<String>) :
    JmapMethod<AttachmentPreviewGetResult> {

    override val name = "AttachmentPreview/get"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        putJsonArray("blobIds") { blobIds.forEach { add(JsonPrimitive(it)) } }
    }

    override fun decode(json: Json, arguments: JsonObject): AttachmentPreviewGetResult =
        json.decodeFromJsonElement(AttachmentPreviewGetResult.serializer(), arguments)
}

@Serializable
data class AttachmentPreviewGetResult(
    val accountId: String = "",
    val list: List<AttachmentPreview> = emptyList(),
    val notFound: List<String> = emptyList(),
)

@Serializable
data class AttachmentPreview(
    val blobId: String,
    val kind: String,
    /** The server's name for the format, `docx`, `xlsx`, `zip`; null where it has no reader. */
    val format: String? = null,
    /**
     * For a page: good until [expires], for everything the page loads. `theme`, `lang` and
     * `textSize` may be added as query parameters.
     */
    val url: String? = null,
    val expires: String? = null,
    val archive: ArchiveListing? = null,
    /** For none: `unsupported`, `encrypted`, `tooLarge` or `unreadable`. */
    val reason: String? = null,
) {
    companion object {
        const val KIND_PAGE = "page"
        const val KIND_ARCHIVE = "archive"
        const val KIND_NONE = "none"
    }
}

/**
 * What is inside an archive, as the web lists it. [files] and [size] are a lower bound when
 * [complete] is false (a large `.tar.gz` the server stopped unpacking); [truncated] means entries
 * were left off.
 */
@Serializable
data class ArchiveListing(
    val files: Int = 0,
    val size: Long = 0,
    val complete: Boolean = true,
    val truncated: Boolean = false,
    val encrypted: Boolean = false,
    /** In the order to draw them, depth first, each folder before what is in it. */
    val entries: List<ArchiveEntry> = emptyList(),
)

@Serializable
data class ArchiveEntry(
    val path: String,
    val name: String,
    val depth: Int = 0,
    val isFolder: Boolean = false,
    val size: Long = 0,
    /** UTCDate, or null where the archive does not say. */
    val modified: String? = null,
    val encrypted: Boolean = false,
)
