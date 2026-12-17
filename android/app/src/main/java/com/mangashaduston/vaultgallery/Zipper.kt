package com.mangashaduston.vaultgallery

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * One file to put in a zip: its name inside the archive, its size if known (0 if not) and a way
 * to read it.
 */
class ZipSource(
    val name: String,
    val dateMs: Long,
    val isVideo: Boolean,
    val sizeBytes: Long = 0,
    /** For videos: where to read it for re-encoding, and how long it is. */
    val uri: Uri? = null,
    val durationMs: Long = 0,
    val open: () -> InputStream?,
)

/** A finished zip in the phone's Downloads folder. */
data class SavedZip(val uri: Uri, val name: String, val bytes: Long, val skipped: Int, val savedBytes: Long, val shrunkPhotos: Int, val shrunkVideos: Int = 0, val leftOutVideos: Int = 0)

/** What went into a zip. */
data class ZipStats(val written: Int, val skipped: Int, val shrunkPhotos: Int, val savedBytes: Long, val shrunkVideos: Int = 0, val leftOutVideos: Int = 0)

enum class ZipFailure { NothingReadable, OutOfSpace, CantWrite }

/**
 * Packs selected photos and videos into one .zip, written straight into the phone's Downloads
 * folder. It stays there, so it can be shared, emailed or opened again later without redoing it.
 * While it works, a notification keeps Android from stopping the app, even with the screen off.
 */
class Zipper(private val context: Context) {
    var progress by mutableStateOf<ImportProgress?>(null)
        private set
    /** The zip just saved, shown in a dialog until the user closes it. */
    var ready by mutableStateOf<SavedZip?>(null)
    var failure by mutableStateOf<ZipFailure?>(null)

    init {
        // Earlier versions built zips in the app's cache. Clear any left behind.
        File(context.cacheDir, "zips").deleteRecursively()
    }

    val busy: Boolean get() = progress != null

    suspend fun make(sources: List<ZipSource>, options: ZipOptions = ZipOptions()): SavedZip? {
        if (sources.isEmpty() || busy) return null
        progress = ImportProgress(0, sources.size)
        failure = null
        ZipService.start(context, sources.size)
        try {
            return withContext(Dispatchers.IO) { makeInDownloads(sources, options) }.also { ready = it }
        } finally {
            progress = null
            ZipService.stop(context)
        }
    }

