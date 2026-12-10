package com.sigma.tunedl

import android.app.Application
import com.sigma.tunedl.core.AppUpdater
import com.sigma.tunedl.core.Downloader
import com.sigma.tunedl.core.Engine
import com.sigma.tunedl.core.EngineState
import com.sigma.tunedl.core.PlayerRepo
import com.sigma.tunedl.core.SettingsRepo
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

class TuneDLApp : Application() {

    val settingsRepo: SettingsRepo by lazy { SettingsRepo(this) }

    override fun onCreate() {
        super.onCreate()
        PlayerRepo.init(this)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            delay(6_000)
            if (settingsRepo.settings.value.autoUpdateApp) {
                runCatching { AppUpdater.check(applicationContext, downloadIfAvailable = true) }
            }
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                YoutubeDL.getInstance().init(this@TuneDLApp)
                runCatching { FFmpeg.getInstance().init(this@TuneDLApp) }
                val cookiesFile = File(filesDir, "cookies.txt")
                if (settingsRepo.settings.value.useCookies &&
                    cookiesFile.exists() && cookiesFile.length() > 0
                ) {
                    Downloader.cookiesPath = cookiesFile.absolutePath
                }
                Engine.ytDlpVersion = Downloader.readVersion(this@TuneDLApp)
                Engine.state.value = EngineState.READY
                // Stale yt-dlp is the usual cause of sudden 403s. Refresh it in
                // the background at most twice a day when the toggle is on.
                if (settingsRepo.settings.value.autoUpdateYtDlp) {
                    delay(10_000)
                    val enginePrefs = getSharedPreferences("engine", MODE_PRIVATE)
                    val lastCheck = enginePrefs.getLong("last_ytdlp_update_check", 0L)
                    val now = System.currentTimeMillis()
                    if (now - lastCheck > 12 * 3600 * 1000L) {
                        enginePrefs.edit().putLong("last_ytdlp_update_check", now).apply()
                        runCatching {
                            YoutubeDL.getInstance().updateYoutubeDL(this@TuneDLApp)
                            Engine.ytDlpVersion = Downloader.readVersion(this@TuneDLApp)
                        }
                    }
                }
            } catch (e: Exception) {
                Engine.errorMessage = e.message ?: e.javaClass.simpleName
                Engine.state.value = EngineState.ERROR
            }
        }
    }
}
