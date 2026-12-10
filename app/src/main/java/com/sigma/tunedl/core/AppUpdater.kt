package com.sigma.tunedl.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant

data class ReleaseInfo(
    val tagName: String,
    val name: String,
    val body: String,
    val publishedAtMs: Long,
    val versionCode: Int?,
    val apkUrl: String,
    val apkName: String,
    val sizeBytes: Long,
)

object AppUpdateParser {

    fun parseRelease(json: String, supportedAbis: List<String>): ReleaseInfo? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val assets = root.optJSONArray("assets") ?: return null
        var chosen: JSONObject? = null
        // Prefer an exact ABI match (in device preference order), then universal.
        for (abi in supportedAbis) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name")
                if (name.contains(abi) && name.endsWith(".apk")) {
                    chosen = asset
                    break
                }
            }
            if (chosen != null) break
        }
        if (chosen == null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name")
                if (name.contains("universal") && name.endsWith(".apk")) {
                    chosen = asset
                    break
                }
            }
        }
        if (chosen == null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name")
                if (name.endsWith(".apk")) {
                    chosen = asset
                    break
                }
            }
        }
        val asset = chosen ?: return null
        val name = root.optString("name")
        val body = root.optString("body")
        val versionCode = Regex("""versionCode:\s*(\d+)""").find(body)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("""build\s+(\d+)""").find(name)?.groupValues?.get(1)?.toIntOrNull()
        val publishedAtMs = runCatching {
            Instant.parse(root.optString("published_at")).toEpochMilli()
        }.getOrDefault(0L)
        return ReleaseInfo(
            tagName = root.optString("tag_name"),
            name = name,
            body = body,
            publishedAtMs = publishedAtMs,
            versionCode = versionCode,
            apkUrl = asset.optString("browser_download_url"),
            apkName = asset.optString("name"),
            sizeBytes = asset.optLong("size"),
        )
    }

    fun isNewer(info: ReleaseInfo, installedVersionCode: Int, lastUpdateTimeMs: Long): Boolean =
        if (info.versionCode != null) {
            info.versionCode > installedVersionCode
        } else {
            info.publishedAtMs > lastUpdateTimeMs
        }
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val info: ReleaseInfo) : UpdateState
    data class Downloading(val info: ReleaseInfo, val progress: Int) : UpdateState
    data class Ready(val info: ReleaseInfo, val file: File) : UpdateState
    data class Error(val message: String) : UpdateState
}

object AppUpdater {

    const val REPO = "iamsigmabooiiii67/TuneDL"
    private const val LATEST_URL = "https://api.github.com/repos/$REPO/releases/tags/latest"
    private const val CHANNEL_ID = "app_updates"
    private const val NOTIF_ID = 2002

    val state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun installedVersionCode(context: Context): Int = runCatching {
        packageInfo(context).versionCode
    }.getOrDefault(1)

    fun installedVersionName(context: Context): String =
        runCatching { packageInfo(context).versionName }.getOrNull() ?: "?"

    private fun packageInfo(context: Context) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(0L),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }

    fun checkAsync(context: Context, downloadIfAvailable: Boolean) {
        scope.launch { check(context.applicationContext, downloadIfAvailable) }
    }

    suspend fun check(context: Context, downloadIfAvailable: Boolean) {
        withContext(Dispatchers.IO) {
            try {
                state.value = UpdateState.Checking
                val info = fetchLatest() ?: run {
                    state.value = UpdateState.Error("No release APK found for this device")
                    return@withContext
                }
                val installedCode = installedVersionCode(context)
                val lastUpdate = runCatching { packageInfo(context).lastUpdateTime }.getOrDefault(0L)
                if (!AppUpdateParser.isNewer(info, installedCode, lastUpdate)) {
                    state.value = UpdateState.UpToDate
                    return@withContext
                }
                state.value = UpdateState.Available(info)
                if (downloadIfAvailable) {
                    download(context, info)
                }
            } catch (e: Exception) {
                state.value = UpdateState.Error(e.message?.take(200) ?: "Update check failed")
            }
        }
    }

    suspend fun download(context: Context, info: ReleaseInfo) {
        withContext(Dispatchers.IO) {
            try {
                val file = updateApkFile(context)
                file.parentFile?.mkdirs()
                if (file.exists()) file.delete()
                val conn = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "TuneDL-Updater")
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                val total = conn.contentLengthLong.takeIf { it > 0 } ?: info.sizeBytes
                var downloaded = 0L
                conn.inputStream.use { input ->
                    file.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            downloaded += read
                            if (total > 0 && downloaded % (256 * 1024) < 64 * 1024) {
                                val pct = (downloaded * 100 / total).toInt().coerceIn(0, 100)
                                state.value = UpdateState.Downloading(info, pct)
                            }
                        }
                    }
                }
                conn.disconnect()
                state.value = UpdateState.Ready(info, file)
                notifyReady(context, info, file)
            } catch (e: Exception) {
                state.value = UpdateState.Error(e.message?.take(200) ?: "Update download failed")
            }
        }
    }

    fun updateApkFile(context: Context): File =
        File(File(context.cacheDir, "updates").apply { mkdirs() }, "tunedl-update.apk")

    fun canInstallPackages(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()

    fun installIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun install(context: Context, file: File) {
        if (!canInstallPackages(context)) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            return
        }
        context.startActivity(installIntent(context, file))
    }

    private fun fetchLatest(): ReleaseInfo? {
        val conn = (URL(LATEST_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", "TuneDL-Updater")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            AppUpdateParser.parseRelease(body, Build.SUPPORTED_ABIS.toList())
        } finally {
            conn.disconnect()
        }
    }

    private fun notifyReady(context: Context, info: ReleaseInfo, file: File) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "App updates", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val pending = PendingIntent.getActivity(
            context,
            77,
            installIntent(context, file),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = info.versionCode?.let { "Build $it is ready to install" }
            ?: "A new build is ready to install"
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("TuneDL update ready")
            .setContentText(text)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(NOTIF_ID, notification) }
    }
}
