package com.mangashaduston.vaultgallery

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Size
import android.webkit.MimeTypeMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class VaultItem(
    val id: String,
    val fileName: String,
    val isVideo: Boolean,
    val addedAt: Long,
    val favorite: Boolean,
    val durationMs: Long?,
    /** The file's name before it came into the vault, e.g. from a zip. */
    val originalName: String? = null,
)

data class ImportProgress(val done: Int, val total: Int)

/**
 * Photos and videos kept in the app's private internal storage. Other apps, the gallery,
 * the file manager and backups can't see them.
 */
class VaultStore(private val context: Context) {
    companion object {
        /** Imports stop if free space would drop below this. */
        const val MIN_FREE_BYTES = 200L * 1024 * 1024
    }

    private val root = File(context.filesDir, "vault")
    private val mediaDir = File(root, "media")
    private val thumbDir = File(root, "thumbs")
    private val indexFile = File(root, "index.json")

    val items = mutableStateListOf<VaultItem>()   // newest first
    var importProgress by mutableStateOf<ImportProgress?>(null)
        private set

    init {
        mediaDir.mkdirs()
        thumbDir.mkdirs()
        load()
    }

    fun file(item: VaultItem) = File(mediaDir, item.fileName)
    private fun thumbFile(item: VaultItem) = File(thumbDir, item.id + ".jpg")

    val totalBytes: Long get() = items.sumOf { file(it).length() }

    /** Copies each Uri into the vault. Returns the Uris that were copied. */
    suspend fun import(uris: List<Uri>): List<Uri> {
        if (uris.isEmpty()) return emptyList()
        val copied = mutableListOf<Uri>()
        importProgress = ImportProgress(0, uris.size)
        for ((index, uri) in uris.withIndex()) {
            val item = withContext(Dispatchers.IO) { runCatching { copyIn(uri) }.getOrNull() }
            if (item != null) {
                items.add(0, item)
                copied += uri
            }
            importProgress = ImportProgress(index + 1, uris.size)
        }
        importProgress = null
        save()
        return copied
    }

