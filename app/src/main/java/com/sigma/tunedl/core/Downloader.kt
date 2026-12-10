package com.sigma.tunedl.core

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

data class DownloadSpec(
    val url: String,
    val isVideo: Boolean,
    val audioPreset: AudioPreset? = null,
    val videoPreset: VideoPreset? = null,
    val customFormat: FormatOption? = null,
    val embedMetadata: Boolean = true,
    val embedThumbnail: Boolean = true,
    val sponsorBlock: Boolean = false,
    val downloadPlaylist: Boolean = false,
    val cookiesPath: String? = null,
    val formatOverride: String? = null,
    val extractorArgs: String? = null,
) {
    fun presetLabel(): String = when {
        customFormat != null -> "Format ${customFormat.id} · ${customFormat.ext}"
        isVideo -> (videoPreset ?: VideoPreset.MP4_BEST).label
        else -> (audioPreset ?: AudioPreset.OPUS_BEST).label
    }
}

/** Pure argument building + parsing, kept Android-free for unit tests. */
object YtRequestBuilder {

    fun downloadArgs(spec: DownloadSpec, outputTemplate: String): List<String> {
        val args = mutableListOf<String>()
        if (!spec.downloadPlaylist) args += "--no-playlist"
        args += listOf(
            "--newline", "--retries", "3", "--fragment-retries", "3",
            "--force-overwrites",
            "-o", outputTemplate,
        )
        spec.cookiesPath?.let { args += listOf("--cookies", it) }
        spec.extractorArgs?.let { args += listOf("--extractor-args", it) }

        val custom = spec.customFormat
        when {
            custom != null -> {
                if (custom.isVideoOnly) {
                    args += listOf("-f", "${custom.id}+ba", "--merge-output-format", "mp4")
                } else {
                    args += listOf("-f", custom.id)
                }
            }
            spec.formatOverride != null -> {
                args += listOf("-f", spec.formatOverride)
            }
            spec.isVideo -> {
                val preset = spec.videoPreset ?: VideoPreset.MP4_BEST
                args += listOf("-f", preset.format, "--merge-output-format", "mp4")
            }
            else -> {
                val preset = spec.audioPreset ?: AudioPreset.OPUS_BEST
                val fmt = preset.extractFormat
                if (fmt == null) {
                    // copy: take the best native audio stream untouched (opus/webm)
                    args += listOf("-f", "ba[ext=webm]/bestaudio/best")
                } else {
                    args += listOf(
                        "-f", "bestaudio/best",
                        "-x", "--audio-format", fmt,
                        "--audio-quality", preset.extractQuality ?: "0",
                    )
                }
            }
        }

        if (spec.embedMetadata) args += "--embed-metadata"
        if (spec.embedThumbnail) args += "--embed-thumbnail"
        if (spec.sponsorBlock) args += listOf("--sponsorblock-remove", "all")
        return args
    }

    fun searchArgs(query: String, count: Int = 15): List<String> = listOf(
        "ytsearch$count:$query", "-j", "--flat-playlist", "--skip-download", "--no-warnings",
    )

    fun captionArgs(url: String, outputTemplate: String): List<String> = listOf(
        "--skip-download", "--no-playlist",
        "--write-auto-subs", "--write-subs",
        "--sub-langs", "en.*",
        "--sub-format", "vtt/best",
        "-o", outputTemplate, url,
    )

    fun parseSearchLines(lines: List<String>): List<SearchHit> {
        val out = mutableListOf<SearchHit>()
        for (line in lines) {
            val t = line.trim()
            if (!t.startsWith("{")) continue
            val obj = runCatching { JSONObject(t) }.getOrNull() ?: continue
            val id = obj.optString("id")
            val title = obj.optString("title")
            if (title.isBlank()) continue
            val rawUrl = obj.optString("url").ifBlank { obj.optString("webpage_url") }
            if (rawUrl.isBlank() && id.isBlank()) continue
            val url = if (rawUrl.startsWith("http")) rawUrl
                else "https://www.youtube.com/watch?v=$id"
            var thumb = obj.optString("thumbnail")
            val thumbs = obj.optJSONArray("thumbnails")
            if (thumbs != null && thumbs.length() > 0) {
                thumb = thumbs.optJSONObject(thumbs.length() - 1)?.optString("url")?.ifBlank { thumb } ?: thumb
            }
            out += SearchHit(
                id = id,
                title = title,
                channel = obj.optString("uploader").ifBlank { obj.optString("channel") }.ifBlank { null },
                durationSec = if (obj.has("duration") && !obj.isNull("duration")) obj.optLong("duration") else null,
                thumbnail = thumb.ifBlank { null },
                url = url,
            )
        }
        return out
    }

