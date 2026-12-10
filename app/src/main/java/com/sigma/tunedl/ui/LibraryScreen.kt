package com.sigma.tunedl.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.sigma.tunedl.core.AppSettings
import com.sigma.tunedl.core.LibraryItem
import com.sigma.tunedl.core.LibraryStore
import com.sigma.tunedl.core.PlayerRepo
import com.sigma.tunedl.core.formatBytes
import com.sigma.tunedl.core.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LibraryScreen(
    settings: AppSettings,
    onGoDownload: () -> Unit,
    onOpenPlayer: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var items by remember { mutableStateOf<List<LibraryItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var filter by rememberSaveable { mutableStateOf("") }
    var refreshKey by remember { mutableIntStateOf(0) }
    var deleteCandidate by remember { mutableStateOf<LibraryItem?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(refreshKey, settings.folderName, settings.saveRoot, settings.customTreeUri) {
        loading = true
        items = withContext(Dispatchers.IO) { LibraryStore.listLibrary(context, settings) }
        loading = false
    }

    val filtered = remember(items, filter) {
        if (filter.isBlank()) items
        else items.filter {
            it.title.contains(filter, ignoreCase = true) ||
                it.displayName.contains(filter, ignoreCase = true)
        }
    }
    val totalSize = items.sumOf { it.sizeBytes }

    fun playFrom(item: LibraryItem) {
        val queue = filtered.ifEmpty { items }
        val index = queue.indexOfFirst { it.uriString == item.uriString }.coerceAtLeast(0)
        PlayerRepo.playItems(context, queue, index)
        onOpenPlayer()
    }

    fun share(item: LibraryItem) {
        val uri = Uri.parse(item.uriString)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = item.mimeType ?: "*/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share"))
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Library", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    text = "${items.size} files · ${formatBytes(totalSize)} · ${saveLocationLabel(settings)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.typography.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { refreshKey++ }) {
                Icon(Icons.Filled.Refresh, contentDescription = "Refresh library")
            }
            if (items.isNotEmpty()) {
                Button(onClick = {
                    PlayerRepo.playItems(context, items, 0)
                    onOpenPlayer()
                }) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Play all")
                }
            }
        }

        OutlinedTextField(
            value = filter,
            onValueChange = { filter = it },
            label = { Text("Filter downloads") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        if (loading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp))
                Text("Scanning ${saveLocationLabel(settings)}…")
            }
        }

        if (!loading && items.isEmpty()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Nothing here yet", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Downloads saved to ${saveLocationLabel(settings)} show up here. " +
                            "Paste a link on the Download tab to grab your first track.",
                    )
                    Button(onClick = onGoDownload) { Text("Go to Download") }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(filtered, key = { it.uriString }) { item ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AsyncImage(
                            model = item.artworkUriString ?: item.uriString,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title.ifBlank { item.displayName },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val ext = item.displayName.substringAfterLast('.', "").uppercase()
                            Text(
                                text = listOfNotNull(
                                    formatDuration(item.durationMs / 1000),
                                    formatBytes(item.sizeBytes),
                                    ext.ifBlank { null },
                                    if (item.isVideo) "VIDEO" else "AUDIO",
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.typography.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { playFrom(item) }) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = "Play")
                            Text("Play")
                        }
                        IconButton(onClick = { menuFor = item.uriString }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "More actions")
                        }
                        DropdownMenu(
                            expanded = menuFor == item.uriString,
                            onDismissRequest = { menuFor = null },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Play") },
                                leadingIcon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                                onClick = { menuFor = null; playFrom(item) },
                            )
                            DropdownMenuItem(
                                text = { Text("Share") },
                                leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
                                onClick = { menuFor = null; share(item) },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete") },
                                leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                                onClick = { menuFor = null; deleteCandidate = item },
                            )
                        }
                    }
                }
            }
        }
    }

    deleteCandidate?.let { item ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text("Delete file?") },
            text = { Text(item.displayName) },
            confirmButton = {
                TextButton(onClick = {
                    deleteCandidate = null
                    scope.launch {
                        withContext(Dispatchers.IO) { LibraryStore.deleteItem(context, item) }
                        refreshKey++
                    }
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) { Text("Cancel") }
            },
        )
    }
}
