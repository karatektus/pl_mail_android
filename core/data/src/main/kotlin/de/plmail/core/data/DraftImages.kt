package de.plmail.core.data

import coil3.ImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import de.plmail.core.database.PlMailDatabase
import de.plmail.jmap.protocol.AccountId
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton
import okio.Buffer

/**
 * An image in a message's text that is on the server and not on this phone (#153): one in a
 * reopened draft, or in the message a reply or forward quotes. The composer's editor draws it from
 * here, through the account's own credential, the way [SenderPictureFetcher] draws a picture.
 */
object DraftImageUri {
    const val SCHEME = "plmail-blob"

    fun of(accountKey: String, blobId: String, type: String): String =
        "$SCHEME://image?account=${encode(accountKey)}&blob=${encode(blobId)}&type=${encode(type)}"

    /** The account, the blob and its type, or null when [uri] is not one of these. */
    fun parse(uri: String): Triple<String, String, String>? {
        val parsed = runCatching { URI(uri) }.getOrNull() ?: return null
        if (parsed.scheme != SCHEME) return null

        val parts =
            parsed.rawQuery.orEmpty().split('&').associate {
                it.substringBefore('=') to decode(it.substringAfter('=', ""))
            }
        val account = parts["account"]?.takeIf { it.isNotEmpty() } ?: return null
        val blob = parts["blob"]?.takeIf { it.isNotEmpty() } ?: return null

        return Triple(account, blob, parts["type"].orEmpty().ifEmpty { "image/*" })
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")

    private fun decode(value: String) = URLDecoder.decode(value, "UTF-8")
}

/** Downloads [DraftImageUri] images for the image loader. */
@Singleton
class DraftImages
@Inject
constructor(private val clients: AccountClients, private val database: PlMailDatabase) {

    suspend fun load(accountKey: String, blobId: String, type: String): ByteArray? {
        val account = database.accounts().byUid(accountKey) ?: return null
        val client = clients.forAccount(accountKey) ?: return null

        val out = ByteArrayOutputStream()
        client.download(AccountId(account.accountId), blobId, "image", type, out)

        return out.toByteArray()
    }
}

class DraftImageFetcher(
    private val accountKey: String,
    private val blobId: String,
    private val type: String,
    private val options: Options,
    private val images: DraftImages,
) : Fetcher {

    override suspend fun fetch(): FetchResult {
        val bytes =
            images.load(accountKey, blobId, type)
                ?: throw IllegalStateException("No image $blobId on the server.")

        return SourceFetchResult(
            source = ImageSource(Buffer().write(bytes), options.fileSystem),
            mimeType = type,
            dataSource = DataSource.NETWORK,
        )
    }

    class Factory(private val images: DraftImages) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (data.scheme != DraftImageUri.SCHEME) return null

            val (accountKey, blobId, type) = DraftImageUri.parse(data.toString()) ?: return null

            return DraftImageFetcher(accountKey, blobId, type, options, images)
        }
    }
}
