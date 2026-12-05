package com.qurantajweed.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

enum class UpdatePhase { IDLE, AVAILABLE, DOWNLOADING, READY, FAILED }

data class UpdateState(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val version: String? = null,
    val progress: Float = 0f
)

/**
 * In-app update from the project's GitHub releases: finds the latest release, downloads the APK that fits the device
 * with a progress value, and hands it to the system installer (Android verifies it is signed by the same key).
 */
object AppUpdater {
    private const val TAG = "AppUpdater"
    private const val REPO = "ksa402/Quran-Tajweed-Android"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private var downloadJob: Job? = null
    private var checked = false

    private fun parse(v: String): List<Int>? {
        val m = Regex("^v?(\\d+(?:\\.\\d+)*)$").matchEntire(v.trim()) ?: return null
        return m.groupValues[1].split('.').map { it.toInt() }
    }

    private fun isNewer(latest: String, current: String): Boolean {
        val a = parse(latest) ?: return false
        val b = parse(current) ?: return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun apkName(tag: String): String {
        val abi = Build.SUPPORTED_ABIS.firstOrNull { it == "arm64-v8a" || it == "armeabi-v7a" } ?: "arm64-v8a"
        return "Quran-Tajweed-$tag-$abi.apk"
    }

    private fun updatesDir(ctx: Context) = File(ctx.cacheDir, "updates")

    /** Looks for a newer release (once per app launch). The "latest" page redirects to the newest tag, no API limits. */
    fun check(ctx: Context) {
        if (!BuildConfig.IN_APP_UPDATE || checked) return
        checked = true
        val app = ctx.applicationContext
        scope.launch {
            try {
                val c = URL("https://github.com/$REPO/releases/latest").openConnection() as HttpURLConnection
                c.instanceFollowRedirects = false
                c.connectTimeout = 10_000; c.readTimeout = 10_000
                val tag = c.getHeaderField("Location")?.substringAfterLast("/tag/")?.trim().orEmpty()
                c.disconnect()
                if (tag.isNotEmpty() && isNewer(tag, BuildConfig.VERSION_NAME)) {
                    val ready = File(updatesDir(app), apkName(tag))
                    _state.value = if (ready.exists() && ready.length() > 10_000_000L) UpdateState(UpdatePhase.READY, tag, 1f)
                    else UpdateState(UpdatePhase.AVAILABLE, tag)
                } else {
                    updatesDir(app).deleteRecursively() // up to date: drop any old downloaded file
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Update check failed", t)
            }
        }
    }

    fun download(ctx: Context) {
        val tag = _state.value.version ?: return
        if (downloadJob?.isActive == true) return
        val app = ctx.applicationContext
        downloadJob = scope.launch {
            _state.update { UpdateState(UpdatePhase.DOWNLOADING, tag, 0f) }
            val dir = updatesDir(app).apply { mkdirs() }
            val target = File(dir, apkName(tag))
            val part = File(dir, target.name + ".part")
            try {
                val c = URL("https://github.com/$REPO/releases/download/$tag/${apkName(tag)}").openConnection() as HttpURLConnection
                c.connectTimeout = 15_000; c.readTimeout = 20_000
                if (c.responseCode !in 200..299) throw IllegalStateException("HTTP ${c.responseCode}")
                val total = c.contentLengthLong
                c.inputStream.use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var lastPct = -1
                        while (isActive) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                if (pct != lastPct) { lastPct = pct; _state.update { it.copy(progress = pct / 100f) } }
                            }
                        }
                    }
                }
                if (!isActive) { part.delete(); return@launch }
                if (part.length() < 10_000_000L) throw IllegalStateException("too small")
                val info = app.packageManager.getPackageArchiveInfo(part.absolutePath, 0)
                if (info == null || info.packageName != app.packageName) throw IllegalStateException("not this app")
                target.delete()
                if (!part.renameTo(target)) throw IllegalStateException("rename")
                _state.value = UpdateState(UpdatePhase.READY, tag, 1f)
            } catch (t: Throwable) {
                Log.w(TAG, "Update download failed", t)
                part.delete()
                _state.value = UpdateState(UpdatePhase.FAILED, tag, 0f)
            }
        }
    }

    /** Opens the system installer for the downloaded file (first asks for the "install unknown apps" permission). */
    fun install(ctx: Context) {
        val tag = _state.value.version ?: return
        val file = File(updatesDir(ctx), apkName(tag))
        if (!file.exists()) { _state.value = UpdateState(UpdatePhase.AVAILABLE, tag); return }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                return
            }
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Install launch failed", t)
            _state.update { it.copy(phase = UpdatePhase.FAILED) }
        }
    }

    /** After a failure: back to the download step. */
    fun retry() { _state.update { it.copy(phase = UpdatePhase.AVAILABLE, progress = 0f) } }
}
