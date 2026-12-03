package de.plmail.feature.contacts

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.graphics.scale
import java.io.ByteArrayOutputStream

/**
 * The picked picture at most [PHOTO_EDGE] pixels on its longer side, as a JPEG: what goes in the
 * card, and a preview. The server keeps a photo as it is given, and a phone camera's twelve
 * megapixels would travel inside every card read after it.
 */
internal fun shrink(context: Context, uri: Uri): Pair<Bitmap, ByteArray>? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, bounds)
    }

    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PHOTO_EDGE) {
        sample *= 2
    }

    val decoded =
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(
                it,
                null,
                BitmapFactory.Options().apply { inSampleSize = sample },
            )
        } ?: return null
    val scale = PHOTO_EDGE.toFloat() / maxOf(decoded.width, decoded.height)
    val bitmap =
        if (scale < 1f) {
            decoded.scale((decoded.width * scale).toInt(), (decoded.height * scale).toInt())
        } else {
            decoded
        }
    val bytes =
        ByteArrayOutputStream().use {
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it)
            it.toByteArray()
        }

    bitmap to bytes
}
    .getOrNull()

private const val PHOTO_EDGE = 512
private const val JPEG_QUALITY = 85
