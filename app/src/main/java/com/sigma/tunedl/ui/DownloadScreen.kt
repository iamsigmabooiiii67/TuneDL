package com.sigma.tunedl.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.sigma.tunedl.core.AppSettings
import com.sigma.tunedl.core.AudioPreset
import com.sigma.tunedl.core.DownloadItem
import com.sigma.tunedl.core.DownloadManager
import com.sigma.tunedl.core.DownloadSpec
import com.sigma.tunedl.core.DownloadState
import com.sigma.tunedl.core.Downloader
import com.sigma.tunedl.core.Engine
import com.sigma.tunedl.core.EngineState
import com.sigma.tunedl.core.FormatOption
import com.sigma.tunedl.core.LibraryItem
import com.sigma.tunedl.core.PendingDownload
import com.sigma.tunedl.core.PlayerRepo
import com.sigma.tunedl.core.SaveRoot
import com.sigma.tunedl.core.SearchHit
import com.sigma.tunedl.core.VideoMeta
import com.sigma.tunedl.core.VideoPreset
import com.sigma.tunedl.core.formatBytes
import com.sigma.tunedl.core.formatDuration
import com.sigma.tunedl.core.sanitizeFolderName
import kotlinx.coroutines.launch

fun looksLikeUrl(text: String): Boolean {
    val t = text.trim().lowercase()
    return t.startsWith("http://") || t.startsWith("https://") || t.startsWith("www.") ||
        t.contains("youtube.com/") || t.contains("youtu.be/") || t.contains("soundcloud.com/") ||
        t.contains("bandcamp.com/") || t.contains("vimeo.com/")
}

