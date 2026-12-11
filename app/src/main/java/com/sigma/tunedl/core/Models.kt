package com.sigma.tunedl.core

import kotlinx.coroutines.flow.MutableStateFlow

enum class EngineState { INITIALIZING, READY, ERROR }

object Engine {
    val state = MutableStateFlow(EngineState.INITIALIZING)
    var errorMessage: String? = null
    @Volatile var ytDlpVersion: String = "…"
}

enum class AudioPreset(
    val label: String,
    val description: String,
    /** ffmpeg audio-format for -x, null = download best audio as-is */
    val extractFormat: String?,
    /** yt-dlp --audio-quality value, null = copy */
    val extractQuality: String?,
) {
    OPUS_BEST(
        "Opus · best, no conversion",
        "Best native opus stream, remuxed to .opus container",
        "opus", "0"
    ),
    MP3_320(
        "MP3 · 320 kbps",
        "Re-encoded to MP3 at the highest bitrate",
        "mp3", "320K"
    ),
    M4A_256(
        "M4A · 256 kbps AAC",
        "Re-encoded to AAC in an M4A container",
        "m4a", "256K"
    ),
    FLAC(
        "FLAC · lossless",
        "Lossless conversion (larger file, source-capped quality)",
        "flac", "0"
    ),
}

enum class VideoPreset(val label: String, val format: String) {
    MP4_BEST(
        "MP4 · best quality",
        "bv*[ext=mp4][height<=2160]+ba[ext=m4a]/bv*[ext=mp4]+ba/b[ext=mp4]/bv*+ba/b"
    ),
    MP4_1080(
        "MP4 · up to 1080p",
        "bv*[ext=mp4][height<=1080]+ba[ext=m4a]/bv*[height<=1080][ext=mp4]+ba/b[height<=1080][ext=mp4]/bv*[height<=1080]+ba/b"
    ),
    MP4_720(
        "MP4 · up to 720p",
        "bv*[ext=mp4][height<=720]+ba[ext=m4a]/bv*[height<=720][ext=mp4]+ba/b[height<=720][ext=mp4]/bv*[height<=720]+ba/b"
    ),
    MP4_480(
        "MP4 · up to 480p",
        "bv*[ext=mp4][height<=480]+ba[ext=m4a]/bv*[height<=480][ext=mp4]+ba/b[height<=480][ext=mp4]/bv*[height<=480]+ba/b"
    ),
}

enum class SaveRoot(val label: String, val mediaStoreRoot: String?) {
    MUSIC("Music", "Music"),
    DOWNLOADS("Downloads", "Download"),
    MOVIES("Movies", "Movies"),
    CUSTOM("Custom", null),
}

data class AppSettings(
    val defaultVideo: Boolean = false,
    val defaultAudioPreset: AudioPreset = AudioPreset.OPUS_BEST,
    val defaultVideoPreset: VideoPreset = VideoPreset.MP4_BEST,
    val embedMetadata: Boolean = true,
    val embedThumbnail: Boolean = true,
    val sponsorBlock: Boolean = false,
    val downloadPlaylist: Boolean = false,
    val saveRoot: SaveRoot = SaveRoot.MUSIC,
    val customTreeUri: String? = null,
    val folderName: String = "TuneDL",
    val saveLyrics: Boolean = false,
    val autoLyricsInPlayer: Boolean = true,
    val autoUpdateYtDlp: Boolean = true,
    val useCookies: Boolean = true,
    val autoUpdateApp: Boolean = true,
)

