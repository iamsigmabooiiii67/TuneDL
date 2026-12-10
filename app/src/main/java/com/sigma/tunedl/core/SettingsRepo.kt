package com.sigma.tunedl.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class SettingsRepo(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        save(next)
    }

    private fun load(): AppSettings {
        val audio = runCatching {
            AudioPreset.valueOf(prefs.getString("audio_preset", AudioPreset.OPUS_BEST.name)!!)
        }.getOrDefault(AudioPreset.OPUS_BEST)
        val video = runCatching {
            VideoPreset.valueOf(prefs.getString("video_preset", VideoPreset.MP4_BEST.name)!!)
        }.getOrDefault(VideoPreset.MP4_BEST)
        val root = runCatching {
            SaveRoot.valueOf(prefs.getString("save_root", SaveRoot.MUSIC.name)!!)
        }.getOrDefault(SaveRoot.MUSIC)
        return AppSettings(
            defaultVideo = prefs.getBoolean("default_video", false),
            defaultAudioPreset = audio,
            defaultVideoPreset = video,
            embedMetadata = prefs.getBoolean("embed_metadata", true),
            embedThumbnail = prefs.getBoolean("embed_thumbnail", true),
            sponsorBlock = prefs.getBoolean("sponsorblock", false),
            downloadPlaylist = prefs.getBoolean("playlist", false),
            saveRoot = root,
            customTreeUri = prefs.getString("custom_tree_uri", null),
            folderName = prefs.getString("folder_name", "TuneDL") ?: "TuneDL",
            saveLyrics = prefs.getBoolean("save_lyrics", false),
            autoLyricsInPlayer = prefs.getBoolean("auto_lyrics_player", true),
            autoUpdateYtDlp = prefs.getBoolean("auto_update_ytdlp", true),
            useCookies = prefs.getBoolean("use_cookies", true),
            autoUpdateApp = prefs.getBoolean("auto_update_app", true),
        )
    }

    private fun save(s: AppSettings) {
        prefs.edit()
            .putBoolean("default_video", s.defaultVideo)
            .putString("audio_preset", s.defaultAudioPreset.name)
            .putString("video_preset", s.defaultVideoPreset.name)
            .putBoolean("embed_metadata", s.embedMetadata)
            .putBoolean("embed_thumbnail", s.embedThumbnail)
            .putBoolean("sponsorblock", s.sponsorBlock)
            .putBoolean("playlist", s.downloadPlaylist)
            .putString("save_root", s.saveRoot.name)
            .putString("custom_tree_uri", s.customTreeUri)
            .putString("folder_name", sanitizeFolderName(s.folderName))
            .putBoolean("save_lyrics", s.saveLyrics)
            .putBoolean("auto_lyrics_player", s.autoLyricsInPlayer)
            .putBoolean("auto_update_ytdlp", s.autoUpdateYtDlp)
            .putBoolean("use_cookies", s.useCookies)
            .putBoolean("auto_update_app", s.autoUpdateApp)
            .apply()
    }
}