fun saveLocationLabel(settings: AppSettings): String {
    val folder = sanitizeFolderName(settings.folderName)
    return when (settings.saveRoot) {
        SaveRoot.CUSTOM ->
            if (settings.customTreeUri == null) "Music/$folder (pick a folder in Settings)"
            else "Custom folder/$folder"
        else -> "${settings.saveRoot.mediaStoreRoot}/$folder"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadScreen(
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    sharedUrl: String?,
    onConsumeSharedUrl: () -> Unit,
    onOpenPlayer: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val queue by DownloadManager.items.collectAsState()
    val engineState by Engine.state.collectAsState()

    var input by rememberSaveable { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var fetching by remember { mutableStateOf(false) }
    var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var meta by remember { mutableStateOf<VideoMeta?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }

    var isVideoMode by remember { mutableStateOf(settings.defaultVideo) }
    var audioPreset by remember { mutableStateOf(settings.defaultAudioPreset) }
    var videoPreset by remember { mutableStateOf(settings.defaultVideoPreset) }
    var customFormat by remember { mutableStateOf<FormatOption?>(null) }
    var showAllFormats by remember { mutableStateOf(false) }
    var showLyrics by remember { mutableStateOf(false) }
    var lyricsForDownload by remember { mutableStateOf<Pair<String, Boolean>?>(null) }

    LaunchedEffect(meta?.webpageUrl) { lyricsForDownload = null }

    fun fetch(url: String) {
        val target = url.trim()
        if (target.isBlank()) return
        scope.launch {
            fetching = true
            actionError = null
            try {
                meta = Downloader.fetchInfo(target)
                customFormat = null
                hits = emptyList()
            } catch (e: Exception) {
                actionError = DownloadManager.friendlyError(e.message)
            } finally {
                fetching = false
            }
        }
    }

    fun search(query: String) {
        val q = query.trim()
        if (q.isBlank()) return
        scope.launch {
            searching = true
            actionError = null
            try {
                hits = Downloader.search(q)
                if (hits.isEmpty()) actionError = "No results for “$q”."
            } catch (e: Exception) {
                actionError = DownloadManager.friendlyError(e.message)
            } finally {
                searching = false
            }
        }
    }

    fun go() {
        val text = input.trim()
        if (text.isBlank()) return
        if (looksLikeUrl(text)) fetch(text) else search(text)
    }

    LaunchedEffect(sharedUrl) {
        val url = sharedUrl?.trim()
        if (!url.isNullOrBlank()) {
            input = url
            if (looksLikeUrl(url)) fetch(url) else search(url)
            onConsumeSharedUrl()
        }
    }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* granted or not, downloads still enqueue */ }

    val mediaLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* result only affects library visibility on some OEMs */ }

    val treeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            onUpdateSettings { it.copy(saveRoot = SaveRoot.CUSTOM, customTreeUri = uri.toString()) }
        }
    }

    fun enqueueCurrent() {
        val current = meta ?: return
        val url = current.webpageUrl?.takeIf { it.isNotBlank() } ?: input.trim()
        val spec = DownloadSpec(
            url = url,
            isVideo = isVideoMode,
            audioPreset = if (isVideoMode) null else audioPreset,
            videoPreset = if (isVideoMode) videoPreset else null,
            customFormat = customFormat,
            embedMetadata = settings.embedMetadata,
            embedThumbnail = settings.embedThumbnail,
            sponsorBlock = settings.sponsorBlock,
            downloadPlaylist = settings.downloadPlaylist,
        )
        val lyrics = lyricsForDownload
        DownloadManager.enqueue(
            context,
            current.title,
            PendingDownload(
                spec = spec,
                settings = settings,
                lyricsText = lyrics?.first,
                lyricsSynced = lyrics?.second ?: false,
            ),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val mediaPerms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val missingMedia = mediaPerms.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missingMedia.isNotEmpty()) {
            mediaLauncher.launch(missingMedia.toTypedArray())
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (engineState == EngineState.INITIALIZING) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    Text("Starting yt-dlp engine… first launch extracts Python + ffmpeg.")
                }
            }
        } else if (engineState == EngineState.ERROR) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("yt-dlp engine failed to start", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                    Text(Engine.errorMessage ?: "Unknown error", style = MaterialTheme.typography.bodySmall)
                    Text("Restart the app. If it persists, reinstall.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Text("Paste a link or search", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text("YouTube / SoundCloud link, or search…") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = {
                    clipboard.getText()?.text?.trim()?.let { pasted ->
                        if (pasted.isNotBlank()) input = pasted
                    }
                }
            ) {
                Icon(Icons.Filled.ContentPaste, contentDescription = "Paste")
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { go() },
                enabled = input.isNotBlank() && !searching && !fetching && engineState == EngineState.READY,
            ) {
                if (searching || fetching) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp))
                } else if (looksLikeUrl(input)) {
                    Icon(Icons.Filled.Download, contentDescription = null)
                } else {
                    Icon(Icons.Filled.Search, contentDescription = null)
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    when {
                        searching -> "Searching…"
                        fetching -> "Fetching info…"
                        looksLikeUrl(input) -> "Fetch link"
                        else -> "Search"
                    }
                )
            }
            OutlinedButton(onClick = { input = ""; hits = emptyList(); meta = null; actionError = null }) {
                Text("Clear")
            }
        }

        actionError?.let { err ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.Error, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
        }

        // Save location quick picker
        Text("Save to", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            SaveRoot.entries.forEach { root ->
                FilterChip(
                    selected = settings.saveRoot == root,
                    onClick = {
                        onUpdateSettings { it.copy(saveRoot = root) }
                        if (root == SaveRoot.CUSTOM && settings.customTreeUri == null) {
                            treeLauncher.launch(null)
                        }
                    },
                    label = { Text(root.label) },
                    leadingIcon = if (root == SaveRoot.CUSTOM) {
                        { Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    } else null,
                )
            }
        }
        Text(
            text = "→ ${saveLocationLabel(settings)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (hits.isNotEmpty()) {
            Text("Search results", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            hits.forEach { hit ->
                SearchHitRow(hit = hit, onClick = { input = hit.url; fetch(hit.url) })
            }
        }

        val currentMeta = meta
        if (currentMeta != null) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    currentMeta.thumbnail?.takeIf { it.isNotBlank() }?.let { thumb ->
                        AsyncImage(
                            model = thumb,
                            contentDescription = currentMeta.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f)
                                .clip(RoundedCornerShape(8.dp)),
                        )
                    }
                    Text(currentMeta.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = listOfNotNull(
                            currentMeta.uploader,
                            currentMeta.durationSec?.let { formatDuration(it.toLong()) },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !isVideoMode,
                            onClick = { isVideoMode = false; customFormat = null },
                            label = { Text("Audio") },
                            leadingIcon = { Icon(Icons.Filled.MusicNote, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        )
                        FilterChip(
                            selected = isVideoMode,
                            onClick = { isVideoMode = true; customFormat = null },
                            label = { Text("Video (MP4)") },
                        )
                    }

                    if (customFormat != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Specific format: ${customFormat!!.label()}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { customFormat = null }) { Text("Clear") }
                        }
                    }

                    if (!isVideoMode) {
                        AudioPreset.entries.forEach { preset ->
                            val selected = customFormat == null && audioPreset == preset
                            PresetRow(
                                title = preset.label,
                                description = preset.description,
                                selected = selected,
                                onClick = { audioPreset = preset; customFormat = null },
                            )
                        }
                    } else {
                        VideoPreset.entries.forEach { preset ->
                            val selected = customFormat == null && videoPreset == preset
                            PresetRow(
                                title = preset.label,
                                description = "Best available MP4 merge via ffmpeg",
                                selected = selected,
                                onClick = { videoPreset = preset; customFormat = null },
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = { showAllFormats = !showAllFormats },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            if (showAllFormats) "Hide all formats (${currentMeta.formats.size})"
                            else "All formats (${currentMeta.formats.size}) — pick exact stream"
                        )
                    }

                    if (showAllFormats) {
                        FormatList(
                            formats = currentMeta.formats,
                            selected = customFormat,
                            onSelect = { customFormat = it },
                        )
                    }

                    if (lyricsForDownload != null) {
                        Text(
                            "♪ Lyrics attached — will save sidecar if enabled in Settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { enqueueCurrent() },
                            enabled = engineState == EngineState.READY,
                            modifier = Modifier.weight(1f),
                            content = {
                                Icon(Icons.Filled.Download, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    when {
                                        customFormat != null -> "Download format ${customFormat!!.id}"
                                        isVideoMode -> "Download ${videoPreset.label}"
                                        else -> "Download ${audioPreset.label}"
                                    }
                                )
                            },
                        )
                        OutlinedButton(onClick = { showLyrics = true }) {
                            Icon(Icons.Filled.MusicNote, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Lyrics")
                        }
                    }
                    Text(
                        text = "Thumbnail + metadata are embedded in the file.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (queue.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Downloads", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { DownloadManager.clearFinished() }) { Text("Clear finished") }
            }
            queue.reversed().forEach { item ->
                QueueItemCard(
                    item = item,
                    onCancel = { DownloadManager.cancel(item.id) },
                    onDismiss = { DownloadManager.dismiss(item.id) },
                    onPlay = {
                        playSavedItem(context, item, onOpenPlayer)
                    },
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }

    if (showLyrics && meta != null) {
        ModalBottomSheet(
            onDismissRequest = { showLyrics = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
        ) {
            LyricsSheetContent(
                track = meta!!.title,
                artist = meta!!.uploader,
                videoUrl = meta!!.webpageUrl,
                onUseLyrics = { text, synced ->
                    lyricsForDownload = text to synced
                    showLyrics = false
                },
                onDismiss = { showLyrics = false },
            )
        }
    }
}

private fun playSavedItem(context: android.content.Context, item: DownloadItem, onOpenPlayer: () -> Unit) {
    val uriString = item.savedUris.firstOrNull() ?: return
    val segment = Uri.parse(uriString).lastPathSegment ?: item.title
    val ext = segment.substringAfterLast('.', "").lowercase()
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
    val libraryItem = LibraryItem(
        uriString = uriString,
        displayName = segment,
        title = item.title,
        mimeType = mime,
        sizeBytes = 0,
        durationMs = 0,
        albumId = null,
        isCustomTree = false,
    )
    PlayerRepo.playItems(context, listOf(libraryItem), 0)
    onOpenPlayer()
}

@Composable
private fun PresetRow(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = { onClick() })
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun FormatList(
    formats: List<FormatOption>,
    selected: FormatOption?,
    onSelect: (FormatOption) -> Unit,
) {
    val audioOnly = formats.filter { it.isAudioOnly }.sortedByDescending { it.abr ?: 0 }
    val videoOnly = formats.filter { it.isVideoOnly }.sortedByDescending { it.height ?: 0 }
    val combined = formats.filter { it.isCombined }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 340.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        @Composable
        fun section(label: String, list: List<FormatOption>) {
            if (list.isEmpty()) return
            Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
            list.forEach { fmt ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(fmt) }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = selected?.id == fmt.id, onClick = { onSelect(fmt) })
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${fmt.id} · ${fmt.label()}", style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        fmt.fileSizeApprox?.takeIf { it > 0 }?.let { size ->
                            Text("≈ ${formatBytes(size)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        section("Audio only", audioOnly)
        section("Video only (merged with best audio)", videoOnly)
        section("Combined audio+video", combined)
    }
}

@Composable
private fun SearchHitRow(hit: SearchHit, onClick: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().clickable { onClick() }) {
        Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            hit.thumbnail?.takeIf { it.isNotBlank() }?.let { thumb ->
                AsyncImage(
                    model = thumb,
                    contentDescription = hit.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(width = 118.dp, height = 66.dp).clip(RoundedCornerShape(6.dp)),
                )
                Spacer(Modifier.width(10.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(hit.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    text = listOfNotNull(hit.channel, hit.durationSec?.let { formatDuration(it) }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("Tap to load formats", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun QueueItemCard(
    item: DownloadItem,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onPlay: () -> Unit,
) {
    val active = item.state == DownloadState.DOWNLOADING || item.state == DownloadState.PROCESSING || item.state == DownloadState.QUEUED
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (item.isVideo) Icons.Filled.PlayArrow else Icons.Filled.LibraryMusic,
                    contentDescription = null,
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(item.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(item.presetLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                when (item.state) {
                    DownloadState.QUEUED, DownloadState.DOWNLOADING, DownloadState.PROCESSING -> {
                        IconButton(onClick = onCancel) { Icon(Icons.Filled.Close, contentDescription = "Cancel download") }
                    }
                    else -> {
                        IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "Dismiss") }
                    }
                }
            }
            if (active) {
                val pct = item.progress.coerceIn(0f, 100f)
                if (item.state == DownloadState.PROCESSING || pct <= 0f) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(
                        progress = { pct / 100f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text(
                    text = listOfNotNull(
                        item.state.name.lowercase().replaceFirstChar { it.titlecase() },
                        if (pct > 0f) "${pct.toInt()}%" else null,
                        item.etaSec?.let { "ETA ${it}s" },
                        item.line.takeIf { it.isNotBlank() && item.state != DownloadState.PROCESSING },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when (item.state) {
                DownloadState.DONE -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Saved ✓", color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                        if (item.savedUris.isNotEmpty()) {
                            TextButton(onClick = onPlay) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                                Text("Play")
                            }
                        }
                    }
                }
                DownloadState.ERROR -> Text(
                    item.error ?: "Failed",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                DownloadState.CANCELLED -> Text("Cancelled", style = MaterialTheme.typography.bodySmall)
                else -> Unit
            }
        }
    }
}
