package com.mangashaduston.vaultgallery

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** One file to put in a zip: a name inside the archive and a way to read it. */
class ZipSource(val name: String, val dateMs: Long, val isVideo: Boolean, val open: () -> InputStream?)

/** A finished zip in the phone's Downloads folder. */
data class SavedZip(val uri: Uri, val name: String, val bytes: Long, val skipped: Int, val savedBytes: Long, val shrunkPhotos: Int)

/**
 * Packs selected photos and videos into one .zip, written straight into the phone's Downloads
 * folder. It stays there, so it can be shared, emailed or opened again later without redoing it.
 */
class Zipper(private val context: Context) {
    var progress by mutableStateOf<ImportProgress?>(null)
        private set
    /** The zip just saved, shown in a dialog until the user closes it. */
    var ready by mutableStateOf<SavedZip?>(null)
    var failed by mutableStateOf(false)

    init {
        // Earlier versions built zips in the app's cache. Clear any left behind.
        File(context.cacheDir, "zips").deleteRecursively()
    }

    val busy: Boolean get() = progress != null

    suspend fun make(sources: List<ZipSource>): SavedZip? {
        if (sources.isEmpty() || busy) return null
        progress = ImportProgress(0, sources.size)
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val result = withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "VaultGallery_$stamp.zip")
                put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = runCatching {
                resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            }.getOrNull() ?: return@withContext null
            var skipped = 0
            var shrunk = 0
            var saved = 0L
            val ok = runCatching {
                val out = resolver.openOutputStream(uri) ?: error("can't write")
                val used = HashSet<String>()
                ZipOutputStream(out.buffered()).use { zip ->
                    // Photos and videos are already compressed; storing them as-is is much faster.
                    zip.setLevel(Deflater.NO_COMPRESSION)
                    for ((index, source) in sources.withIndex()) {
                        val input = runCatching { source.open() }.getOrNull()
                        if (input == null) {
                            skipped++
                        } else if (source.isVideo) {
                            // Videos go in exactly as they are.
                            input.use {
                                zip.putNextEntry(ZipEntry(uniqueName(source.name, used)).apply { time = source.dateMs })
                                it.copyTo(zip)
                                zip.closeEntry()
                            }
                        } else {
                            // Photos are made smaller when that saves space; otherwise kept as they are.
                            val original = input.use { it.readBytes() }
                            val ext = source.name.substringAfterLast('.', "")
                            val smaller = PhotoShrinker.shrink(original, ext, context.cacheDir)
                            val name = if (smaller != null) source.name.substringBeforeLast('.') + ".jpg" else source.name
                            zip.putNextEntry(ZipEntry(uniqueName(name, used)).apply { time = source.dateMs })
                            zip.write(smaller ?: original)
                            zip.closeEntry()
                            if (smaller != null) {
                                shrunk++
                                saved += original.size - smaller.size
                            }
                        }
                        withContext(Dispatchers.Main) { progress = ImportProgress(index + 1, sources.size) }
                    }
                }
                skipped < sources.size
            }.getOrDefault(false)
            if (!ok) {
                runCatching { resolver.delete(uri, null, null) }
                return@withContext null
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            // MediaStore may have renamed it, e.g. "name (1).zip", if the name was taken.
            var name = "VaultGallery_$stamp.zip"
            var bytes = 0L
            runCatching {
                resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) { name = c.getString(0) ?: name; bytes = c.getLong(1) } }
            }
            SavedZip(uri, name, bytes, skipped, saved, shrunk)
        }
        progress = null
        failed = result == null
        ready = result
        return result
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

    fun dismiss() {
        ready = null
        failed = false
    }

    companion object {
        private val nameFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

        fun fallbackName(isVideo: Boolean, dateMs: Long, ext: String): String =
            (if (isVideo) "VID_" else "IMG_") + nameFormat.format(Date(dateMs)) + "." + ext

        fun phoneSources(context: Context, items: List<PhoneItem>): List<ZipSource> = items.map { item ->
            val name = runCatching {
                context.contentResolver.query(item.uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull() ?: fallbackName(item.isVideo, item.dateMs, if (item.isVideo) "mp4" else "jpg")
            ZipSource(name, item.dateMs, item.isVideo) { context.contentResolver.openInputStream(item.uri) }
        }

        fun vaultSources(vault: VaultStore, items: List<VaultItem>): List<ZipSource> = items.map { item ->
            val ext = item.fileName.substringAfterLast('.', "jpg")
            ZipSource(item.originalName ?: fallbackName(item.isVideo, item.addedAt, ext), item.addedAt, item.isVideo) { vault.file(item).inputStream() }
        }
    }
}
