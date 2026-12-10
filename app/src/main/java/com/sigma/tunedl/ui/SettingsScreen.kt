package com.sigma.tunedl.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import com.sigma.tunedl.core.AppSettings
import com.sigma.tunedl.core.AppUpdater
import com.sigma.tunedl.core.UpdateState
import com.sigma.tunedl.core.AudioPreset
import com.sigma.tunedl.core.Downloader
import com.sigma.tunedl.core.Engine
import com.sigma.tunedl.core.EngineState
import com.sigma.tunedl.core.LibraryStore
import com.sigma.tunedl.core.SaveRoot
import com.sigma.tunedl.core.VideoPreset
import com.sigma.tunedl.core.formatBytes
import com.sigma.tunedl.core.sanitizeFolderName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun cookiesFile(context: android.content.Context): File = File(context.filesDir, "cookies.txt")

private fun cookiesFileInfo(context: android.content.Context): String? {
    val f = cookiesFile(context)
    return if (f.exists() && f.length() > 0) "cookies.txt · ${formatBytes(f.length())}" else null
}

private fun mediaPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO)
    } else {
        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

private fun hasMediaPermission(context: android.content.Context): Boolean =
    mediaPermissions().all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun SwitchRow(
    label: String,
    description: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            description?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun RadioRow(
    label: String,
    description: String? = null,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            description?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun SettingsScreen(
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engineState by Engine.state.collectAsState()

    var folderText by remember(settings.folderName) { mutableStateOf(settings.folderName) }
    var updating by remember { mutableStateOf(false) }
    var updateStatus by remember { mutableStateOf<String?>(null) }
    var ytVersion by remember { mutableStateOf(Engine.ytDlpVersion) }
    var libraryStats by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    var tempMessage by remember { mutableStateOf<String?>(null) }
    var cookiesInfo by remember { mutableStateOf(cookiesFileInfo(context)) }
    var cookiesStatus by remember { mutableStateOf<String?>(null) }
    var mediaGranted by remember { mutableStateOf(hasMediaPermission(context)) }
    val mediaPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { mediaGranted = hasMediaPermission(context) }

    LaunchedEffect(engineState) {
        if (engineState == EngineState.READY) ytVersion = Engine.ytDlpVersion
    }
    LaunchedEffect(settings.folderName, settings.saveRoot, settings.customTreeUri) {
        libraryStats = withContext(Dispatchers.IO) {
            val list = LibraryStore.listLibrary(context, settings)
            list.size to list.sumOf { it.sizeBytes }
        }
    }

    val treeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, flags)
            }
            onUpdateSettings {
                it.copy(saveRoot = SaveRoot.CUSTOM, customTreeUri = uri.toString())
            }
        }
    }

    val cookiesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val file = withContext(Dispatchers.IO) {
                    val dest = cookiesFile(context)
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        dest.outputStream().use { input.copyTo(it) }
                    }
                    dest
                }
                if (settings.useCookies) Downloader.cookiesPath = file.absolutePath
                cookiesInfo = cookiesFileInfo(context)
                cookiesStatus = "cookies.txt imported (${formatBytes(file.length())})."
            }
        }
    }

    val customName = remember(settings.customTreeUri) {
        settings.customTreeUri?.let { uriString ->
            runCatching {
                DocumentFile.fromTreeUri(context, Uri.parse(uriString))?.name
            }.getOrNull()
        }
    }

    fun saveRootDescription(root: SaveRoot): String {
        val folder = sanitizeFolderName(settings.folderName)
        return when (root) {
            SaveRoot.MUSIC -> "Music/$folder — shows in most music players"
            SaveRoot.DOWNLOADS -> "Download/$folder — easy to find in Files"
            SaveRoot.MOVIES -> "Movies/$folder — good for video downloads"
            SaveRoot.CUSTOM -> customName?.let { "Folder: $it" } ?: "Pick any folder with the system picker"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

        SectionCard("Defaults") {
            SwitchRow(
                label = "Open in Video mode",
                description = "Download screen starts on MP4 instead of audio",
                checked = settings.defaultVideo,
                onCheckedChange = { checked -> onUpdateSettings { it.copy(defaultVideo = checked) } },
            )
            Text("Default audio", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            AudioPreset.entries.forEach { preset ->
                RadioRow(
                    label = preset.label,
                    description = preset.description,
                    selected = settings.defaultAudioPreset == preset,
                    onClick = { onUpdateSettings { it.copy(defaultAudioPreset = preset) } },
                )
            }
            Text("Default video", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            VideoPreset.entries.forEach { preset ->
                RadioRow(
                    label = preset.label,
                    selected = settings.defaultVideoPreset == preset,
                    onClick = { onUpdateSettings { it.copy(defaultVideoPreset = preset) } },
                )
            }
        }

        SectionCard("Save location") {
            SaveRoot.entries.forEach { root ->
                RadioRow(
                    label = root.label,
                    description = saveRootDescription(root),
                    selected = settings.saveRoot == root,
                    onClick = { onUpdateSettings { it.copy(saveRoot = root) } },
                )
            }
            OutlinedButton(onClick = { treeLauncher.launch(null) }) {
                Icon(Icons.Filled.FolderOpen, contentDescription = null)
                Spacer(Modifier.padding(horizontal = 2.dp))
                Text("Choose custom folder…")
            }
            if (settings.saveRoot != SaveRoot.CUSTOM) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = folderText,
                        onValueChange = { folderText = it },
                        label = { Text("Subfolder name") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            val clean = sanitizeFolderName(folderText)
                            folderText = clean
                            onUpdateSettings { it.copy(folderName = clean) }
                        }
                    ) { Text("Apply") }
                }
                Text(
                    "Files land in ${settings.saveRoot.mediaStoreRoot}/${sanitizeFolderName(folderText)}/",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        SectionCard("Download options") {
            SwitchRow(
                label = "Embed thumbnail",
                description = "Cover art baked into the file",
                checked = settings.embedThumbnail,
                onCheckedChange = { onUpdateSettings { s -> s.copy(embedThumbnail = it) } },
            )
            SwitchRow(
                label = "Embed metadata",
                description = "Title, uploader and URL written into tags",
                checked = settings.embedMetadata,
                onCheckedChange = { onUpdateSettings { s -> s.copy(embedMetadata = it) } },
            )
            SwitchRow(
                label = "Skip sponsor segments",
                description = "yt-dlp SponsorBlock removal",
                checked = settings.sponsorBlock,
                onCheckedChange = { onUpdateSettings { s -> s.copy(sponsorBlock = it) } },
            )
            SwitchRow(
                label = "Download playlists",
                description = "Off = only the single video",
                checked = settings.downloadPlaylist,
                onCheckedChange = { onUpdateSettings { s -> s.copy(downloadPlaylist = it) } },
            )
            SwitchRow(
                label = "Save lyrics file",
                description = "Write .lrc/.txt next to tracks when lyrics were fetched",
                checked = settings.saveLyrics,
                onCheckedChange = { onUpdateSettings { s -> s.copy(saveLyrics = it) } },
            )
            SwitchRow(
                label = "Auto lyrics in player",
                description = "Look up LRCLib lyrics for the playing track",
                checked = settings.autoLyricsInPlayer,
                onCheckedChange = { onUpdateSettings { s -> s.copy(autoLyricsInPlayer = it) } },
            )
            SwitchRow(
                label = "Auto-update yt-dlp",
                description = "Refresh extractors twice a day in the background",
                checked = settings.autoUpdateYtDlp,
                onCheckedChange = { onUpdateSettings { s -> s.copy(autoUpdateYtDlp = it) } },
            )
        }

        SectionCard("Cookies") {
            SwitchRow(
                label = "Use cookies.txt",
                description = "Helps when YouTube returns 403 / bot checks",
                checked = settings.useCookies,
                onCheckedChange = { enabled ->
                    onUpdateSettings { s -> s.copy(useCookies = enabled) }
                    val f = cookiesFile(context)
                    Downloader.cookiesPath = if (enabled && f.exists() && f.length() > 0) {
                        f.absolutePath
                    } else {
                        null
                    }
                },
            )
            Text(
                cookiesInfo ?: "No cookies file imported.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { cookiesLauncher.launch(arrayOf("*/*")) }) {
                    Text("Import cookies.txt…")
                }
                if (cookiesInfo != null) {
                    OutlinedButton(onClick = {
                        cookiesFile(context).delete()
                        Downloader.cookiesPath = null
                        cookiesInfo = null
                        cookiesStatus = "Cookies file removed."
                    }) { Text("Remove") }
                }
            }
            cookiesStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Text(
                "Export cookies.txt from your browser (e.g. extension “Get cookies.txt”) while logged in, then import it here. Keep it private.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SectionCard("App updates") {
            val updateState by AppUpdater.state.collectAsState()
            Text("Installed: ${AppUpdater.installedVersionName(context)} (build ${AppUpdater.installedVersionCode(context)})")
            SwitchRow(
                label = "Auto-update app",
                description = "Check the latest GitHub release on startup and download it in the background",
                checked = settings.autoUpdateApp,
                onCheckedChange = { onUpdateSettings { s -> s.copy(autoUpdateApp = it) } },
            )
            when (val st = updateState) {
                is UpdateState.Checking -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.padding(end = 2.dp))
                    Text("Checking GitHub releases…", style = MaterialTheme.typography.bodySmall)
                }
                is UpdateState.UpToDate -> Text("You're on the latest build.", style = MaterialTheme.typography.bodySmall)
                is UpdateState.Available -> {
                    Text(
                        "Update available: build ${st.info.versionCode ?: "?"} (${formatBytes(st.info.sizeBytes)})",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(onClick = {
                        scope.launch { AppUpdater.download(context, st.info) }
                    }) { Text("Download update") }
                }
                is UpdateState.Downloading -> {
                    LinearProgressIndicator(progress = { st.progress / 100f }, modifier = Modifier.fillMaxWidth())
                    Text("Downloading update… ${st.progress}%")
                }
                is UpdateState.Ready -> {
                    Text("Update downloaded and ready to install.", style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = { AppUpdater.install(context, st.file) }) { Text("Install update") }
                    if (!AppUpdater.canInstallPackages(context)) {
                        Text(
                            "Android will ask you to allow installs from TuneDL first.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                is UpdateState.Error -> Text(st.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                is UpdateState.Idle -> Unit
            }
            OutlinedButton(
                onClick = { AppUpdater.checkAsync(context, downloadIfAvailable = false) },
                enabled = updateState !is UpdateState.Checking && updateState !is UpdateState.Downloading,
            ) { Text("Check for updates") }
        }

        SectionCard("yt-dlp engine") {
            Text("Version: $ytVersion")
            Text(
                "Formats and extractors change upstream often. Update when a site stops working.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = {
                    updating = true
                    updateStatus = null
                    scope.launch {
                        try {
                            val status = Downloader.updateYtDlp(context)
                            ytVersion = Engine.ytDlpVersion
                            updateStatus = "Update check finished: $status (yt-dlp $ytVersion)"
                        } catch (e: Exception) {
                            updateStatus = "Update failed: ${e.message?.take(180) ?: "unknown error"}"
                        } finally {
                            updating = false
                        }
                    }
                },
                enabled = !updating && engineState == EngineState.READY,
            ) {
                if (updating) CircularProgressIndicator(modifier = Modifier.padding(end = 6.dp))
                Icon(Icons.Filled.Refresh, contentDescription = null)
                Spacer(Modifier.padding(horizontal = 2.dp))
                Text(if (updating) "Updating…" else "Update yt-dlp")
            }
            updateStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }

        SectionCard("Storage") {
            libraryStats?.let { (count, size) ->
                Text("Library: $count files · ${formatBytes(size)} in ${saveLocationLabel(settings)}")
            } ?: Text("Scanning library…")
            OutlinedButton(
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { LibraryStore.clearTemp(context) }
                        tempMessage = "Temp cache cleared."
                    }
                }
            ) { Text("Clear temp download cache") }
            tempMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            OutlinedButton(onClick = { mediaPermLauncher.launch(mediaPermissions()) }) {
                Text(if (mediaGranted) "Media access granted ✓" else "Grant media access")
            }
            Text(
                "Lets the Library tab see your saved files on restrictive OEMs (e.g. Samsung).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SectionCard("About") {
            Text(
                "TuneDL runs real yt-dlp (Python) + ffmpeg on-device. " +
                    "Download only content you have the rights to save, and expect to update yt-dlp when sites change.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(4.dp))
            Text("Version 1.0.0", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Spacer(Modifier.height(16.dp))
    }
}
