package com.sigma.tunedl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.sigma.tunedl.core.AppSettings
import com.sigma.tunedl.core.LrcLine
import com.sigma.tunedl.core.LyricsRepo
import com.sigma.tunedl.core.PlayerRepo
import com.sigma.tunedl.core.formatDuration
import kotlinx.coroutines.launch

fun cleanTrackTitle(title: String): String {
    var t = title.trim()
    t = t.replace(Regex("\\s*\\[[A-Za-z0-9_-]{6,}\\]\\s*$"), "")
    // Drop director/video suffixes and parentheticals that wreck lyrics search,
    // e.g. "Song (Exclusive Music Video) II Dir. Someone" -> "Song".
    t = t.replace(Regex("\\s+II\\s+Dir\\..*$"), "")
    t = t.replace(Regex("\\s+Dir\\..*$"), "")
    t = t.replace(Regex("\\s*\\([^)]*\\)"), "")
    t = t.replace(Regex("\\s{2,}"), " ")
    t = t.substringBeforeLast('.', t)
    return t.trim().ifBlank { title }
}

fun splitArtistTitle(cleanTitle: String): Pair<String?, String> {
    val parts = cleanTitle.split(" - ", limit = 2)
    return if (parts.size == 2) parts[0].trim() to parts[1].trim()
    else null to cleanTitle
}

@Composable
fun MiniPlayer(onClick: () -> Unit) {
    val state by PlayerRepo.uiState.collectAsState()
    if (!state.hasItem) return

    Surface(
        tonalElevation = 3.dp,
        color = MaterialTheme.typography.bodyMedium.color.copy(alpha = 0f).let {
            MaterialTheme.colorScheme.surfaceVariant
        },
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
    ) {
        Column {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val artModel = state.artworkUriString ?: state.uriString
                if (artModel != null) {
                    AsyncImage(
                        model = artModel,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)),
                    )
                } else {
                    Box(
                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.MusicNote, contentDescription = null)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.title.ifBlank { "Now playing" },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = when {
                            state.isBuffering -> "Buffering…"
                            state.count > 0 -> "${state.index + 1} of ${state.count}"
                            else -> ""
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { PlayerRepo.togglePlay() }) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (state.isPlaying) "Pause" else "Play",
                    )
                }
                if (state.count > 1) {
                    IconButton(onClick = { PlayerRepo.seekToNext() }) {
                        Icon(Icons.Filled.SkipNext, contentDescription = "Next")
                    }
                }
            }
            if (state.durationMs > 0) {
                LinearProgressIndicator(
                    progress = { (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                )
            }
        }
    }
}

