package de.plmail.core.data

import coil3.ImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import okio.Buffer

/**
 * How a connection file's preview is named to the image loader (#182): the connection and the
 * file's opaque id. A preview of a file does not change, so the name needs no version.
 */
object IntegrationThumbnailUri {
    const val SCHEME = "plmail-integration"

    fun of(integrationId: String, fileId: String): String =
        "$SCHEME://thumbnail?i=${encode(integrationId)}&f=${encode(fileId)}"

    /** The connection and the file, or null when [uri] is not one of these. */
    fun parse(uri: String): Pair<String, String>? {
        val parsed = runCatching { URI(uri) }.getOrNull() ?: return null
        if (parsed.scheme != SCHEME) return null

        val parts =
            parsed.rawQuery.orEmpty().split('&').associate {
                it.substringBefore('=') to decode(it.substringAfter('=', ""))
            }
        val integration = parts["i"]?.takeIf { it.isNotEmpty() } ?: return null
        val file = parts["f"]?.takeIf { it.isNotEmpty() } ?: return null

        return integration to file
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")

    private fun decode(value: String) = URLDecoder.decode(value, "UTF-8")
}

/**
 * Hands the image loader a preview from [IntegrationsRepository.thumbnail], through the account's
 * credential and pinned transport rather than the loader's own network stack. No preview is an
 * error, as for [ContactPhotoFetcher], so the file's icon underneath stays what is seen.
 */
class IntegrationThumbnailFetcher(
    private val integrationId: String,
    private val fileId: String,
    private val options: Options,
    private val integrations: IntegrationsRepository,
) : Fetcher {

    override suspend fun fetch(): FetchResult {
        val thumbnail =
            integrations.thumbnail(integrationId, fileId)
                ?: throw IllegalStateException("No preview for $fileId.")

        return SourceFetchResult(
            source = ImageSource(Buffer().write(thumbnail.bytes), options.fileSystem),
            mimeType = thumbnail.type,
            dataSource = DataSource.NETWORK,
        )
    }

    class Factory(private val integrations: IntegrationsRepository) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (data.scheme != IntegrationThumbnailUri.SCHEME) return null

            val (integration, file) = IntegrationThumbnailUri.parse(data.toString()) ?: return null

            return IntegrationThumbnailFetcher(integration, file, options, integrations)
        }
    }
}