    fun vttToText(vtt: String): String {
        val lines = mutableListOf<String>()
        // Skip the WEBVTT header block (Kind:, Language:, ...) up to the first blank line.
        var headerDone = !vtt.trimStart().startsWith("WEBVTT")
        for (raw in vtt.lines()) {
            val line = raw.trim()
            if (!headerDone) {
                if (line.isEmpty()) headerDone = true
                continue
            }
            if (line.isEmpty() || line.contains("-->")) continue
            if (line.all { it.isDigit() }) continue
            val clean = line.replace(Regex("<[^>]+>"), "").trim()
            if (clean.isEmpty()) continue
            if (lines.lastOrNull() != clean) lines += clean
        }
        return lines.joinToString("\n")
    }
}

object Downloader {

    /** Set from the imported cookies.txt (Settings) when the toggle is on. */
    @Volatile var cookiesPath: String? = null

    fun cookiesArgs(): List<String> =
        cookiesPath?.let { listOf("--cookies", it) } ?: emptyList()

    fun readVersion(context: Context): String =
        runCatching { YoutubeDL.getInstance().version(context) }.getOrNull()
            ?.trim()?.takeIf { it.isNotBlank() }
            ?: runCatching { YoutubeDL.getInstance().versionName(context) }.getOrNull()
            ?: "?"

    suspend fun ensureReady() {
        while (Engine.state.value == EngineState.INITIALIZING) delay(200)
        Engine.state.value.let { state ->
            if (state == EngineState.ERROR) {
                throw IllegalStateException(Engine.errorMessage ?: "yt-dlp engine failed to start")
            }
        }
    }

    suspend fun fetchInfo(url: String): VideoMeta = withContext(Dispatchers.IO) {
        ensureReady()
        val infoRequest = YoutubeDLRequest(listOf(url) + cookiesArgs())
        val info = YoutubeDL.getInstance().getInfo(infoRequest)
        val formats = info.formats?.map { f ->
            FormatOption(
                id = f.formatId ?: "",
                ext = f.ext ?: "",
                note = f.formatNote,
                vcodec = f.vcodec,
                acodec = f.acodec,
                abr = f.abr.takeIf { it > 0 },
                tbr = f.tbr.takeIf { it > 0 },
                width = f.width.takeIf { it > 0 },
                height = f.height.takeIf { it > 0 },
                fileSizeApprox = f.fileSizeApproximate.takeIf { it > 0 }
                    ?: f.fileSize.takeIf { it > 0 },
            )
        }?.filter { it.id.isNotBlank() } ?: emptyList()
        VideoMeta(
            id = info.id ?: "",
            title = info.title ?: info.fulltitle ?: "Untitled",
            uploader = info.uploader,
            durationSec = info.duration.takeIf { it > 0 },
            thumbnail = info.thumbnail,
            webpageUrl = info.webpageUrl ?: url,
            formats = formats,
        )
    }

    suspend fun search(query: String): List<SearchHit> = withContext(Dispatchers.IO) {
        ensureReady()
        val request = YoutubeDLRequest(YtRequestBuilder.searchArgs(query) + cookiesArgs())
        val response = YoutubeDL.getInstance().execute(request)
        YtRequestBuilder.parseSearchLines(response.out.lines())
    }

    suspend fun updateYtDlp(context: Context): String = withContext(Dispatchers.IO) {
        ensureReady()
        val status = YoutubeDL.getInstance().updateYoutubeDL(context)
        Engine.ytDlpVersion = readVersion(context)
        status.toString()
    }

    suspend fun fetchCaptions(context: Context, url: String): String? = withContext(Dispatchers.IO) {
        ensureReady()
        val dir = File(context.cacheDir, "captions").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val template = File(dir, "cap.%(ext)s").absolutePath
        val request = YoutubeDLRequest(YtRequestBuilder.captionArgs(url, template) + cookiesArgs())
        runCatching { YoutubeDL.getInstance().execute(request) }.getOrNull()
        val vtt = dir.listFiles()?.firstOrNull { it.name.endsWith(".vtt") } ?: return@withContext null
        val text = YtRequestBuilder.vttToText(vtt.readText())
        text.ifBlank { null }
    }

    /**
     * Runs one download. [onProgress] gets (0..100, etaSeconds, rawLine).
     * Returns the stdout lines so the caller can find produced files.
     */
    suspend fun executeDownload(
        spec: DownloadSpec,
        outputTemplate: String,
        processId: String,
        onProgress: (Float, Long, String) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        ensureReady()
        val effectiveSpec = if (spec.cookiesPath == null && cookiesPath != null) {
            spec.copy(cookiesPath = cookiesPath)
        } else {
            spec
        }
        val args = YtRequestBuilder.downloadArgs(effectiveSpec, outputTemplate)
        val request = YoutubeDLRequest(listOf(effectiveSpec.url) + args)
        val response = YoutubeDL.getInstance().execute(request, processId) { progress, eta, line ->
            onProgress(progress ?: 0f, eta ?: -1L, line ?: "")
        }
        response.out
    }

    fun cancel(processId: String): Boolean =
        runCatching { YoutubeDL.getInstance().destroyProcessById(processId) }.getOrDefault(false)
}
