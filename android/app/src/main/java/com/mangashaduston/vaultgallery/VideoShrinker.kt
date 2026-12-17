package com.mangashaduston.vaultgallery

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Re-encodes a video at 720p (shorter side) with the phone's hardware encoder, for smaller zips.
 * Returns null whenever that fails or wouldn't help: the caller then uses the original video,
 * so a video is never lost.
 */
object VideoShrinker {
    private const val SHORT_SIDE = 720
    private const val VIDEO_BITRATE = 2_500_000

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    suspend fun shrink(context: Context, uri: Uri, originalBytes: Long, durationMs: Long, tempDir: File): File? {
        val (width, height) = displaySize(context, uri) ?: return null
        val shortSide = min(width, height)
        // Already small (or tiny): keep the original.
        if (shortSide <= SHORT_SIDE && originalBytes < 50L * 1024 * 1024) return null
        val scale = min(1f, SHORT_SIDE.toFloat() / shortSide)
        // Encoders want even dimensions.
        val outW = ((width * scale) / 2).roundToInt() * 2
        val outH = ((height * scale) / 2).roundToInt() * 2

        val out = File(tempDir, "video-${System.nanoTime()}.mp4")
        // A generous limit, so one stuck video can't hold up the whole zip.
        val limitMs = (durationMs * 3).coerceAtLeast(60_000) + 120_000
        val ok = withTimeoutOrNull(limitMs) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    val transformer = Transformer.Builder(context)
                        .setVideoMimeType(MimeTypes.VIDEO_H264)
                        .setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .setEncoderFactory(
                            DefaultEncoderFactory.Builder(context)
                                .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(VIDEO_BITRATE).build())
                                .setEnableFallback(true)
                                .build()
                        )
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                if (cont.isActive) cont.resume(true)
                            }

                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                if (cont.isActive) cont.resume(false)
                            }
                        })
                        .build()
                    val item = EditedMediaItem.Builder(MediaItem.fromUri(uri))
                        .setEffects(Effects(emptyList(), listOf(Presentation.createForWidthAndHeight(outW, outH, Presentation.LAYOUT_SCALE_TO_FIT))))
                        .build()
                    runCatching { transformer.start(item, out.absolutePath) }.onFailure { if (cont.isActive) cont.resume(false) }
                    cont.invokeOnCancellation { runCatching { transformer.cancel() } }
                }
            }
        } ?: false
        if (!ok || !out.exists() || out.length() == 0L || out.length() >= originalBytes * 0.9) {
            out.delete()
            return null
        }
        return out
    }

    /** The video's size as it's shown, with rotation applied. */
    private fun displaySize(context: Context, uri: Uri): Pair<Int, Int>? = runCatching {
        MediaMetadataRetriever().use { r ->
            r.setDataSource(context, uri)
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt()
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt()
            val rotation = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) h to w else w to h
        }
    }.getOrNull()?.takeIf { it.first > 0 && it.second > 0 }
}
