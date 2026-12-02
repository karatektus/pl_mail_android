package de.plmail.core.data

import coil3.ImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import de.plmail.core.database.SenderPictureUri
import okio.Buffer

/**
 * Hands the image loader a sender picture named by [SenderPictureUri], from [SenderPictures].
 *
 * No picture is an error rather than an empty result, so the loader draws nothing over the initials
 * underneath — which is what "no picture" looks like.
 */
class SenderPictureFetcher(
    private val accountKey: String,
    private val path: String,
    private val options: Options,
    private val pictures: SenderPictures,
) : Fetcher {

    override suspend fun fetch(): FetchResult {
        val picture =
            pictures.load(accountKey, path)
                ?: throw IllegalStateException("No sender picture at $path.")

        return SourceFetchResult(
            source = ImageSource(Buffer().write(picture.bytes), options.fileSystem),
            mimeType = picture.mimeType,
            dataSource = DataSource.DISK,
        )
    }

    class Factory(private val pictures: SenderPictures) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (data.scheme != SenderPictureUri.SCHEME) return null

            val (accountKey, path) = SenderPictureUri.parse(data.toString()) ?: return null

            return SenderPictureFetcher(accountKey, path, options, pictures)
        }
    }
}