data class FormatOption(
    val id: String,
    val ext: String,
    val note: String?,
    val vcodec: String?,
    val acodec: String?,
    val abr: Int?,
    val tbr: Int?,
    val width: Int?,
    val height: Int?,
    val fileSizeApprox: Long?,
) {
    val isAudioOnly get() = acodec != null && acodec != "none" && (vcodec == null || vcodec == "none")
    val isVideoOnly get() = vcodec != null && vcodec != "none" && (acodec == null || acodec == "none")
    val isCombined get() = !isAudioOnly && !isVideoOnly

    fun label(): String {
        val parts = mutableListOf<String>()
        parts += ext.ifBlank { "?" }
        if (height != null && height > 0) parts += "${height}p"
        if (isAudioOnly && abr != null && abr > 0) parts += "~${abr}kbps audio"
        if (!isAudioOnly && tbr != null && tbr > 0) parts += "~${tbr}kbps"
        note?.takeIf { it.isNotBlank() }?.let { parts += it }
        fileSizeApprox?.takeIf { it > 0 }?.let { parts += formatBytes(it) }
        return parts.joinToString(" · ")
    }
}

data class VideoMeta(
    val id: String,
    val title: String,
    val uploader: String?,
    val durationSec: Int?,
    val thumbnail: String?,
    val webpageUrl: String?,
    val formats: List<FormatOption>,
)

data class SearchHit(
    val id: String,
    val title: String,
    val channel: String?,
    val durationSec: Long?,
    val thumbnail: String?,
    val url: String,
)

enum class DownloadState { QUEUED, DOWNLOADING, PROCESSING, DONE, ERROR, CANCELLED }

data class DownloadItem(
    val id: String,
    val url: String,
    val title: String,
    val isVideo: Boolean,
    val presetLabel: String,
    val customFormatId: String?,
    val state: DownloadState = DownloadState.QUEUED,
    val progress: Float = 0f,
    val etaSec: Long? = null,
    val line: String = "",
    val error: String? = null,
    val savedUris: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
)

data class LibraryItem(
    val uriString: String,
    val displayName: String,
    val title: String,
    val mimeType: String?,
    val sizeBytes: Long,
    val durationMs: Long,
    val albumId: Long?,
    val isCustomTree: Boolean,
    val addedAtSec: Long = 0,
) {
    val isVideo get() = mimeType?.startsWith("video") == true
    val artworkUriString: String?
        get() = if (albumId != null && albumId > 0) {
            "content://media/external/audio/albumart/$albumId"
        } else null
}

data class LrcHit(
    val name: String,
    val artist: String,
    val albumName: String?,
    val durationSec: Double?,
    val plainLyrics: String?,
    val syncedLyrics: String?,
    val instrumental: Boolean,
) {
    val lyrics: String? get() = syncedLyrics?.takeIf { it.isNotBlank() } ?: plainLyrics
    val isSynced get() = !syncedLyrics.isNullOrBlank()
}

fun formatDuration(sec: Long?): String {
    if (sec == null || sec < 0) return "--:--"
    val s = sec % 60
    val m = (sec / 60) % 60
    val h = sec / 3600
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB")
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1024 && i < units.lastIndex) {
        v /= 1024
        i++
    }
    return if (i == 0) "${bytes} B" else "%.1f %s".format(v, units[i])
}

fun sanitizeFileName(name: String): String {
    val cleaned = name.replace(Regex("[\\\\/:*?\"<>|]"), "").trim()
    return cleaned.ifBlank { "download" }.take(180)
}

/** Pure extension → MIME mapping. webm depends on whether we downloaded audio or video. */
fun mimeByExtension(ext: String, isVideo: Boolean): String? = when (ext.lowercase()) {
    "mp3" -> "audio/mpeg"
    "opus" -> "audio/opus"
    "m4a" -> "audio/mp4"
    "aac" -> "audio/aac"
    "flac" -> "audio/flac"
    "ogg" -> "audio/ogg"
    "oga" -> "audio/ogg"
    "wav" -> "audio/wav"
    "webm" -> if (isVideo) "video/webm" else "audio/webm"
    "mp4", "m4v" -> "video/mp4"
    "mkv" -> "video/x-matroska"
    "mov" -> "video/quicktime"
    "3gp" -> "video/3gpp"
    "avi" -> "video/x-msvideo"
    else -> null
}

fun sanitizeFolderName(name: String): String {
    val cleaned = name.replace(Regex("[\\\\/:*?\"<>|]"), "").trim().trim('.')
    return cleaned.ifBlank { "TuneDL" }.take(60)
}
