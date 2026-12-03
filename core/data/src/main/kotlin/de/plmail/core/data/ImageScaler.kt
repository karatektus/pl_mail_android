package de.plmail.core.data

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import java.io.ByteArrayOutputStream

/**
 * The size images are sent at (#100), as the web composer offers it (pl_mail#502): the longest
 * side, never made bigger. [ORIGINAL] sends the file untouched.
 */
enum class ImageSize(val maxSide: Int?) {
    ORIGINAL(null),
    LARGE(2048),
    MEDIUM(1280),
    SMALL(800),
}

/** An image as it is sent: its bytes, and its type and name, which a HEIC photo changes. */
class ScaledImage(val bytes: ByteArray, val type: String, val name: String)

/**
 * Makes a photo smaller before it is uploaded (#100).
 *
 * The photo's rotation is applied first, as the camera recorded it, since the smaller file carries
 * no metadata to say it — which is also the point: the GPS position and the rest of the original's
 * EXIF stay on the phone. JPEG stays JPEG, PNG and WebP keep their format, and HEIC, which not
 * every recipient opens, becomes a JPEG. GIF is left alone: scaling one keeps a single frame.
 */
// The platform ExifInterface, not AndroidX's: from API 24 it reads a stream and every
// orientation, and minSdk is 31, so the library would add a dependency and nothing else.
@SuppressLint("ExifInterface")
object ImageScaler {

    private const val JPEG_QUALITY = 85

    /** Whether [type] is an image this scales; every other file is sent as it is. */
    fun isScalable(type: String): Boolean = formatOf(type) != null

    /**
     * [bytes] at [maxSide], or null where they go as they are: not an image this scales, one
     * already that small, or one that does not decode.
     */
    fun scale(bytes: ByteArray, type: String, name: String, maxSide: Int): ScaledImage? {
        val format = formatOf(type) ?: return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) return null

        val (targetWidth, targetHeight) = targetSize(width, height, maxSide) ?: return null

        val decoded =
            BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sampleSize(width, height, maxSide) },
            ) ?: return null

        val scaled = Bitmap.createScaledBitmap(decoded, targetWidth, targetHeight, true)
        if (scaled !== decoded) decoded.recycle()

        val upright = scaled.oriented(orientationOf(bytes))

        val out = ByteArrayOutputStream()
        val quality = if (format == Bitmap.CompressFormat.PNG) 100 else JPEG_QUALITY
        upright.compress(format, quality, out)
        upright.recycle()

        val sentType = sentType(type)

        return ScaledImage(out.toByteArray(), sentType, sentName(name, type))
    }

    /**
     * The size [width] by [height] is sent at, longest side [maxSide], or null where it is already
     * no bigger than that.
     */
    internal fun targetSize(width: Int, height: Int, maxSide: Int): Pair<Int, Int>? {
        val longest = maxOf(width, height)
        if (longest <= maxSide) return null

        val ratio = maxSide.toDouble() / longest

        return maxOf(1, Math.round(width * ratio).toInt()) to
            maxOf(1, Math.round(height * ratio).toInt())
    }

    /** The largest power of two to decode at that still leaves at least [maxSide]. */
    internal fun sampleSize(width: Int, height: Int, maxSide: Int): Int {
        var sample = 1
        while (maxOf(width, height) / (sample * 2) >= maxSide) sample *= 2
        return sample
    }

    /** What a scaled [type] is sent as: a HEIC photo as a JPEG, the rest as they were. */
    internal fun sentType(type: String): String =
        when (val bare = bare(type)) {
            "image/heic",
            "image/heif",
            "image/jpg" -> "image/jpeg"
            else -> bare
        }

    /** [name] with the extension [sentType] wants, where the type changed. */
    internal fun sentName(name: String, type: String): String {
        if (sentType(type) == bare(type) || bare(type) == "image/jpg") return name

        val stem = name.substringBeforeLast('.', name)

        return "$stem.jpg"
    }

    private fun formatOf(type: String): Bitmap.CompressFormat? =
        when (bare(type)) {
            "image/jpeg",
            "image/jpg",
            "image/heic",
            "image/heif" -> Bitmap.CompressFormat.JPEG
            "image/png" -> Bitmap.CompressFormat.PNG
            "image/webp" -> Bitmap.CompressFormat.WEBP_LOSSY
            else -> null
        }

    private fun bare(type: String): String = type.substringBefore(';').trim().lowercase()

    private fun orientationOf(bytes: ByteArray): Int = runCatching {
        android.media
            .ExifInterface(bytes.inputStream())
            .getAttributeInt(
                android.media.ExifInterface.TAG_ORIENTATION,
                android.media.ExifInterface.ORIENTATION_NORMAL,
            )
    }
        .getOrDefault(android.media.ExifInterface.ORIENTATION_NORMAL)

    private fun Bitmap.oriented(orientation: Int): Bitmap {
        val matrix = Matrix()

        when (orientation) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            android.media.ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            android.media.ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return this
        }

        val turned = Bitmap.createBitmap(this, 0, 0, width, height, matrix, true)
        if (turned !== this) recycle()
        return turned
    }
}
