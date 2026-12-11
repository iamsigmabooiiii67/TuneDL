package com.sigma.tunedl.core

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns the MediaController connection to [PlaybackService]. The service runs
 * ExoPlayer in its own foreground process lifecycle so music keeps playing
 * when the UI is backgrounded.
 */
object PlayerRepo {

    val uiState = MutableStateFlow(PlayerUiState())
    val controllerFlow = MutableStateFlow<MediaController?>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var pendingItems: List<LibraryItem>? = null
    private var pendingIndex: Int = 0
    private var pollingStarted = false
    @Volatile private var lastError: String? = null

    fun init(context: Context) {
        if (controllerFlow.value != null) return
        val appContext = context.applicationContext
        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        val future = MediaController.Builder(appContext, token).buildAsync()
        future.addListener({
            val controller = runCatching { future.get() }.getOrNull() ?: return@addListener
            controllerFlow.value = controller
            controller.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) lastError = null
                    snapshot()
                }
                override fun onIsPlayingChanged(isPlaying: Boolean) = snapshot()
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    lastError = null
                    snapshot()
                }
                override fun onPlayerError(error: PlaybackException) {
                    lastError = error.message ?: "Playback failed"
                    snapshot()
                }
                override fun onRepeatModeChanged(repeatMode: Int) = snapshot()
                override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = snapshot()
            })
            snapshot()
            pendingItems?.let { items ->
                val idx = pendingIndex
                pendingItems = null
                applyQueue(controller, items, idx)
            }
            startPolling()
        }, MoreExecutors.directExecutor())
    }

    fun playItems(context: Context, items: List<LibraryItem>, startIndex: Int) {
        if (items.isEmpty()) return
        init(context)
        val controller = controllerFlow.value
        if (controller == null) {
            pendingItems = items
            pendingIndex = startIndex.coerceIn(0, items.lastIndex)
            return
        }
        applyQueue(controller, items, startIndex.coerceIn(0, items.lastIndex))
    }

    private fun applyQueue(controller: MediaController, items: List<LibraryItem>, startIndex: Int) {
        val mediaItems = items.map { item ->
            val builder = MediaItem.Builder()
                .setUri(Uri.parse(item.uriString))
                .setMediaId(item.uriString)
                .setMimeType(item.mimeType)
            val meta = MediaMetadata.Builder()
                .setTitle(item.title.ifBlank { item.displayName })
                .setDisplayTitle(item.title.ifBlank { item.displayName })
            item.artworkUriString?.let { meta.setArtworkUri(Uri.parse(it)) }
            builder.setMediaMetadata(meta.build())
            builder.build()
        }
        controller.setMediaItems(mediaItems, startIndex, 0L)
        controller.prepare()
        controller.play()
        snapshot()
    }

    fun togglePlay() {
        val controller = controllerFlow.value ?: return
        if (controller.isPlaying) controller.pause() else controller.play()
        snapshot()
    }

    fun seekTo(positionMs: Long) {
        controllerFlow.value?.seekTo(positionMs)
        snapshot()
    }

    fun seekToNext() {
        controllerFlow.value?.seekToNextMediaItem()
        snapshot()
    }

    fun seekToPrevious() {
        controllerFlow.value?.seekToPreviousMediaItem()
        snapshot()
    }

    fun setShuffle(enabled: Boolean) {
        controllerFlow.value?.shuffleModeEnabled = enabled
        snapshot()
    }

    fun cycleRepeat() {
        val controller = controllerFlow.value ?: return
        controller.repeatMode = when (controller.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        snapshot()
    }

    fun cycleSpeed() {
        val controller = controllerFlow.value ?: return
        val speeds = listOf(1f, 1.25f, 1.5f, 2f, 0.5f)
        val next = speeds.firstOrNull { it > controller.playbackParameters.speed + 0.01f } ?: 1f
        controller.setPlaybackSpeed(next)
        snapshot()
    }

    fun stopAndClear() {
        val controller = controllerFlow.value ?: return
        controller.stop()
        controller.clearMediaItems()
        snapshot()
    }

    private fun startPolling() {
        if (pollingStarted) return
        pollingStarted = true
        scope.launch {
            while (true) {
                delay(500)
                if (controllerFlow.value != null) snapshot()
            }
        }
    }

    private fun snapshot() {
        val controller = controllerFlow.value
        if (controller == null) {
            uiState.value = PlayerUiState()
            return
        }
        val item = controller.currentMediaItem
        val metadata = item?.mediaMetadata
        val uriString = item?.localConfiguration?.uri?.toString()
        val mime = item?.localConfiguration?.mimeType
        // Trust the actual video track size over mime guesses: audio-only
        // webm files are often classified video/webm by extension.
        val isVideo = controller.videoSize.width > 0 ||
            (mime?.startsWith("video") == true && uriString != null && !hasWebmAudioHint(uriString))
        uiState.value = PlayerUiState(
            connected = true,
            hasItem = item != null,
            title = metadata?.title?.toString()
                ?: metadata?.displayTitle?.toString()
                ?: "",
            uriString = uriString,
            artworkUriString = metadata?.artworkUri?.toString(),
            speed = controller.playbackParameters.speed,
            isVideo = isVideo || (controller.videoSize.width > 0),
            isPlaying = controller.isPlaying,
            isBuffering = controller.playbackState == Player.STATE_BUFFERING,
            positionMs = controller.currentPosition.coerceAtLeast(0),
            durationMs = controller.duration.takeIf { it > 0 } ?: 0L,
            index = controller.currentMediaItemIndex,
            count = controller.mediaItemCount,
            shuffle = controller.shuffleModeEnabled,
            repeatMode = controller.repeatMode,
            error = lastError,
        )
    }

    private fun isVideoUri(uri: String): Boolean {
        val lower = uri.lowercase()
        return lower.contains("/video/") || lower.contains("video")
    }

    /** Audio-only webm (opus) has no video track; don't show a video surface for it. */
    private fun hasWebmAudioHint(uri: String): Boolean =
        uri.lowercase().substringAfterLast('.').startsWith("webm")

    /** Keeps the UI thread warm after process death; connection rebuilds lazily. */
    suspend fun ensureConnected(context: Context) = withContext(Dispatchers.Main) {
        init(context)
    }
}
