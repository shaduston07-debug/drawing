package com.mangashaduston.vaultgallery

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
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
class ZipSource(val name: String, val dateMs: Long, val open: () -> InputStream?)

/**
 * Packs selected photos and videos into one .zip in the app's private cache. From there it can be
 * saved to Downloads or shared. Only the newest zip is kept.
 */
class Zipper(private val context: Context) {
    private val dir = File(context.cacheDir, "zips")

    var progress by mutableStateOf<ImportProgress?>(null)
        private set
    /** The finished zip, waiting for the user to save or share it. */
    var ready by mutableStateOf<File?>(null)
    var skipped by mutableStateOf(0)
        private set

    init {
        // Don't leave old zips of private photos lying around between launches.
        dir.deleteRecursively()
    }

    val busy: Boolean get() = progress != null

    suspend fun make(sources: List<ZipSource>): File? {
        if (sources.isEmpty() || busy) return null
        progress = ImportProgress(0, sources.size)
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val file = File(dir, "VaultGallery_$stamp.zip")
        var failed = 0
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                dir.deleteRecursively()
                dir.mkdirs()
                val used = HashSet<String>()
                ZipOutputStream(file.outputStream().buffered()).use { zip ->
                    // Photos and videos are already compressed; storing them as-is is much faster.
                    zip.setLevel(Deflater.NO_COMPRESSION)
                    for ((index, source) in sources.withIndex()) {
                        val input = runCatching { source.open() }.getOrNull()
                        if (input == null) {
                            failed++
                        } else {
                            input.use {
                                val entry = ZipEntry(uniqueName(source.name, used))
                                entry.time = source.dateMs
                                zip.putNextEntry(entry)
                                it.copyTo(zip)
                                zip.closeEntry()
                            }
                        }
                        withContext(Dispatchers.Main) { progress = ImportProgress(index + 1, sources.size) }
                    }
                }
                failed < sources.size
            }.getOrDefault(false)
        }
        progress = null
        skipped = failed
        if (!ok) {
            file.delete()
            return null
        }
        ready = file
        return file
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

    /** Copies the zip into the phone's Downloads folder. */
    suspend fun saveToDownloads(file: File): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: return@runCatching false
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: return@runCatching false
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            true
        }.getOrDefault(false)
    }

    fun shareUri(file: File): Uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)

    fun discard() {
        ready?.delete()
        ready = null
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
            ZipSource(name, item.dateMs) { context.contentResolver.openInputStream(item.uri) }
        }

        fun vaultSources(vault: VaultStore, items: List<VaultItem>): List<ZipSource> = items.map { item ->
            val ext = item.fileName.substringAfterLast('.', "jpg")
            ZipSource(fallbackName(item.isVideo, item.addedAt, ext), item.addedAt) { vault.file(item).inputStream() }
        }
    }
}