    private fun copyIn(uri: Uri): VaultItem? {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri) ?: guessMime(uri)
        val isVideo = mime.startsWith("video/")
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: if (isVideo) "mp4" else "jpg"
        val id = UUID.randomUUID().toString()
        val name = "$id.$ext"
        val dest = File(mediaDir, name)
        resolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { input.copyTo(it) }
        } ?: return null
        if (dest.length() == 0L) {
            dest.delete()
            return null
        }
        val duration = if (isVideo) videoDuration(dest) else null
        val item = VaultItem(id, name, isVideo, System.currentTimeMillis(), false, duration)
        makeThumbnail(item)
        return item
    }

    private fun guessMime(uri: Uri): String {
        val ext = MimeTypeMap.getFileExtensionFromUrl(uri.toString())
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "image/jpeg"
    }

    private fun videoDuration(file: File): Long? = runCatching {
        MediaMetadataRetriever().use { r ->
            r.setDataSource(file.absolutePath)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        }
    }.getOrNull()

    private fun makeThumbnail(item: VaultItem): Bitmap? = runCatching {
        val size = Size(480, 480)
        val bitmap = if (item.isVideo) ThumbnailUtils.createVideoThumbnail(file(item), size, null)
        else ThumbnailUtils.createImageThumbnail(file(item), size, null)
        thumbFile(item).outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        bitmap
    }.getOrNull()

    suspend fun thumbnail(item: VaultItem): Bitmap? = withContext(Dispatchers.IO) {
        val thumb = thumbFile(item)
        if (thumb.exists()) android.graphics.BitmapFactory.decodeFile(thumb.absolutePath) else makeThumbnail(item)
    }

    /** Unpacks the photos and videos in each zip straight into the vault. */
    suspend fun importZips(uris: List<Uri>): ZipImportResult {
        importProgress = ImportProgress(0, -1)
        var failed = 0
        var outOfSpace = false
        // The importer runs on a background thread; the list on screen is updated on the main one.
        val importer = ZipImporter(context) { name, isVideo, ext, open ->
            val item = saveEntry(name, isVideo, ext, open)
            if (item != null) {
                withContext(Dispatchers.Main) {
                    items.add(0, item)
                    importProgress = ImportProgress(importProgress?.done?.plus(1) ?: 1, -1)
                }
            }
            item != null
        }
        for (uri in uris) {
            try {
                withContext(Dispatchers.IO) { importer.import(uri) }
            } catch (e: ZipImporter.OutOfSpace) {
                outOfSpace = true
                break
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                failed++
            }
        }
        importProgress = null
        save()
        return ZipImportResult(importer.added, importer.skipped, failed, outOfSpace)
    }

    private fun saveEntry(name: String, isVideo: Boolean, ext: String, open: () -> java.io.InputStream): VaultItem? {
        val id = UUID.randomUUID().toString()
        val fileName = "$id.$ext"
        val dest = File(mediaDir, fileName)
        try {
            open().use { input ->
                dest.outputStream().use { out ->
                    val buffer = ByteArray(256 * 1024)
                    var sinceCheck = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        sinceCheck += n
                        // Stop before the phone runs out of space (this also stops oversized zips).
                        if (sinceCheck > 32L * 1024 * 1024) {
                            sinceCheck = 0
                            if (mediaDir.usableSpace < MIN_FREE_BYTES) throw ZipImporter.OutOfSpace()
                        }
                    }
                }
            }
        } catch (e: ZipImporter.OutOfSpace) {
            dest.delete()
            throw e
        } catch (e: Exception) {
            dest.delete()
            return null
        }
        if (dest.length() == 0L) {
            dest.delete()
            return null
        }
        val item = VaultItem(id, fileName, isVideo, System.currentTimeMillis(), false,
            if (isVideo) videoDuration(dest) else null, originalName = name)
        makeThumbnail(item)
        return item
    }

    fun setFavorite(ids: Set<String>, value: Boolean) {
        for (i in items.indices) {
            if (items[i].id in ids) items[i] = items[i].copy(favorite = value)
        }
        save()
    }

    fun delete(ids: Set<String>) {
        items.filter { it.id in ids }.forEach {
            file(it).delete()
            thumbFile(it).delete()
        }
        items.removeAll { it.id in ids }
        save()
    }

    fun eraseAll() {
        root.deleteRecursively()
        mediaDir.mkdirs()
        thumbDir.mkdirs()
        items.clear()
        ImageCache.clear()
    }

    fun shareUri(item: VaultItem): Uri =
        FileProvider.getUriForFile(context, context.packageName + ".files", file(item))

    fun mimeType(item: VaultItem): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(item.fileName.substringAfterLast('.'))
            ?: if (item.isVideo) "video/*" else "image/*"

    /** Puts copies back into the phone's gallery (Pictures or Movies / Vault Gallery). */
    suspend fun saveToPhone(selected: List<VaultItem>): Int = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var saved = 0
        for (item in selected) {
            runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, item.fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType(item))
                    put(MediaStore.MediaColumns.RELATIVE_PATH,
                        (if (item.isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/Vault Gallery")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val collection = if (item.isVideo) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val uri = resolver.insert(collection, values) ?: return@runCatching
                resolver.openOutputStream(uri)?.use { out -> file(item).inputStream().use { it.copyTo(out) } }
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                saved++
            }
        }
        saved
    }

    private fun load() {
        if (!indexFile.exists()) return
        runCatching {
            val array = JSONArray(indexFile.readText())
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                items += VaultItem(
                    id = o.getString("id"),
                    fileName = o.getString("fileName"),
                    isVideo = o.getBoolean("isVideo"),
                    addedAt = o.getLong("addedAt"),
                    favorite = o.optBoolean("favorite"),
                    durationMs = if (o.has("durationMs")) o.getLong("durationMs") else null,
                    originalName = o.optString("originalName").ifEmpty { null },
                )
            }
        }
    }

    private fun save() {
        val array = JSONArray()
        for (item in items) {
            array.put(JSONObject().apply {
                put("id", item.id)
                put("fileName", item.fileName)
                put("isVideo", item.isVideo)
                put("addedAt", item.addedAt)
                put("favorite", item.favorite)
                item.durationMs?.let { put("durationMs", it) }
                item.originalName?.let { put("originalName", it) }
            })
        }
        val tmp = File(root, "index.json.tmp")
        tmp.writeText(array.toString())
        tmp.renameTo(indexFile)
    }
}
