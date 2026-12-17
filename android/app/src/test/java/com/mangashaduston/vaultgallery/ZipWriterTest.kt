package com.mangashaduston.vaultgallery

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ZipWriterTest {
    private val tempDir = ApplicationProvider.getApplicationContext<android.app.Application>().cacheDir

    private fun entries(zip: ByteArray): Map<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zip)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                result[e.name] = z.readBytes()
            }
        }
        return result
    }

    @Test
    fun thousandsOfItemsAllGoIn() = runBlocking {
        val count = 3000
        val data = List(count) { Random.nextBytes(200 + it % 50) }
        // Many phones name photos the same in different folders: every name must stay unique.
        val sources = List(count) { i ->
            ZipSource("IMG_${i % 1000}.jpg", 0, isVideo = i % 7 == 0, sizeBytes = data[i].size.toLong()) { ByteArrayInputStream(data[i]) }
        }
        var lastProgress = 0
        val out = ByteArrayOutputStream()
        val stats = Zipper.writeZip(sources, out, tempDir) { lastProgress = it }
        assertEquals(count, stats.written)
        assertEquals(0, stats.skipped)
        assertEquals(count, lastProgress)
        val zip = entries(out.toByteArray())
        assertEquals(count, zip.size)
        assertTrue(zip.containsKey("IMG_5.jpg") && zip.containsKey("IMG_5 (2).jpg") && zip.containsKey("IMG_5 (3).jpg"))
        // Contents are exact (these are small photos and videos, kept as they are).
        assertArrayEquals(data[5], zip.getValue("IMG_5.jpg"))
    }

    @Test
    fun unreadableAndOutOfMemoryItemsDontStopTheZip() = runBlocking {
        val good = Random.nextBytes(1000)
        val huge = Random.nextBytes(3000)
        val sources = listOf(
            ZipSource("a.jpg", 0, false, 1000) { ByteArrayInputStream(good) },
            ZipSource("gone.jpg", 0, false, 1000) { null },
            ZipSource("broken.jpg", 0, false, 1000) { throw IOException("deleted") },
            // Running out of memory while reading it: it is then streamed as it is instead.
            ZipSource("oom.jpg", 0, false, 1000, open = object : () -> InputStream? {
                var calls = 0
                override fun invoke(): InputStream? {
                    calls++
                    if (calls == 1) throw OutOfMemoryError("test")
                    return ByteArrayInputStream(good)
                }
            }),
            // Bigger than the in-memory limit: streamed, never read into memory at once.
            ZipSource("panorama.jpg", 0, false, Zipper.MAX_PHOTO_IN_MEMORY + 1) { ByteArrayInputStream(huge) },
            ZipSource("clip.mp4", 0, true, 3000) { ByteArrayInputStream(huge) },
        )
        val out = ByteArrayOutputStream()
        val stats = Zipper.writeZip(sources, out, tempDir)
        assertEquals(4, stats.written)
        assertEquals(2, stats.skipped)
        val zip = entries(out.toByteArray())
        assertEquals(listOf("a.jpg", "oom.jpg", "panorama.jpg", "clip.mp4"), zip.keys.toList())
        assertArrayEquals(good, zip.getValue("oom.jpg"))
        assertArrayEquals(huge, zip.getValue("panorama.jpg"))
    }

    @Test
    fun stopsBeforeThePhoneRunsOutOfSpace() = runBlocking {
        var free = Zipper.MIN_FREE_BYTES + 10_000
        val sources = List(10) { ZipSource("p$it.jpg", 0, false, 4000) { ByteArrayInputStream(ByteArray(4000)) } }
        try {
            Zipper.writeZip(sources, ByteArrayOutputStream(), tempDir, freeSpace = { free }) { free -= 4000 }
            fail("expected to stop")
        } catch (e: Zipper.OutOfSpaceException) {
            // expected
        }
    }

    @Test
    fun noLeftoverTempFiles() = runBlocking {
        Zipper.writeZip(List(20) { ZipSource("x$it.png", 0, false, 500_000) { ByteArrayInputStream(Random.nextBytes(500_000)) } },
            ByteArrayOutputStream(), tempDir)
        assertTrue(tempDir.listFiles().orEmpty().none { it.name.startsWith("shrink-") })
    }

    @Test
    fun videosCanBeLeftOutMadeSmallerOrKeptWhenShrinkingFails() = runBlocking {
        val photo = Random.nextBytes(500)
        val big = Random.nextBytes(10_000)
        fun sources() = listOf(
            ZipSource("a.jpg", 0, false, 500, open = { ByteArrayInputStream(photo) }),
            ZipSource("ok.mov", 0, true, 10_000, open = { ByteArrayInputStream(big) }),
            ZipSource("fails.mov", 0, true, 10_000, open = { ByteArrayInputStream(big) }),
        )
        // Leave out: only the photo.
        var out = ByteArrayOutputStream()
        var stats = Zipper.writeZip(sources(), out, tempDir, options = ZipOptions(videos = VideoChoice.LeaveOut))
        assertEquals(listOf("a.jpg"), entries(out.toByteArray()).keys.toList())
        assertEquals(2, stats.leftOutVideos)

        // Smaller: one shrinks, the other fails and goes in as it is.
        val small = Random.nextBytes(1000)
        out = ByteArrayOutputStream()
        stats = Zipper.writeZip(sources(), out, tempDir, options = ZipOptions(videos = VideoChoice.Smaller),
            shrinkVideo = { src ->
                when (src.name) {
                    "ok.mov" -> File(tempDir, "v-test.mp4").apply { writeBytes(small) }
                    else -> throw IllegalStateException("encoder failed")
                }
            })
        val zip = entries(out.toByteArray())
        assertEquals(listOf("a.jpg", "ok.mp4", "fails.mov"), zip.keys.toList())
        assertArrayEquals(small, zip.getValue("ok.mp4"))
        assertArrayEquals(big, zip.getValue("fails.mov"))
        assertEquals(1, stats.shrunkVideos)
        assertEquals(3, stats.written)
        assertTrue("the smaller copy is deleted after use", !File(tempDir, "v-test.mp4").exists())
    }
}