@Composable
private fun SyncedLyricsList(lines: List<LrcLine>, positionMs: Long) {
    val active = LyricsRepo.activeLrcIndex(lines, positionMs)
    val listState = rememberLazyListState()
    LaunchedEffect(active) {
        if (active >= 0) listState.animateScrollToItem(active)
    }
    Column {
        Text(
            text = "Synced lyrics — tap a line to jump",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
        ) {
            itemsIndexed(lines, key = { index, _ -> index }) { index, line ->
                val isActive = index == active
                Text(
                    text = line.text.ifBlank { "•" },
                    textAlign = TextAlign.Center,
                    style = if (isActive) {
                        MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            lineHeight = 28.sp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        MaterialTheme.typography.bodyLarge.copy(
                            fontSize = 17.sp,
                            lineHeight = 26.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { PlayerRepo.seekTo(line.timeMs) }
                        .padding(horizontal = 16.dp, vertical = if (line.text.isBlank()) 2.dp else 7.dp),
                )
            }
        }
    }
}

@Composable
fun PlayerScreen(
    settings: AppSettings,
    onClose: () -> Unit,
) {
    val state by PlayerRepo.uiState.collectAsState()
    val controller by PlayerRepo.controllerFlow.collectAsState()
    val scope = rememberCoroutineScope()

    var draggingPos by remember { mutableStateOf<Long?>(null) }
    var playerLyrics by remember { mutableStateOf<String?>(null) }
    var lyricsLoading by remember { mutableStateOf(false) }
    var lyricsRefreshKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(state.uriString, settings.autoLyricsInPlayer, lyricsRefreshKey) {
        playerLyrics = null
        if (!settings.autoLyricsInPlayer || state.uriString == null || state.title.isBlank()) return@LaunchedEffect
        lyricsLoading = true
        val (artist, track) = splitArtistTitle(cleanTrackTitle(state.title))
        val hit = runCatching {
            LyricsRepo.bestFor(track, artist)
        }.getOrNull()
        playerLyrics = hit?.lyrics
        lyricsLoading = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Now playing", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (state.count > 0) {
                Text(
                    "${state.index + 1} / ${state.count}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (!state.hasItem) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Nothing is playing", fontWeight = FontWeight.SemiBold)
                    Text("Open the Library tab and tap Play on any downloaded track or video. Playback continues in the background with notification controls.")
                }
            }
            return@Column
        }

        val currentPlayer: Player? = controller
        if (state.isVideo && currentPlayer != null) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = currentPlayer
                        useController = false
                        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    }
                },
                update = { view -> view.player = currentPlayer },
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 340.dp)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.MusicNote, contentDescription = null, modifier = Modifier.size(72.dp))
                val artModel = state.artworkUriString ?: state.uriString
                if (artModel != null) {
                    AsyncImage(
                        model = artModel,
                        contentDescription = state.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        Text(
            text = state.title.ifBlank { "Unknown title" },
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )

        if (state.isBuffering) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        state.error?.let { err ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Playback error: $err",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        val duration = state.durationMs.coerceAtLeast(0L)
        val position = (draggingPos ?: state.positionMs).coerceIn(0L, duration.coerceAtLeast(0L))
        Slider(
            value = position.toFloat(),
            onValueChange = { draggingPos = it.toLong() },
            onValueChangeFinished = {
                draggingPos?.let { PlayerRepo.seekTo(it) }
                draggingPos = null
            },
            valueRange = 0f..duration.coerceAtLeast(1L).toFloat(),
            enabled = duration > 0,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(formatDuration(position / 1000), style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.weight(1f))
            Text(formatDuration(duration / 1000), style = MaterialTheme.typography.bodySmall)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { PlayerRepo.setShuffle(!state.shuffle) }) {
                Icon(
                    Icons.Filled.Shuffle,
                    contentDescription = "Shuffle",
                    tint = if (state.shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
            IconButton(onClick = { PlayerRepo.seekToPrevious() }, enabled = state.count > 1) {
                Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous")
            }
            FilledIconButton(
                onClick = { PlayerRepo.togglePlay() },
                modifier = Modifier.size(68.dp),
            ) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                    modifier = Modifier.size(36.dp),
                )
            }
            IconButton(onClick = { PlayerRepo.seekToNext() }, enabled = state.count > 1) {
                Icon(Icons.Filled.SkipNext, contentDescription = "Next")
            }
            IconButton(onClick = { PlayerRepo.cycleRepeat() }) {
                Icon(
                    imageVector = if (state.repeatMode == 2) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                    contentDescription = "Repeat: ${state.repeatLabel}",
                    tint = if (state.repeatMode != 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { PlayerRepo.cycleSpeed() }) {
                Text("Speed ${if (state.speed == 1f) "1x" else "${state.speed}x"}")
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = {
                scope.launch { PlayerRepo.stopAndClear() }
            }) { Text("Stop") }
        }

        if (settings.autoLyricsInPlayer) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Lyrics", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { lyricsRefreshKey++ }) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Reload lyrics")
                        }
                    }
                    when {
                        lyricsLoading -> Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp))
                            Text("Searching LRCLib…", style = MaterialTheme.typography.bodySmall)
                        }
                        playerLyrics != null -> {
                            val lyricsValue = playerLyrics!!
                            val syncedLines = remember(lyricsValue) { LyricsRepo.parseLrc(lyricsValue) }
                            if (syncedLines.isNotEmpty()) {
                                SyncedLyricsList(lines = syncedLines, positionMs = state.positionMs)
                            } else {
                                Box(
                                    modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState())
                                ) {
                                    Text(
                                        text = lyricsValue,
                                        style = MaterialTheme.typography.bodyLarge.copy(
                                            fontSize = 17.sp,
                                            lineHeight = 29.sp,
                                        ),
                                        modifier = Modifier.padding(4.dp),
                                    )
                                }
                            }
                        }
                        else -> Text(
                            "No lyrics found for this track on LRCLib.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}
