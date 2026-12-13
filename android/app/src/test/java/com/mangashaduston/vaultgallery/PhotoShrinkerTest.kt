package com.mangashaduston.vaultgallery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoShrinkerTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()

    /** A 12-megapixel photo-like JPEG (4000 x 3000, fine detail) taken at a known date and place. */
    private fun cameraPhoto(): ByteArray {
        val w = 4000
        val h = 3000
        val random = Random(1)
        // A gradient with per-pixel grain, so it compresses like a real camera photo (several MB).
        val pixels = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val r = (x * 200 / w + random.nextInt(56)).coerceAtMost(255)
            val g = (y * 200 / h + random.nextInt(56)).coerceAtMost(255)
            val b = (100 + random.nextInt(56))
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val bitmap = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        val file = File(context.cacheDir, "camera.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 97, it) }
        ExifInterface(file).apply {
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2025:07:14 18:22:05")
            setAttribute(ExifInterface.TAG_MAKE, "Xiaomi")
            setLatLong(48.8584, 2.2945)
            saveAttributes()
        }
        return file.readBytes().also { assertTrue("test photo should be camera-sized, was ${it.size}", it.size > 2_000_000) }
    }

    @Test
    fun bigPhotosBecomeMuchSmallerButKeepTheirDetails() {
        val original = cameraPhoto()
        val smaller = PhotoShrinker.shrink(original, "jpg", context.cacheDir)
        assertNotNull(smaller)
        smaller!!
        println("original ${original.size / 1024} KB -> ${smaller.size / 1024} KB")
        assertTrue("expected at least 15% smaller", smaller.size < original.size * 0.85)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(smaller, 0, smaller.size, bounds)
        assertEquals(PhotoShrinker.MAX_SIDE, maxOf(bounds.outWidth, bounds.outHeight))
        assertEquals(3072 * 3 / 4, minOf(bounds.outWidth, bounds.outHeight))

        val exif = ExifInterface(ByteArrayInputStream(smaller))
        assertEquals("2025:07:14 18:22:05", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertEquals("Xiaomi", exif.getAttribute(ExifInterface.TAG_MAKE))
        val latLong = exif.latLong!!
        assertEquals(48.8584, latLong[0], 0.001)
        assertEquals(2.2945, latLong[1], 0.001)
    }

    @Test
    fun smallPhotosAndGifsAreKeptAsTheyAre() {
        val small = ByteArrayOutputStream().also {
            Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it)
        }.toByteArray()
        assertNull(PhotoShrinker.shrink(small, "jpg", context.cacheDir))
        assertNull(PhotoShrinker.shrink(cameraPhoto(), "gif", context.cacheDir))
    }

    @Test
    fun unreadableFilesAreKeptAsTheyAre() {
        assertNull(PhotoShrinker.shrink(Random.nextBytes(600_000), "jpg", context.cacheDir))
        assertTrue(context.cacheDir.listFiles().orEmpty().none { it.name.startsWith("shrink-") })
    }
}
