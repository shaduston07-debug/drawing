package com.mangashaduston.vaultgallery

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

data class ZipImportResult(val added: Int, val skipped: Int, val failedZips: Int, val outOfSpace: Boolean)

/**
 * Reads photos and videos out of .zip files straight into the vault: each one is streamed from
 * the zip into the vault's private folder. Nothing is unpacked anywhere else first.
 * Other files in the zip (documents, macOS "__MACOSX" metadata, hidden files) are left out.
 */
internal class ZipImporter(
    private val context: Context,
    /** Saves one entry into the vault. Returns false if it couldn't be read. */
    private val addEntry: suspend (originalName: String, isVideo: Boolean, ext: String, open: () -> InputStream) -> Boolean,
) {
    var added = 0
        private set
    var skipped = 0
        private set

    /** Imports one zip. Throws if the zip can't be read at all. */
    suspend fun import(uri: Uri) {
        val done = HashSet<String>()
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("can't open")
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory) handle(entry.name) { NonClosing(zip) }
                    done += entry.name
                }
            }
            if (done.isEmpty()) throw IOException("not a zip")
        } catch (e: IOException) {
            if (e is OutOfSpace) throw e
            // Some zips (made by certain apps) can only be read with random access. Fall back to a
            // temporary copy inside this app's private cache, deleted straight after.
            val temp = File(context.cacheDir, "import-${System.nanoTime()}.zip")
            try {
                (context.contentResolver.openInputStream(uri) ?: throw e).use { inp ->
                    temp.outputStream().use { inp.copyTo(it) }
                }
                ZipFile(temp).use { zip ->
                    for (entry in zip.entries()) {
                        if (entry.isDirectory || entry.name in done) continue
                        handle(entry.name) { zip.getInputStream(entry) }
                    }
                }
            } finally {
                temp.delete()
            }
        }
    }

    private suspend fun handle(path: String, open: () -> InputStream) {
        val name = path.substringAfterLast('/').substringAfterLast('\\')
        if (name.isEmpty() || name.startsWith(".") || path.startsWith("__MACOSX/") || path.contains("/__MACOSX/")) return
        val ext = name.substringAfterLast('.', "").lowercase()
        val isVideo = when (ext) {
            in IMAGE_EXTENSIONS -> false
            in VIDEO_EXTENSIONS -> true
            else -> {
                skipped++
                return
            }
        }
        if (addEntry(name, isVideo, ext, open)) added++ else skipped++
    }

    /** Lets an entry be read to its end without closing the whole zip. */
    private class NonClosing(private val zip: ZipInputStream) : InputStream() {
        override fun read() = zip.read()
        override fun read(b: ByteArray, off: Int, len: Int) = zip.read(b, off, len)
        override fun close() = zip.closeEntry()
    }

    class OutOfSpace : IOException("not enough storage")

    companion object {
        val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "heic", "heif", "webp", "gif", "bmp", "dng", "avif")
        val VIDEO_EXTENSIONS = setOf("mp4", "mov", "m4v", "3gp", "webm", "mkv", "avi")
    }
}
