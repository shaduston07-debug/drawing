package com.mangashaduston.vaultgallery

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.robolectric.Shadows.shadowOf
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ZipImportTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()

    /**
     * Runs [block] the way the app does: started on the main thread, with the main looper free to
     * run the work the import posts back to it (blocking the main thread here would deadlock).
     */
    private fun onMain(block: suspend () -> Unit) {
        val job = CoroutineScope(Dispatchers.Main.immediate).async { block() }
        val deadline = System.currentTimeMillis() + 60_000
        while (!job.isCompleted) {
            check(System.currentTimeMillis() < deadline) { "timed out" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        runBlocking { job.await() }
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray?>): Uri {
        val file = File(context.cacheDir, "test-${System.nanoTime()}.zip")
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                if (bytes != null) zip.write(bytes)
                zip.closeEntry()
            }
        }
        return Uri.fromFile(file)
    }

    @Test
    fun photosAndVideosGoIntoTheVaultAndOtherFilesAreLeftOut() = onMain {
        val photo = Random.nextBytes(300_000)
        val png = Random.nextBytes(1000)
        val video = Random.nextBytes(500_000)
        val vault = VaultStore(context)
        val result = vault.importZips(listOf(zipOf(
            "IMG_0001.JPG" to photo,
            "holiday/beach.png" to png,
            "clips/" to null,
            "clips/VID_0002.mp4" to video,
            "notes.txt" to "hello".toByteArray(),
            "__MACOSX/._IMG_0001.JPG" to Random.nextBytes(10),
            ".DS_Store" to Random.nextBytes(10),
        )))
        assertEquals(3, result.added)
        assertEquals(1, result.skipped)   // notes.txt; macOS metadata isn't counted
        assertEquals(0, result.failedZips)
        assertEquals(setOf("IMG_0001.JPG", "beach.png", "VID_0002.mp4"), vault.items.map { it.originalName }.toSet())
        val byName = vault.items.associateBy { it.originalName }
        assertArrayEquals(photo, vault.file(byName.getValue("IMG_0001.JPG")).readBytes())
        assertArrayEquals(png, vault.file(byName.getValue("beach.png")).readBytes())
        assertArrayEquals(video, vault.file(byName.getValue("VID_0002.mp4")).readBytes())
        assertTrue(byName.getValue("VID_0002.mp4").isVideo)
        assertTrue(!byName.getValue("IMG_0001.JPG").isVideo)

        // Kept after the app restarts.
        val reloaded = VaultStore(context)
        assertEquals(setOf("IMG_0001.JPG", "beach.png", "VID_0002.mp4"), reloaded.items.map { it.originalName }.toSet())
        vault.eraseAll()
    }

    @Test
    fun pathsInsideTheZipCantWriteOutsideTheVault() = onMain {
        val vault = VaultStore(context)
        val result = vault.importZips(listOf(zipOf("../../../shared_prefs/evil.jpg" to Random.nextBytes(100))))
        assertEquals(1, result.added)
        val stored = vault.file(vault.items.first())
        assertEquals(File(context.filesDir, "vault/media").canonicalPath, stored.parentFile!!.canonicalPath)
        assertTrue(!File(context.filesDir.parentFile, "shared_prefs/evil.jpg").exists())
        assertEquals("evil.jpg", vault.items.first().originalName)
        vault.eraseAll()
    }

    @Test
    fun aFileThatIsntAZipIsReportedAndAddsNothing() = onMain {
        val bad = File(context.cacheDir, "bad.zip").apply { writeBytes(Random.nextBytes(5000)) }
        val vault = VaultStore(context)
        val result = vault.importZips(listOf(Uri.fromFile(bad)))
        assertEquals(0, result.added)
        assertEquals(1, result.failedZips)
        assertTrue(vault.items.isEmpty())
        // Its temporary copy is cleaned up.
        assertTrue(context.cacheDir.listFiles().orEmpty().none { it.name.startsWith("import-") })
    }

    @Test
    fun severalZipsAtOnce() = onMain {
        val vault = VaultStore(context)
        val result = vault.importZips(listOf(
            zipOf("a.jpg" to Random.nextBytes(10), "b.jpg" to Random.nextBytes(10)),
            zipOf("c.heic" to Random.nextBytes(10)),
        ))
        assertEquals(3, result.added)
        assertEquals(3, vault.items.size)
        vault.eraseAll()
    }
}
