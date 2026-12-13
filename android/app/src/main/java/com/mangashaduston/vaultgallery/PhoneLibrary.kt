package com.mangashaduston.vaultgallery

import android.Manifest
import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PhoneItem(
    val id: Long,
    val uri: Uri,
    val isVideo: Boolean,
    val dateMs: Long,
    val durationMs: Long,
    val favorite: Boolean,
    /** The file's name, e.g. IMG_20250714_182205.jpg. */
    val name: String = "",
    val sizeBytes: Long = 0,
)

enum class MediaFilter(val label: String) { All("All"), Favorites("Favorites"), Videos("Videos") }

enum class PhotoAccess { None, Partial, Full }

/** Live view of the photos and videos on this phone, read straight from MediaStore. */
class PhoneLibrary(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var observer: ContentObserver? = null
    private var reloadJob: Job? = null

    var access by mutableStateOf(currentAccess())
        private set
    var items by mutableStateOf<List<PhoneItem>>(emptyList())
        private set
    var loaded by mutableStateOf(false)
        private set
    var filter by mutableStateOf(MediaFilter.All)
        private set

    val permissions: Array<String>
        get() = when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            )
            Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun currentAccess(): PhotoAccess = when {
        Build.VERSION.SDK_INT >= 33 && granted(Manifest.permission.READ_MEDIA_IMAGES) -> PhotoAccess.Full
        Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> PhotoAccess.Partial
        Build.VERSION.SDK_INT < 33 && granted(Manifest.permission.READ_EXTERNAL_STORAGE) -> PhotoAccess.Full
        else -> PhotoAccess.None
    }

    /** Call after the permission prompt and whenever the app comes back to the front. */
    fun refresh() {
        access = currentAccess()
        if (access == PhotoAccess.None) {
            items = emptyList()
            return
        }
        if (observer == null) {
            val o = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = scheduleReload()
            }
            context.contentResolver.registerContentObserver(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), true, o)
            observer = o
        }
        scheduleReload(0)
    }

    fun changeFilter(newFilter: MediaFilter) {
        filter = newFilter
        scheduleReload(0)
    }

    fun stop() {
        observer?.let { context.contentResolver.unregisterContentObserver(it) }
        observer = null
    }

    private fun scheduleReload(delayMs: Long = 300) {
        reloadJob?.cancel()
        reloadJob = scope.launch {
            delay(delayMs)
            items = withContext(Dispatchers.IO) { runCatching { query(filter) }.getOrDefault(emptyList()) }
            loaded = true
        }
    }

    private fun query(filter: MediaFilter): List<PhoneItem> {
        val image = MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
        val video = MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
        val type = MediaStore.Files.FileColumns.MEDIA_TYPE
        val selection = when (filter) {
            MediaFilter.All -> "($type=$image OR $type=$video)"
            MediaFilter.Favorites -> "($type=$image OR $type=$video) AND ${MediaStore.MediaColumns.IS_FAVORITE}=1"
            MediaFilter.Videos -> "$type=$video"
        }
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            type,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.IS_FAVORITE,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
        )
        val result = ArrayList<PhoneItem>()
        context.contentResolver.query(
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
            projection, selection, null,
            "${MediaStore.MediaColumns.DATE_ADDED} DESC",
        )?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val typeCol = c.getColumnIndexOrThrow(type)
            val takenCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN)
            val addedCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
            val durCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DURATION)
            val favCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.IS_FAVORITE)
            val nameCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val sizeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            while (c.moveToNext()) {
                val id = c.getLong(idCol)
                val isVideo = c.getInt(typeCol) == video
                val base = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val taken = c.getLong(takenCol)
                result += PhoneItem(
                    id = id,
                    uri = ContentUris.withAppendedId(base, id),
                    isVideo = isVideo,
                    dateMs = if (taken > 0) taken else c.getLong(addedCol) * 1000,
                    durationMs = c.getLong(durCol),
                    favorite = c.getInt(favCol) == 1,
                    name = c.getString(nameCol).orEmpty(),
                    sizeBytes = c.getLong(sizeCol),
                )
            }
        }
        return result
    }

    suspend fun thumbnail(item: PhoneItem): Bitmap? = withContext(Dispatchers.IO) {
        runCatching { context.contentResolver.loadThumbnail(item.uri, Size(360, 360), null) }.getOrNull()
    }

    /** Android shows its own confirmation for these. */
    fun deleteRequest(uris: List<Uri>): PendingIntent =
        MediaStore.createDeleteRequest(context.contentResolver, uris)

    fun favoriteRequest(uris: List<Uri>, value: Boolean): PendingIntent =
        MediaStore.createFavoriteRequest(context.contentResolver, uris, value)
}
