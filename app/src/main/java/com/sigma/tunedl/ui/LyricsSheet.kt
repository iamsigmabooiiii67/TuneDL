package com.sigma.tunedl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sigma.tunedl.core.Downloader
import com.sigma.tunedl.core.LrcHit
import com.sigma.tunedl.core.LyricsRepo
import com.sigma.tunedl.core.formatDuration
import kotlinx.coroutines.launch

/**
 * Content for the lyrics bottom sheet. Sources, in order of usefulness:
 * LRCLib best match, LRCLib search, video captions, any public lyrics URL.
 */
@Composable
fun LyricsSheetContent(
    track: String,
    artist: String?,
    videoUrl: String?,
    onUseLyrics: (text: String, synced: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var query by remember { mutableStateOf(listOfNotNull(artist, track).joinToString(" ").trim()) }
    var urlInput by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<LrcHit>>(emptyList()) }
    var lyricsText by remember { mutableStateOf<String?>(null) }
    var lyricsSynced by remember { mutableStateOf(false) }
    var lyricsTitle by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun clearError() { error = null }

    fun showLyrics(text: String, synced: Boolean, title: String) {
        lyricsText = text
        lyricsSynced = synced
        lyricsTitle = title
        loading = null
    }

    fun showHit(hit: LrcHit) {
        val text = hit.lyrics
        if (text == null) {
            error = "That result has no lyrics text."
            return
        }
        showLyrics(text, hit.isSynced, "${hit.artist} — ${hit.name}")
    }

    fun bestMatch() {
        scope.launch {
            loading = "Searching LRCLib…"
            clearError()
            val hit = runCatching { LyricsRepo.bestFor(track, artist) }.getOrNull()
            loading = null
            if (hit != null) showHit(hit) else error = "No match on LRCLib. Try a search below or paste a lyrics link."
        }
    }

    fun search() {
        scope.launch {
            loading = "Searching LRCLib…"
            clearError()
            hits = runCatching { LyricsRepo.searchLrcLib(query) }.getOrDefault(emptyList())
            loading = null
            if (hits.isEmpty()) error = "No LRCLib results for that search."
        }
    }

    fun captions() {
        val url = videoUrl ?: return
        scope.launch {
            loading = "Fetching captions via yt-dlp…"
            clearError()
            val text = runCatching { Downloader.fetchCaptions(context, url) }.getOrNull()
            if (!text.isNullOrBlank()) {
                showLyrics(text, false, "Captions · $track")
            } else {
                loading = null
                error = "No captions available for this video."
            }
        }
    }

    fun fromUrl() {
        scope.launch {
            loading = "Fetching lyrics page…"
            clearError()
            val text = runCatching { LyricsRepo.fetchFromUrl(urlInput) }.getOrNull()
            if (!text.isNullOrBlank()) {
                showLyrics(text, false, urlInput)
            } else {
                loading = null
                error = "Could not extract readable text from that link."
            }
        }
    }

    LaunchedEffect(Unit) { bestMatch() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Lyrics",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss) {
                Icon(Icons.Filled.Close, contentDescription = "Close")
            }
        }
        Text(
            text = listOfNotNull(artist, track).joinToString(" — "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { bestMatch() }, enabled = loading == null) {
                Icon(Icons.Filled.MusicNote, contentDescription = null)
                Spacer(Modifier.padding(horizontal = 2.dp))
                Text("LRCLib best match")
            }
            OutlinedButton(onClick = { captions() }, enabled = loading == null && videoUrl != null) {
                Text("Video captions")
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Search LRCLib") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { search() }, enabled = loading == null) {
                Icon(Icons.Filled.Search, contentDescription = "Search lyrics")
            }
        }

        if (hits.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 180.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                hits.forEachIndexed { index, hit ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showHit(hit) }
                            .padding(vertical = 8.dp),
                    ) {
                        Text(
                            text = "${hit.artist} — ${hit.name}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = listOfNotNull(
                                hit.albumName,
                                hit.durationSec?.let { formatDuration(it.toLong()) },
                                if (hit.lyrics == null) "no lyrics" else if (hit.isSynced) "synced" else "plain",
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (index < hits.lastIndex) HorizontalDivider()
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                label = { Text("Paste a public lyrics link") },
                placeholder = { Text("https://…") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = { fromUrl() },
                enabled = loading == null && urlInput.isNotBlank(),
            ) {
                Icon(Icons.Filled.Link, contentDescription = "Fetch lyrics from link")
            }
        }

        if (loading != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator()
                Text(loading ?: "")
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        val lyrics = lyricsText
        if (lyrics != null) {
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = lyricsTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (lyricsSynced) {
                    Text(
                        text = "synced .lrc",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            val parsedLines = remember(lyrics) { LyricsRepo.parseLrc(lyrics) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (parsedLines.isNotEmpty()) {
                        parsedLines.forEach { line ->
                            Text(
                                text = line.text.ifBlank { "•" },
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontSize = 17.sp,
                                    lineHeight = 27.sp,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = if (line.text.isBlank()) 1.dp else 4.dp),
                            )
                        }
                    } else {
                        Text(
                            text = lyrics,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = 17.sp,
                                lineHeight = 29.sp,
                            ),
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(lyrics)) }) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null)
                    Spacer(Modifier.padding(horizontal = 2.dp))
                    Text("Copy")
                }
                Button(onClick = { onUseLyrics(lyrics, lyricsSynced) }) {
                    Icon(Icons.Filled.Check, contentDescription = null)
                    Spacer(Modifier.padding(horizontal = 2.dp))
                    Text("Use for download")
                }
            }
        }

        Text(
            text = "Tip: enable “Save lyrics file” in Settings and the text is saved next to the track as .lrc/.txt.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
    }
}
