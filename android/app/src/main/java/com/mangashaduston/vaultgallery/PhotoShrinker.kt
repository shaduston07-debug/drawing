package com.mangashaduston.vaultgallery

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max

/**
 * Makes photos smaller for zips: at most [MAX_SIDE] pixels on the longest side (still sharp on any
 * phone or computer screen), saved as a high-quality JPEG, the right way up, with the original
 * date, location and camera details kept.
 */
object PhotoShrinker {
    const val MAX_SIDE = 3072
    const val QUALITY = 85
    /** Photos smaller than this are already small: they're kept as they are. */
    const val SMALL_ENOUGH = 400 * 1024

    private val NEVER_SHRINK = setOf("gif")

    private val EXIF_TAGS = listOf(
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
        ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL,
        ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
    )

    /**
     * Returns a smaller JPEG for [original], or null to keep the original: when it's already small,
     * a GIF, unreadable, or shrinking wouldn't save at least 15%.
     */
    fun shrink(original: ByteArray, ext: String, tempDir: File, size: PhotoSize = PhotoSize.High): ByteArray? {
        if (original.size < size.smallEnough || ext.lowercase() in NEVER_SHRINK) return null
        val bitmap = runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(original))) { decoder, info, _ ->
                val longest = max(info.size.width, info.size.height)
                if (longest > size.maxSide) {
                    val scale = size.maxSide.toFloat() / longest
                    decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }.getOrNull() ?: return null

        val temp = File(tempDir, "shrink-${System.nanoTime()}.jpg")
        try {
            temp.outputStream().use { out ->
                // Transparent areas (PNG) become white rather than black.
                val opaque = if (bitmap.hasAlpha()) {
                    Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).also {
                        val canvas = android.graphics.Canvas(it)
                        canvas.drawColor(android.graphics.Color.WHITE)
                        canvas.drawBitmap(bitmap, 0f, 0f, null)
                    }
                } else bitmap
                opaque.compress(Bitmap.CompressFormat.JPEG, size.quality, out)
                if (opaque !== bitmap) opaque.recycle()
            }
            bitmap.recycle()
            copyExif(original, temp)
            val shrunk = temp.readBytes()
            return if (shrunk.size < original.size * 0.85) shrunk else null
        } catch (e: Exception) {
            return null
        } finally {
            temp.delete()
        }
    }

    private fun copyExif(original: ByteArray, target: File) {
        runCatching {
            val from = ExifInterface(ByteArrayInputStream(original))
            val to = ExifInterface(target)
            for (tag in EXIF_TAGS) from.getAttribute(tag)?.let { to.setAttribute(tag, it) }
            // The pixels were already turned the right way up when decoding.
            to.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            to.saveAttributes()
        }
    }
}
