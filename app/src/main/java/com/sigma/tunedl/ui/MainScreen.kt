package com.sigma.tunedl.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.sigma.tunedl.core.AppSettings
import com.sigma.tunedl.core.SettingsRepo

enum class MainTab { DOWNLOAD, LIBRARY, SETTINGS }

@Composable
fun MainScreen(
    settingsRepo: SettingsRepo,
    sharedUrl: String?,
    onConsumeSharedUrl: () -> Unit,
) {
    val settings by settingsRepo.settings.collectAsState()
    val onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit = { transform ->
        settingsRepo.update(transform)
    }

    var tab by rememberSaveable { mutableStateOf(MainTab.DOWNLOAD) }
    var showPlayer by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        bottomBar = {
            if (!showPlayer) {
                Column {
                    MiniPlayer(onClick = { showPlayer = true })
                    NavigationBar {
                        NavigationBarItem(
                            selected = tab == MainTab.DOWNLOAD,
                            onClick = { tab = MainTab.DOWNLOAD },
                            icon = { Icon(Icons.Filled.Download, contentDescription = "Download") },
                            label = { Text("Download") },
                        )
                        NavigationBarItem(
                            selected = tab == MainTab.LIBRARY,
                            onClick = { tab = MainTab.LIBRARY },
                            icon = { Icon(Icons.Filled.LibraryMusic, contentDescription = "Library") },
                            label = { Text("Library") },
                        )
                        NavigationBarItem(
                            selected = tab == MainTab.SETTINGS,
                            onClick = { tab = MainTab.SETTINGS },
                            icon = { Icon(Icons.Filled.Settings, contentDescription = "Settings") },
                            label = { Text("Settings") },
                        )
                    }
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            if (showPlayer) {
                PlayerScreen(
                    settings = settings,
                    onClose = { showPlayer = false },
                )
            } else {
                when (tab) {
                    MainTab.DOWNLOAD -> DownloadScreen(
                        settings = settings,
                        onUpdateSettings = onUpdateSettings,
                        sharedUrl = sharedUrl,
                        onConsumeSharedUrl = onConsumeSharedUrl,
                        onOpenPlayer = { showPlayer = true },
                    )
                    MainTab.LIBRARY -> LibraryScreen(
                        settings = settings,
                        onGoDownload = { tab = MainTab.DOWNLOAD },
                        onOpenPlayer = { showPlayer = true },
                    )
                    MainTab.SETTINGS -> SettingsScreen(
                        settings = settings,
                        onUpdateSettings = onUpdateSettings,
                    )
                }
            }
        }
    }
}