    private suspend fun makeInDownloads(sources: List<ZipSource>, options: ZipOptions): SavedZip? {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "VaultGallery_$stamp.zip")
            put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = runCatching {
            resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
        }.getOrNull()
        if (uri == null) {
            setFailure(ZipFailure.CantWrite)
            return null
        }
        // The app's own folder on shared storage: same storage as Downloads, and always readable.
        val storage = context.getExternalFilesDir(null) ?: context.filesDir
        val stats = try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("can't write")
            writeZip(
                sources, out, context.cacheDir,
                freeSpace = { storage.usableSpace.takeIf { it > 0 } ?: Long.MAX_VALUE },
                options = options,
                shrinkVideo = { src ->
                    val uri = src.uri
                    if (uri == null) null else VideoShrinker.shrink(context, uri, src.sizeBytes, src.durationMs, context.cacheDir)
                },
            ) { done ->
                withContext(Dispatchers.Main) { progress = ImportProgress(done, sources.size) }
                ZipService.update(context, done, sources.size)
            }
        } catch (e: OutOfSpaceException) {
            null.also { setFailure(ZipFailure.OutOfSpace) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        } catch (e: Throwable) {
            null.also { setFailure(ZipFailure.CantWrite) }
        }
        if (stats == null || stats.written == 0) {
            runCatching { resolver.delete(uri, null, null) }
            if (stats != null) setFailure(ZipFailure.NothingReadable)
            return null
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        // MediaStore may have renamed it, e.g. "name (1).zip", if the name was taken.
        var name = "VaultGallery_$stamp.zip"
        var bytes = 0L
        runCatching {
            resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE), null, null, null)
                ?.use { c -> if (c.moveToFirst()) { name = c.getString(0) ?: name; bytes = c.getLong(1) } }
        }
        return SavedZip(uri, name, bytes, stats.skipped, stats.savedBytes, stats.shrunkPhotos, stats.shrunkVideos, stats.leftOutVideos)
    }

    private suspend fun setFailure(f: ZipFailure) = withContext(Dispatchers.Main) { failure = f }

    fun dismiss() {
        ready = null
        failure = null
    }

    class OutOfSpaceException : IOException("not enough storage")

    companion object {
        /** Stop before free space would drop below this, so the phone keeps working. */
        const val MIN_FREE_BYTES = 300L * 1024 * 1024
        /** Photos bigger than this go in as they are, so they're never all held in memory. */
        const val MAX_PHOTO_IN_MEMORY = 40L * 1024 * 1024

        /**
         * Writes [sources] as a zip to [out]. Videos, GIFs, small and huge photos go in as they
         * are, streamed; other photos are made smaller when that saves space. An unreadable item,
         * or one that runs out of memory, is skipped or kept as it is: it never stops the zip.
         * Throws [OutOfSpaceException] if [freeSpace] gets too low.
         */
        suspend fun writeZip(
            sources: List<ZipSource>,
            out: OutputStream,
            tempDir: File,
            freeSpace: () -> Long = { Long.MAX_VALUE },
            options: ZipOptions = ZipOptions(),
            /** Makes a smaller copy of a video, or null to keep the original. */
            shrinkVideo: suspend (ZipSource) -> File? = { null },
            onProgress: suspend (done: Int) -> Unit = {},
        ): ZipStats {
            var written = 0
            var skipped = 0
            var shrunk = 0
            var saved = 0L
            var shrunkVideos = 0
            var leftOutVideos = 0
            val used = HashSet<String>()
            ZipOutputStream(out.buffered(1024 * 1024)).use { zip ->
                // Photos and videos are already compressed; storing them as-is is much faster.
                zip.setLevel(Deflater.NO_COMPRESSION)
                for ((index, source) in sources.withIndex()) {
                    if (source.isVideo && options.videos == VideoChoice.LeaveOut) {
                        leftOutVideos++
                        onProgress(index + 1)
                        continue
                    }
                    if (freeSpace() < MIN_FREE_BYTES + source.sizeBytes) throw OutOfSpaceException()
                    if (source.isVideo && options.videos == VideoChoice.Smaller) {
                        val smallerVideo = runCatching { shrinkVideo(source) }
                            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                            .getOrNull()
                        if (smallerVideo != null) {
                            try {
                                val name = source.name.substringBeforeLast('.') + ".mp4"
                                zip.putNextEntry(ZipEntry(uniqueName(name, used)).apply { time = source.dateMs })
                                smallerVideo.inputStream().use { it.copyTo(zip, 256 * 1024) }
                                zip.closeEntry()
                                saved += (source.sizeBytes - smallerVideo.length()).coerceAtLeast(0)
                                shrunkVideos++
                                written++
                            } finally {
                                smallerVideo.delete()
                            }
                            onProgress(index + 1)
                            continue
                        }
                        // Couldn't be made smaller: the original goes in below.
                    }
                    val ext = source.name.substringAfterLast('.', "").lowercase()
                    val tryShrink = !source.isVideo && source.sizeBytes in 1..MAX_PHOTO_IN_MEMORY

                    var original: ByteArray? = null
                    var smaller: ByteArray? = null
                    if (tryShrink) {
                        try {
                            original = source.open()?.use { it.readBytes() }
                            if (original != null) smaller = PhotoShrinker.shrink(original, ext, tempDir, options.photos)
                        } catch (e: OutOfMemoryError) {
                            // Too big to shrink on this phone: it goes in as it is below.
                            original = null
                            smaller = null
                            System.gc()
                        } catch (e: Exception) {
                            original = null
                        }
                    }

                    val ok = when {
                        smaller != null -> {
                            val name = source.name.substringBeforeLast('.') + ".jpg"
                            zip.putNextEntry(ZipEntry(uniqueName(name, used)).apply { time = source.dateMs })
                            zip.write(smaller)
                            zip.closeEntry()
                            shrunk++
                            saved += original!!.size - smaller.size
                            true
                        }
                        original != null -> {
                            zip.putNextEntry(ZipEntry(uniqueName(source.name, used)).apply { time = source.dateMs })
                            zip.write(original)
                            zip.closeEntry()
                            true
                        }
                        else -> {
                            // Streamed: videos, huge photos, or a photo whose size we don't know.
                            val input = runCatching { source.open() }.getOrNull()
                            if (input == null) false else input.use {
                                zip.putNextEntry(ZipEntry(uniqueName(source.name, used)).apply { time = source.dateMs })
                                val buffer = ByteArray(256 * 1024)
                                var sinceCheck = 0L
                                while (true) {
                                    val n = it.read(buffer)
                                    if (n < 0) break
                                    zip.write(buffer, 0, n)
                                    sinceCheck += n
                                    if (sinceCheck > 64L * 1024 * 1024) {
                                        sinceCheck = 0
                                        if (freeSpace() < MIN_FREE_BYTES) throw OutOfSpaceException()
                                    }
                                }
                                zip.closeEntry()
                                true
                            }
                        }
                    }
                    if (ok) written++ else skipped++
                    onProgress(index + 1)
                }
            }
            return ZipStats(written, skipped, shrunk, saved, shrunkVideos, leftOutVideos)
        }

        private fun uniqueName(name: String, used: MutableSet<String>): String {
            val clean = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "file" }
            var candidate = clean
            var n = 2
            while (!used.add(candidate.lowercase())) {
                val dot = clean.lastIndexOf('.')
                candidate = if (dot > 0) "${clean.substring(0, dot)} ($n)${clean.substring(dot)}" else "$clean ($n)"
                n++
            }
            return candidate
        }

        private val nameFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

        fun fallbackName(isVideo: Boolean, dateMs: Long, ext: String): String =
            (if (isVideo) "VID_" else "IMG_") + nameFormat.format(Date(dateMs)) + "." + ext

        /** Names and sizes come from the phone library's own query: no extra lookups per item. */
        fun phoneSources(context: Context, items: List<PhoneItem>): List<ZipSource> = items.map { item ->
            val name = item.name.ifBlank { fallbackName(item.isVideo, item.dateMs, if (item.isVideo) "mp4" else "jpg") }
            ZipSource(name, item.dateMs, item.isVideo, item.sizeBytes, item.uri, item.durationMs) {
                context.contentResolver.openInputStream(item.uri)
            }
        }

        fun vaultSources(vault: VaultStore, items: List<VaultItem>): List<ZipSource> = items.map { item ->
            val ext = item.fileName.substringAfterLast('.', "jpg")
            val file = vault.file(item)
            ZipSource(item.originalName ?: fallbackName(item.isVideo, item.addedAt, ext), item.addedAt, item.isVideo, file.length(),
                Uri.fromFile(file), item.durationMs ?: 0) {
                file.inputStream()
            }
        }
    }
}
