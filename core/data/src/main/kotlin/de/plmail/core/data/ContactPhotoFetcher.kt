package de.plmail.core.data

import coil3.ImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import de.plmail.jmap.protocol.ContactId
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import okio.Buffer

/**
 * How a contact's photo is named to the image loader (#117): the card's id and its `updated`, which
 * moves whenever the card does — so a changed photo is a new name, and no cache serves the old one.
 */
object ContactPhotoUri {
    const val SCHEME = "plmail-contact"

    fun of(id: ContactId, updated: String?): String =
        "$SCHEME://photo?id=${encode(id.value)}&v=${encode(updated.orEmpty())}"

    /** The id and the version, or null when [uri] is not one of these. */
    fun parse(uri: String): Pair<ContactId, String?>? {
        val parsed = runCatching { URI(uri) }.getOrNull() ?: return null
        if (parsed.scheme != SCHEME) return null

        val parts =
            parsed.rawQuery.orEmpty().split('&').associate {
                it.substringBefore('=') to decode(it.substringAfter('=', ""))
            }
        val id = parts["id"]?.takeIf { it.isNotEmpty() } ?: return null

        return ContactId(id) to parts["v"]?.takeIf { it.isNotEmpty() }
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")

    private fun decode(value: String) = URLDecoder.decode(value, "UTF-8")
}

/**
 * Hands the image loader a contact's photo from [ContactsRepository.photo]. No photo is an error,
 * as for [SenderPictureFetcher], so the initials underneath stay what is seen.
 */
class ContactPhotoFetcher(
    private val id: ContactId,
    private val updated: String?,
    private val options: Options,
    private val contacts: ContactsRepository,
) : Fetcher {

    override suspend fun fetch(): FetchResult {
        val photo = contacts.photo(id, updated) ?: throw IllegalStateException("No photo for $id.")

        return SourceFetchResult(
            source = ImageSource(Buffer().write(photo.bytes), options.fileSystem),
            mimeType = photo.mediaType,
            dataSource = DataSource.DISK,
        )
    }

    class Factory(private val contacts: ContactsRepository) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (data.scheme != ContactPhotoUri.SCHEME) return null

            val (id, updated) = ContactPhotoUri.parse(data.toString()) ?: return null

            return ContactPhotoFetcher(id, updated, options, contacts)
        }
    }
}
