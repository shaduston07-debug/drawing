package com.mangashaduston.vaultgallery

import android.content.Context

enum class PhotoSize(val label: String, val detail: String, val maxSide: Int, val quality: Int, val smallEnough: Int) {
    High("High", "Up to 3072 px. Sharp everywhere, about 1–1.5 MB a photo", 3072, 85, 400 * 1024),
    Medium("Medium", "Up to 2048 px. Fine on phones and laptops, about 0.4–0.7 MB", 2048, 80, 200 * 1024),
    Small("Small", "Up to 1280 px. Fine on phones, about 0.15–0.3 MB", 1280, 72, 100 * 1024),
}

enum class VideoChoice(val label: String, val detail: String) {
    Keep("Keep as they are", "Full quality, but videos are usually most of the size"),
    Smaller("Make smaller (720p)", "Often 3–6 times smaller. Takes a while: about a quarter of each video's length"),
    LeaveOut("Leave videos out", "Only photos go in the zip"),
}

data class ZipOptions(val photos: PhotoSize = PhotoSize.High, val videos: VideoChoice = VideoChoice.Keep) {
    fun save(context: Context) {
        prefs(context).edit().putString("photos", photos.name).putString("videos", videos.name).apply()
    }

    companion object {
        private fun prefs(context: Context) = context.getSharedPreferences("zip", Context.MODE_PRIVATE)

        fun load(context: Context): ZipOptions {
            val p = prefs(context)
            return ZipOptions(
                runCatching { PhotoSize.valueOf(p.getString("photos", null)!!) }.getOrDefault(PhotoSize.High),
                runCatching { VideoChoice.valueOf(p.getString("videos", null)!!) }.getOrDefault(VideoChoice.Keep),
            )
        }
    }
}
