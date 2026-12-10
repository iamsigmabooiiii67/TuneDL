package com.sigma.tunedl

import android.app.Application
import com.sigma.tunedl.core.Engine
import com.sigma.tunedl.core.EngineState
import com.sigma.tunedl.core.PlayerRepo
import com.sigma.tunedl.core.SettingsRepo
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class TuneDLApp : Application() {

    val settingsRepo: SettingsRepo by lazy { SettingsRepo(this) }

    override fun onCreate() {
        super.onCreate()
        PlayerRepo.init(this)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                YoutubeDL.getInstance().init(this@TuneDLApp)
                runCatching { FFmpeg.getInstance().init(this@TuneDLApp) }
                Engine.ytDlpVersion = runCatching {
                    YoutubeDL.getInstance().versionName(this@TuneDLApp)
                }.getOrNull() ?: "?"
                Engine.state.value = EngineState.READY
            } catch (e: Exception) {
                Engine.errorMessage = e.message ?: e.javaClass.simpleName
                Engine.state.value = EngineState.ERROR
            }
        }
    }
}
