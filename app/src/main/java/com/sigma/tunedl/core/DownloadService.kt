package com.sigma.tunedl.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.sigma.tunedl.MainActivity
import com.sigma.tunedl.ui.saveLocationLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class PendingDownload(
    val spec: DownloadSpec,
    val settings: AppSettings,
    val lyricsText: String? = null,
    val lyricsSynced: Boolean = false,
)

object DownloadManager {
    val items = MutableStateFlow<List<DownloadItem>>(emptyList())
    val jobs = ConcurrentHashMap<String, PendingDownload>()
    private val cancelled = ConcurrentHashMap.newKeySet<String>()
    private val processIds = ConcurrentHashMap<String, String>()

    fun enqueue(context: Context, title: String, pending: PendingDownload): String {
        val id = UUID.randomUUID().toString()
        jobs[id] = pending
        val item = DownloadItem(
            id = id,
            url = pending.spec.url,
            title = title.ifBlank { "Download" },
            isVideo = pending.spec.isVideo,
            presetLabel = pending.spec.presetLabel(),
            customFormatId = pending.spec.customFormat?.id,
            createdAt = System.currentTimeMillis(),
        )
        items.value = items.value + item
        val intent = Intent(context, DownloadService::class.java).apply {
            action = DownloadService.ACTION_PROCESS
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
        return id
    }

    fun cancel(id: String) {
        cancelled += id
        processIds[id]?.let { Downloader.cancel(it) }
        update(id) {
            if (it.state == DownloadState.DONE || it.state == DownloadState.ERROR) it
            else it.copy(state = DownloadState.CANCELLED, line = "Cancelled")
        }
    }

    fun dismiss(id: String) {
        items.value = items.value.filterNot { it.id == id }
        jobs.remove(id)
    }

    fun clearFinished() {
        items.value = items.value.filter {
            it.state == DownloadState.QUEUED || it.state == DownloadState.DOWNLOADING ||
                it.state == DownloadState.PROCESSING
        }
    }

    fun isCancelled(id: String) = id in cancelled

    fun registerProcess(itemId: String, processId: String) {
        processIds[itemId] = processId
    }

    fun update(id: String, transform: (DownloadItem) -> DownloadItem) {
        items.value = items.value.map { if (it.id == id) transform(it) else it }
    }

    fun friendlyError(raw: String?): String {
        if (raw.isNullOrBlank()) return "Download failed"
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val errorLine = lines.lastOrNull { it.contains("ERROR", ignoreCase = true) }
            ?: lines.lastOrNull()
            ?: return "Download failed"
        return errorLine.removePrefix("ERROR:").trim().take(300)
    }
}

class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loopJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, buildNotification("TuneDL", "Preparing downloads…", -1, true, null),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, buildNotification("TuneDL", "Preparing downloads…", -1, true, null))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> intent.getStringExtra(EXTRA_ID)?.let { DownloadManager.cancel(it) }
            else -> ensureLoop()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureLoop() {
        if (loopJob?.isActive == true) return
        loopJob = scope.launch { processQueue() }
    }

    private suspend fun processQueue() {
        while (currentCoroutineContext().isActive) {
            val next = DownloadManager.items.value.firstOrNull { it.state == DownloadState.QUEUED }
            if (next == null) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return
            }
            processOne(next)
        }
    }

    private suspend fun processOne(item: DownloadItem) {
        // Hold a partial WakeLock so the CPU does not sleep mid-download
        // (phones otherwise stall or freeze background work within seconds).
        val wakeLock = runCatching {
            val pm = getSystemService(PowerManager::class.java)
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TuneDL:download").apply {
                setReferenceCounted(false)
                acquire(6 * 3600 * 1000L)
            }
        }.getOrNull()
        try {
            processOneInner(item)
        } finally {
            runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
        }
    }

    private suspend fun processOneInner(item: DownloadItem) {
        val pending = DownloadManager.jobs[item.id]
        if (pending == null) {
            DownloadManager.update(item.id) { it.copy(state = DownloadState.ERROR, error = "Missing job") }
            return
        }
        val ctx = applicationContext
        val tempDir = LibraryStore.tempDir(ctx)
        tempDir.mkdirs()
        // Temp is pure scratch: wipe stale files from earlier attempts so
        // yt-dlp cannot skip work with "already downloaded" on an orphan.
        withContext(Dispatchers.IO) { LibraryStore.clearDir(tempDir) }
        val before = LibraryStore.snapshot(tempDir)
        val template = File(tempDir, "%(title)s [%(id)s].%(ext)s").absolutePath
        DownloadManager.registerProcess(item.id, item.id)
        DownloadManager.update(item.id) {
            it.copy(state = DownloadState.DOWNLOADING, line = "Starting…")
        }
        notifyProgress(item.title, "Starting…", -1, true, item.id)

        var lastNotify = 0L
        val onProgress: (Float, Long, String) -> Unit = { progress, eta, line ->
            val isPost = line.contains("[ExtractAudio]") || line.contains("[Merger]") ||
                line.contains("[EmbedThumbnail]") || line.contains("[Metadata]")
            val cleanLine = line.trim()
            DownloadManager.update(item.id) {
                it.copy(
                    state = if (isPost) DownloadState.PROCESSING else DownloadState.DOWNLOADING,
                    progress = progress.coerceIn(0f, 100f),
                    etaSec = eta.takeIf { v -> v >= 0 },
                    line = cleanLine.ifBlank { it.line },
                )
            }
            val now = System.currentTimeMillis()
            if (now - lastNotify > 600) {
                lastNotify = now
                val pct = if (isPost) -1 else progress.toInt().coerceIn(0, 100)
                val text = when {
                    isPost -> "Converting / embedding…"
                    eta >= 0 -> "$pct% · ~${eta}s left"
                    else -> "$pct%"
                }
                notifyProgress(item.title, text, pct, isPost, item.id)
            }
        }

        try {
            // Retry ladder: some containers reject thumbnail embedding and
            // YouTube serves 403 for certain formats/clients. Each attempt
            // changes one variable before giving up.
            val attempts = mutableListOf<DownloadSpec>()
            attempts += pending.spec
            if (pending.spec.embedThumbnail) {
                attempts += pending.spec.copy(embedThumbnail = false)
            }
            if (!pending.spec.isVideo && pending.spec.customFormat == null) {
                attempts += pending.spec.copy(
                    embedThumbnail = false,
                    formatOverride = "ba[ext=m4a]/bestaudio/best",
                )
            }
            attempts += pending.spec.copy(
                embedThumbnail = false,
                extractorArgs = "youtube:player_client=ios,android_vr,web_safari",
            )

            var out: String? = null
            var lastError: Exception? = null
            for ((attemptIndex, attemptSpec) in attempts.withIndex()) {
                try {
                    out = Downloader.executeDownload(attemptSpec, template, item.id, onProgress)
                    break
                } catch (e: Exception) {
                    if (DownloadManager.isCancelled(item.id) ||
                        e is com.yausername.youtubedl_android.YoutubeDL.CanceledException
                    ) {
                        throw e
                    }
                    lastError = e
                    if (attemptIndex == attempts.lastIndex) throw e
                    DownloadManager.update(item.id) {
                        it.copy(
                            line = "That attempt failed — retrying fallback ${attemptIndex + 2}/${attempts.size}…",
                            state = DownloadState.DOWNLOADING,
                            progress = 0f,
                        )
                    }
                    withContext(Dispatchers.IO) { LibraryStore.clearDir(tempDir) }
                    delay(1200)
                }
            }
            if (out == null) throw lastError ?: IllegalStateException("download failed")
            if (DownloadManager.isCancelled(item.id)) {
                DownloadManager.update(item.id) { it.copy(state = DownloadState.CANCELLED, line = "Cancelled") }
                return
            }
            DownloadManager.update(item.id) { it.copy(state = DownloadState.PROCESSING, line = "Saving to ${pending.settings.saveRoot.label}…") }
            notifyProgress(item.title, "Saving…", -1, true, item.id)
            var files = withContext(Dispatchers.IO) { LibraryStore.findNewFiles(tempDir, before) }
            if (files.isEmpty()) {
                // yt-dlp may exit 0 without a new file (skipped as already
                // downloaded). Rescue any finished media already in temp.
                files = withContext(Dispatchers.IO) { LibraryStore.findMediaFiles(tempDir) }
                if (files.isNotEmpty()) {
                    Log.w("TuneDL", "no new file produced, rescuing existing media: $files")
                }
            }
            if (files.isEmpty()) {
                Log.e("TuneDL", "no file produced for ${pending.spec.url}\nstdout tail:\n${out.takeLast(2000)}")
                DownloadManager.update(item.id) {
                    it.copy(state = DownloadState.ERROR, error = "yt-dlp finished but no file was produced")
                }
                return
            }
            // yt-dlp may leave the downloaded thumbnail next to the media.
            // Only save real media files into the library.
            val imageExts = setOf("jpg", "jpeg", "png", "webp", "bmp")
            val mediaFiles = files.filterNot { it.extension.lowercase() in imageExts }
            val filesToSave = mediaFiles.ifEmpty { files }
            val saved = withContext(Dispatchers.IO) {
                LibraryStore.saveFiles(ctx, filesToSave, pending.settings, pending.spec.isVideo)
            }
            files.filter { it !in filesToSave }.forEach { runCatching { it.delete() } }
            if (saved.isEmpty()) {
                DownloadManager.update(item.id) {
                    it.copy(
                        state = DownloadState.ERROR,
                        error = "Downloaded but could not save to ${saveLocationLabel(pending.settings)} — " +
                            "grant media permission in Settings and retry",
                    )
                }
                notifyError(item.title)
                return
            }
            if (pending.settings.saveLyrics && !pending.lyricsText.isNullOrBlank() && filesToSave.size == 1) {
                val base = filesToSave.first().name.substringBeforeLast('.')
                val ext = if (pending.lyricsSynced) "lrc" else "txt"
                runCatching {
                    LibraryStore.saveTextFile(ctx, base, ext, pending.lyricsText, pending.settings)
                }
            }
            DownloadManager.update(item.id) {
                it.copy(state = DownloadState.DONE, progress = 100f, savedUris = saved, line = "Saved", error = null)
            }
            notifyDone(item.title, saved.size)
            delay(400)
        } catch (e: Exception) {
            if (DownloadManager.isCancelled(item.id) ||
                e is com.yausername.youtubedl_android.YoutubeDL.CanceledException
            ) {
                // cancel() already set the state, but execute may throw before that lands
                DownloadManager.update(item.id) {
                    if (it.state == DownloadState.DONE) it
                    else it.copy(state = DownloadState.CANCELLED, line = "Cancelled")
                }
            } else {
                Log.e("TuneDL", "download failed url=${pending.spec.url}", e)
                DownloadManager.update(item.id) {
                    it.copy(state = DownloadState.ERROR, error = DownloadManager.friendlyError(e.message))
                }
                notifyError(item.title)
            }
        }
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW
        ).apply { description = "yt-dlp download progress" }
        manager.createNotificationChannel(channel)
    }

    private fun mainIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelIntent(itemId: String?): PendingIntent? {
        if (itemId == null) return null
        val intent = Intent(this, DownloadService::class.java).apply {
            action = ACTION_CANCEL
            putExtra(EXTRA_ID, itemId)
        }
        return PendingIntent.getService(
            this, itemId.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildNotification(
        title: String,
        text: String,
        progressPct: Int,
        indeterminate: Boolean,
        cancelItemId: String?,
    ): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(mainIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (indeterminate) {
            builder.setProgress(0, 0, true)
        } else {
            builder.setProgress(100, progressPct.coerceIn(0, 100), false)
        }
        cancelIntent(cancelItemId)?.let { pending ->
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", pending)
        }
        return builder.build()
    }

    private fun notifyProgress(title: String, text: String, pct: Int, indet: Boolean, itemId: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIF_ID, buildNotification(title, text, pct, indet, itemId))
    }

    private fun notifyDone(title: String, count: Int) {
        val manager = getSystemService(NotificationManager::class.java)
        val text = if (count == 1) "Saved to your library" else "Saved $count files"
        manager.notify(NOTIF_ID, buildNotification(title, text, 100, false, null))
    }

    private fun notifyError(title: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIF_ID, buildNotification(title, "Download failed — open TuneDL for details", 0, false, null))
    }

    companion object {
        const val CHANNEL_ID = "downloads"
        const val NOTIF_ID = 1001
        const val ACTION_PROCESS = "com.sigma.tunedl.action.PROCESS_DOWNLOADS"
        const val ACTION_CANCEL = "com.sigma.tunedl.action.CANCEL_DOWNLOAD"
        const val EXTRA_ID = "extra_download_id"
    }
}
