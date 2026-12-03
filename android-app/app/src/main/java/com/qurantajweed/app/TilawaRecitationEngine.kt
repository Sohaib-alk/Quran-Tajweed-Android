package com.qurantajweed.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlin.math.sqrt

data class TilawaWordPosition(
    val surah: Int,
    val ayah: Int,
    val word: Int,
    val confidence: Float = 1f,
    val timestampMs: Long = System.currentTimeMillis()
) {
    val wordKey: String get() = "$surah:$ayah:$word"
}

data class TilawaMistake(
    val id: String,
    val errorClass: String, // wrong_word, omitted_word, added_word, skipped_passage
    val surah: Int,
    val ayah: Int,
    val word: Int,
    val endAyah: Int = ayah,
    val endWord: Int = word,
    val isConfirmed: Boolean = true,
    val timestampMs: Long = System.currentTimeMillis()
) {
    val wordKey: String get() = "$surah:$ayah:$word"
    val isSkip: Boolean get() = errorClass == "omitted_word" || errorClass == "skipped_passage"
}

data class TilawaUiState(
    val isModelDownloaded: Boolean = false,
    val isDownloadingModel: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadError: String? = null,
    val isInitializing: Boolean = false,
    val isListening: Boolean = false,
    val isFreeMode: Boolean = false,
    val trackingState: String = "idle", // idle, acquiring, locked, ambiguous, lost
    val micLevel: Float = 0f,
    val activeWord: TilawaWordPosition? = null,
    val lastHoldOrLossMs: Long = 0L,
    val mistakes: List<TilawaMistake> = emptyList(),
    val latestAlert: TilawaMistake? = null,
    val engineError: String? = null
)

class TilawaRecitationEngine(private val appContext: Context) {

    companion object {
        private const val TAG = "TilawaEngine"
        const val FULL_MODEL_URL = "https://tilawa.dev/v2/models/tilawa-v2-full-c16-l128-int8/1/model.onnx"
        const val FULL_MODEL_FILENAME = "tilawa-v2-full-c16-l128-int8-v1.onnx"
        const val FULL_MODEL_BYTES = 67_805_289L
        const val FULL_MODEL_SHA256 = "755f72bd74d7a1867823ad1a5849c04439454a0fbf571713a49168a01c157f8a"
        private const val HOST_ORIGIN = "https://appassets.androidplatform.net"
        private const val SAMPLE_RATE = 16000
        private const val CHUNK_SAMPLES = 2560 // 160 ms at 16 kHz for faster real-time tracking & mistake detection
        private const val RING_SECONDS = 180
        /** The tracker locks on a word a little after it was said: the ayah audio starts this much earlier. */
        private const val AYAH_LEAD_SAMPLES = (2.5 * SAMPLE_RATE).toInt()
        const val LAHN_CLASS = "mispronounced"
        /** A pause checks the words read so far once at least this many new ones were read. */
        private const val PARTIAL_MIN_WORDS = 3
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(TilawaUiState(isModelDownloaded = getModelFile().exists()))
    val state: StateFlow<TilawaUiState> = _state.asStateFlow()

    private var downloadJob: Job? = null
    private var recordingJob: Job? = null

    private var ortEnv: OrtEnvironment? = null
    private var ortSession: OrtSession? = null
    private val ortLock = Any()
    private val cachedStateTensors = HashMap<String, OnnxTensor>()
    private var cachedRefText: String? = null

    // --- Clear-mistake (lahn) check of each finished ayah ---------------------------------------------------------
    /** The last [RING_SECONDS] of microphone audio, and how many samples were captured in total. */
    private val ring = ShortArray(RING_SECONDS * SAMPLE_RATE)
    private var ringTotal = 0L
    private val ringLock = Any()
    private val lahnChecker = LahnChecker(appContext)
    /** One background thread at low priority: the check must never slow down live tracking. */
    private val lahnDispatcher = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "lahn-check")
    }.asCoroutineDispatcher()
    /** The ayah being recited: where its audio starts and which words the tracker followed in it. */
    private class AyahRun(val surah: Int, val ayah: Int, val startSample: Long, var firstWord: Int, var lastWord: Int) {
        /** Words up to here were already checked at a pause. */
        var checkedTo = 0
    }
    private var currentRun: AyahRun? = null
    private val runLock = Any()

    private var webView: WebView? = null
    private var hostContainer: ViewGroup? = null
    @Volatile
    private var hostReady = false
    private var pendingStartAction: (() -> Unit)? = null

    fun attachHostContainer(container: ViewGroup) {
        hostContainer = container
        mainHandler.post {
            val wv = webView
            if (wv != null && wv.parent == null) {
                container.addView(wv, ViewGroup.LayoutParams(1, 1))
            }
        }
    }

    fun getModelFile(): File {
        val dir = File(appContext.filesDir, "tilawa")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, FULL_MODEL_FILENAME)
    }

    fun isModelReady(): Boolean = getModelFile().let { it.exists() && it.length() > 10_000_000L }

    fun refreshModelStatus() {
        _state.update { it.copy(isModelDownloaded = isModelReady()) }
    }

    fun downloadFullModel(onComplete: ((Boolean) -> Unit)? = null) {
        if (_state.value.isDownloadingModel) return
        if (isModelReady()) {
            _state.update { it.copy(isModelDownloaded = true, downloadProgress = 1f, downloadError = null) }
            onComplete?.invoke(true)
            return
        }

        downloadJob?.cancel()
        downloadJob = scope.launch {
            _state.update {
                it.copy(isDownloadingModel = true, downloadProgress = 0f, downloadError = null)
            }
            val target = getModelFile()
            val partFile = File(target.parentFile, "$FULL_MODEL_FILENAME.part")
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(FULL_MODEL_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "QuranTajweedAndroid/2.0")
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("HTTP $code")
                }
                val totalBytes = conn.contentLengthLong.takeIf { it > 0L } ?: FULL_MODEL_BYTES
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L

                conn.inputStream.use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (isActive) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read
                            val fraction = (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            _state.update { it.copy(downloadProgress = fraction) }
                        }
                    }
                }

                if (!isActive) {
                    partFile.delete()
                    _state.update { it.copy(isDownloadingModel = false, downloadProgress = 0f) }
                    mainHandler.post { onComplete?.invoke(false) }
                    return@launch
                }

                val sha256Hex = digest.digest().joinToString("") { "%02x".format(it) }
                if (!sha256Hex.equals(FULL_MODEL_SHA256, ignoreCase = true)) {
                    partFile.delete()
                    throw IllegalStateException("SHA-256 checksum mismatch")
                }

                if (target.exists()) target.delete()
                if (!partFile.renameTo(target)) {
                    partFile.copyTo(target, overwrite = true)
                    partFile.delete()
                }

                _state.update {
                    it.copy(
                        isModelDownloaded = true,
                        isDownloadingModel = false,
                        downloadProgress = 1f,
                        downloadError = null
                    )
                }
                mainHandler.post { onComplete?.invoke(true) }
            } catch (e: Exception) {
                Log.e(TAG, "Model download failed", e)
                partFile.delete()
                val isNoNet = e is UnknownHostException ||
                    e is ConnectException ||
                    e is NoRouteToHostException ||
                    e is SocketTimeoutException ||
                    e is SocketException
                val errKey = if (isNoNet) "NO_INTERNET" else (e.message ?: "DOWNLOAD_FAILED")
                _state.update {
                    it.copy(
                        isDownloadingModel = false,
                        downloadProgress = 0f,
                        downloadError = errKey
                    )
                }
                mainHandler.post { onComplete?.invoke(false) }
            } finally {
                conn?.disconnect()
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        _state.update { it.copy(isDownloadingModel = false, downloadProgress = 0f) }
    }

    fun deleteModel() {
        stopListening()
        synchronized(ortLock) {
            try { ortSession?.close() } catch (_: Exception) {}
            ortSession = null
        }
        getModelFile().delete()
        _state.update {
            it.copy(isModelDownloaded = false, downloadProgress = 0f, downloadError = null)
        }
    }

    fun dismissLatestAlert() {
        _state.update { it.copy(latestAlert = null) }
    }

    fun clearMistakes() {
        _state.update { it.copy(mistakes = emptyList(), latestAlert = null) }
    }

    fun startListening(surahId: Int, fromAyah: Int, toAyah: Int) {
        if (!isModelReady()) {
            _state.update { it.copy(engineError = "Model not downloaded") }
            return
        }
        stopListening()

        _state.update {
            it.copy(
                isInitializing = true,
                isListening = false,
                isFreeMode = false,
                trackingState = "acquiring",
                activeWord = null,
                engineError = null,
                latestAlert = null
            )
        }

        scope.launch {
            try {
                ensureOrtSessionLoaded()
                mainHandler.post {
                    ensureWebViewAndRun {
                        val js = "window.TilawaHost.startSurah($surahId, $fromAyah, $toAyah, true)"
                        webView?.evaluateJavascript(js, null)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize Tilawa engine", e)
                _state.update {
                    it.copy(
                        isInitializing = false,
                        isListening = false,
                        isFreeMode = false,
                        trackingState = "idle",
                        engineError = e.message ?: "Init failed"
                    )
                }
            }
        }
    }

    fun startFreeListening() {
        if (!isModelReady()) {
            _state.update { it.copy(engineError = "Model not downloaded") }
            return
        }
        stopListening()

        _state.update {
            it.copy(
                isInitializing = true,
                isListening = false,
                isFreeMode = true,
                trackingState = "acquiring",
                activeWord = null,
                mistakes = emptyList(),
                engineError = null,
                latestAlert = null
            )
        }

        scope.launch {
            try {
                ensureOrtSessionLoaded()
                mainHandler.post {
                    ensureWebViewAndRun {
                        webView?.evaluateJavascript("window.TilawaHost.startFree()", null)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize Tilawa free recitation", e)
                _state.update {
                    it.copy(
                        isInitializing = false,
                        isListening = false,
                        isFreeMode = false,
                        trackingState = "idle",
                        engineError = e.message ?: "Init failed"
                    )
                }
            }
        }
    }

    fun stopListening() {
        finishAyahRun(null)
        recordingJob?.cancel()
        recordingJob = null
        pendingStartAction = null
        mainHandler.post {
            if (hostReady) {
                webView?.evaluateJavascript("window.TilawaHost && window.TilawaHost.stopSession()", null)
            }
        }
        _state.update {
            it.copy(
                isInitializing = false,
                isListening = false,
                isFreeMode = false,
                trackingState = "idle",
                micLevel = 0f
            )
        }
    }

    fun destroy() {
        stopListening()
        downloadJob?.cancel()
        mainHandler.post {
            try {
                webView?.destroy()
            } catch (_: Exception) {}
            webView = null
            hostReady = false
        }
        clearNativeStateTensors()
        synchronized(ortLock) {
            try { ortSession?.close() } catch (_: Exception) {}
            ortSession = null
        }
        scope.launch(lahnDispatcher) { lahnChecker.close() }.invokeOnCompletion { lahnDispatcher.close(); scope.cancel() }
    }

    private fun ensureOrtSessionLoaded() {
        synchronized(ortLock) {
            if (ortSession != null) return
            val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
            val opts = OrtSession.SessionOptions().apply {
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
            }
            ortSession = env.createSession(getModelFile().absolutePath, opts)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureWebViewAndRun(action: () -> Unit) {
        if (webView != null && hostReady) {
            action()
            return
        }
        pendingStartAction = action
        if (webView != null) return

        val wv = WebView(hostContainer?.context ?: appContext)
        wv.alpha = 0f
        wv.isFocusable = false
        wv.isFocusableInTouchMode = false
        wv.setWillNotDraw(true)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.allowFileAccess = false
        wv.addJavascriptInterface(JsBridge(), "AndroidTilawa")
        wv.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                consoleMessage?.let {
                    if (it.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                        Log.e(TAG, "JS Error: ${it.message()}")
                    }
                }
                return true
            }
        }
        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val url = request?.url?.toString() ?: return null
                if (!url.startsWith("$HOST_ORIGIN/tilawa/")) return null
                val path = url.removePrefix("$HOST_ORIGIN/tilawa/")
                val headers = mapOf("Access-Control-Allow-Origin" to "*")
                return try {
                    when (path) {
                        "host.html" -> WebResourceResponse(
                            "text/html",
                            "utf-8",
                            200,
                            "OK",
                            headers,
                            appContext.assets.open("tilawa/host.html")
                        )
                        "tilawa-engine.js" -> WebResourceResponse(
                            "application/javascript",
                            "utf-8",
                            200,
                            "OK",
                            headers,
                            appContext.assets.open("tilawa/tilawa-engine.js")
                        )
                        "ref-v3.json" -> WebResourceResponse(
                            "application/json",
                            "utf-8",
                            200,
                            "OK",
                            headers,
                            GZIPInputStream(appContext.assets.open("tilawa/ref-v3.bin"))
                        )
                        else -> WebResourceResponse("text/plain", "utf-8", 404, "Not Found", headers, ByteArrayInputStream(ByteArray(0)))
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Asset load error for $path", e)
                    null
                }
            }
        }
        webView = wv
        hostContainer?.let { container ->
            if (wv.parent == null) {
                container.addView(wv, ViewGroup.LayoutParams(1, 1))
            }
        }
        wv.loadUrl("$HOST_ORIGIN/tilawa/host.html")
    }

    @SuppressLint("MissingPermission")
    private fun startAudioCapture() {
        recordingJob?.cancel()
        recordingJob = scope.launch {
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                _state.update {
                    it.copy(isInitializing = false, isListening = false, engineError = "Microphone unavailable")
                }
                return@launch
            }
            val bufBytes = maxOf(minBuf * 2, CHUNK_SAMPLES * 2 * 2)
            val recorder = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufBytes
                )
            } catch (e: Exception) {
                _state.update {
                    it.copy(isInitializing = false, isListening = false, engineError = e.message)
                }
                return@launch
            }

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                _state.update {
                    it.copy(isInitializing = false, isListening = false, engineError = "AudioRecord init failed")
                }
                return@launch
            }

            try {
                recorder.startRecording()
                _state.update { it.copy(isInitializing = false, isListening = true, engineError = null) }

                val shortBuf = ShortArray(CHUNK_SAMPLES)
                val byteBuf = ByteArray(CHUNK_SAMPLES * 2)

                while (isActive) {
                    var offset = 0
                    while (offset < CHUNK_SAMPLES && isActive) {
                        val read = recorder.read(shortBuf, offset, CHUNK_SAMPLES - offset)
                        if (read <= 0) break
                        offset += read
                    }
                    if (!isActive || offset <= 0) break

                    // Compute normalized mic RMS level + little-endian PCM16 bytes
                    var sumSq = 0.0
                    for (i in 0 until offset) {
                        val s = shortBuf[i].toInt()
                        sumSq += (s * s).toDouble()
                        byteBuf[i * 2] = (s and 0xFF).toByte()
                        byteBuf[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
                    }
                    appendToRing(shortBuf, offset)
                    val rms = sqrt(sumSq / offset) / 32768.0
                    val level = (rms * 5.0).toFloat().coerceIn(0f, 1f)
                    _state.update { it.copy(micLevel = level) }

                    val b64 = Base64.encodeToString(byteBuf, 0, offset * 2, Base64.NO_WRAP)
                    mainHandler.post {
                        if (hostReady && _state.value.isListening) {
                            webView?.evaluateJavascript("window.TilawaHost.pushPcm16Base64('$b64', $SAMPLE_RATE)", null)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Audio capture error", e)
            } finally {
                try { recorder.stop() } catch (_: Exception) {}
                try { recorder.release() } catch (_: Exception) {}
            }
        }
    }

    private fun appendToRing(samples: ShortArray, count: Int) {
        synchronized(ringLock) {
            for (i in 0 until count) {
                ring[((ringTotal + i) % ring.size).toInt()] = samples[i]
            }
            ringTotal += count
        }
    }

    /** Audio samples [from, to) as floats, or null when they are no longer (or not yet) in the ring. */
    private fun ringSlice(from: Long, to: Long): FloatArray? {
        synchronized(ringLock) {
            val start = maxOf(from, 0L)
            val end = minOf(to, ringTotal)
            if (end <= start || ringTotal - start > ring.size) return null
            return FloatArray((end - start).toInt()) { ring[((start + it) % ring.size).toInt()] / 32768f }
        }
    }

    private fun nowSample(): Long = synchronized(ringLock) { ringTotal }

    /**
     * The tracker is (locked) on [pos]. When it leaves an ayah for another, that ayah is checked for clear mistakes;
     * when the reciter pauses ([hold]) in a long ayah, the words read so far are checked already.
     */
    private fun onLockedWord(pos: TilawaWordPosition, hold: Boolean) {
        var partial: AyahRun? = null
        var partialTo = 0
        synchronized(runLock) {
            val run = currentRun
            if (run != null && run.surah == pos.surah && run.ayah == pos.ayah) {
                run.firstWord = minOf(run.firstWord, pos.word)
                run.lastWord = maxOf(run.lastWord, pos.word)
                // The word at the pause itself waits for the end of the ayah (a stop changes how it ends).
                val to = run.lastWord - 1
                if (hold && to - maxOf(run.firstWord, run.checkedTo) >= PARTIAL_MIN_WORDS) {
                    run.checkedTo = to
                    partial = run
                    partialTo = to
                }
                if (partial == null) return
            }
        }
        val p = partial
        if (p != null) launchCheck(p, nowSample(), partialTo, final = false) else finishAyahRun(pos)
    }

    /** Check the ayah being recited (if any) and, when [next] is given, start following that one. */
    private fun finishAyahRun(next: TilawaWordPosition?) {
        val now = nowSample()
        val done: AyahRun?
        synchronized(runLock) {
            done = currentRun
            currentRun = next?.let { AyahRun(it.surah, it.ayah, now - AYAH_LEAD_SAMPLES, it.word, it.word) }
        }
        if (done == null || done.lastWord <= done.firstWord) return
        launchCheck(done, now, done.lastWord, final = true)
    }

    /**
     * Check words [run].firstWord..[toWord] in the audio up to [endSample]. A final check (the ayah is done) replaces
     * every mark it had: a corrected word loses its mark. A check at a pause only adds marks.
     */
    private fun launchCheck(run: AyahRun, endSample: Long, toWord: Int, final: Boolean) {
        val audio = ringSlice(run.startSample, endSample) ?: return
        scope.launch(lahnDispatcher) {
            val found = try {
                lahnChecker.check(run.surah, run.ayah, audio, run.firstWord, toWord)
            } catch (t: Throwable) {
                Log.e(TAG, "Lahn check failed for ${run.surah}:${run.ayah}", t)
                null
            } ?: return@launch
            val prefix = "lahn:${run.surah}:${run.ayah}:"
            _state.update { current ->
                val kept = if (final) current.mistakes.filterNot { it.id.startsWith(prefix) } else current.mistakes
                val taken = kept.map { it.wordKey }.toHashSet()
                val added = found.keys.sorted()
                    .filter { "${run.surah}:${run.ayah}:$it" !in taken }
                    .map { w -> TilawaMistake(id = "$prefix$w", errorClass = LAHN_CLASS, surah = run.surah, ayah = run.ayah, word = w) }
                current.copy(mistakes = kept + added, latestAlert = added.firstOrNull() ?: current.latestAlert)
            }
        }
    }

    private fun clearNativeStateTensors() {
        synchronized(ortLock) {
            for (t in cachedStateTensors.values) {
                try { t.close() } catch (_: Exception) {}
            }
            cachedStateTensors.clear()
        }
    }

    private inner class JsBridge {
        @JavascriptInterface
        fun getRefChunkCount(): Int {
            return try {
                val text = cachedRefText ?: GZIPInputStream(appContext.assets.open("tilawa/ref-v3.bin"))
                    .bufferedReader(Charsets.UTF_8)
                    .use { it.readText() }
                    .also { cachedRefText = it }
                val chunkSize = 256 * 1024
                (text.length + chunkSize - 1) / chunkSize
            } catch (e: Exception) {
                Log.e(TAG, "Failed to open ref-v3.bin", e)
                0
            }
        }

        @JavascriptInterface
        fun getRefChunk(index: Int): String {
            val text = cachedRefText ?: return ""
            val chunkSize = 256 * 1024
            val start = index * chunkSize
            if (start >= text.length) return ""
            val end = minOf(start + chunkSize, text.length)
            val chunk = text.substring(start, end)
            if (end >= text.length) {
                cachedRefText = null
            }
            return chunk
        }

        @JavascriptInterface
        fun resetInferenceStates(stateSpecsJson: String): String {
            return synchronized(ortLock) {
                try {
                    val env = ortEnv ?: return@synchronized JSONObject().put("error", "ONNX env not ready").toString()
                    clearNativeStateTensors()
                    val specs = JSONArray(stateSpecsJson)
                    for (i in 0 until specs.length()) {
                        val s = specs.getJSONObject(i)
                        val name = s.getString("name")
                        val dtype = s.getString("dtype")
                        val shapeArr = s.getJSONArray("shape")
                        val dims = LongArray(shapeArr.length()) { idx -> shapeArr.getLong(idx) }
                        var count = 1L
                        for (d in dims) count *= d
                        val byteSize = (count * if (dtype == "int64") 8L else 4L).toInt()
                        val bb = ByteBuffer.allocateDirect(byteSize).order(ByteOrder.LITTLE_ENDIAN)
                        val tensor = if (dtype == "int64") {
                            OnnxTensor.createTensor(env, bb.asLongBuffer(), dims)
                        } else {
                            OnnxTensor.createTensor(env, bb.asFloatBuffer(), dims)
                        }
                        cachedStateTensors[name] = tensor
                    }
                    JSONObject().put("ok", true).toString()
                } catch (e: Exception) {
                    Log.e(TAG, "resetInferenceStates failed", e)
                    JSONObject().put("error", e.message ?: "State init failed").toString()
                }
            }
        }

        @JavascriptInterface
        fun onHostReady() {
            hostReady = true
            mainHandler.post {
                val action = pendingStartAction
                pendingStartAction = null
                action?.invoke()
            }
        }

        @JavascriptInterface
        fun onSessionReady() {
            mainHandler.post {
                if (_state.value.isInitializing || !_state.value.isListening) {
                    startAudioCapture()
                }
            }
        }

        @JavascriptInterface
        fun onHostError(message: String) {
            Log.e(TAG, "Tilawa host error: $message")
            _state.update {
                it.copy(isInitializing = false, isListening = false, engineError = message)
            }
        }

        @JavascriptInterface
        fun runStep(xB64: String, dimsJson: String): String {
            return synchronized(ortLock) {
                val session = ortSession
                val env = ortEnv
                if (session == null || env == null) {
                    return@synchronized JSONObject().put("error", "ONNX session not initialized").toString()
                }

                var xTensor: OnnxTensor? = null
                var result: OrtSession.Result? = null
                try {
                    val dimsArr = JSONArray(dimsJson)
                    val dims = LongArray(dimsArr.length()) { idx -> dimsArr.getLong(idx) }
                    val rawBytes = Base64.decode(xB64, Base64.DEFAULT)
                    val bb = ByteBuffer.allocateDirect(rawBytes.size).order(ByteOrder.LITTLE_ENDIAN)
                    bb.put(rawBytes)
                    bb.rewind()
                    xTensor = OnnxTensor.createTensor(env, bb.asFloatBuffer(), dims)

                    val inputMap = HashMap<String, OnnxTensor>(cachedStateTensors.size + 1)
                    inputMap["x"] = xTensor
                    inputMap.putAll(cachedStateTensors)

                    result = session.run(inputMap)

                    val outputsObj = JSONObject()
                    val nextStates = HashMap<String, OnnxTensor>(cachedStateTensors.size)

                    for (entry in result) {
                        val outTensor = entry.value as? OnnxTensor ?: continue
                        val outName = entry.key
                        val info = outTensor.info
                        val isInt64 = info.type.name.contains("INT64", ignoreCase = true)
                        val outBb = outTensor.byteBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                        outBb.rewind()
                        val bytes = ByteArray(outBb.remaining())
                        outBb.get(bytes)

                        if (outName.startsWith("new_")) {
                            val stateName = outName.removePrefix("new_")
                            val directNext = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.LITTLE_ENDIAN)
                            directNext.put(bytes)
                            directNext.rewind()
                            nextStates[stateName] = if (isInt64) {
                                OnnxTensor.createTensor(env, directNext.asLongBuffer(), info.shape)
                            } else {
                                OnnxTensor.createTensor(env, directNext.asFloatBuffer(), info.shape)
                            }
                        } else {
                            val dimsOut = JSONArray()
                            for (d in info.shape) dimsOut.put(d)
                            val outObj = JSONObject()
                            outObj.put("type", if (isInt64) "int64" else "float32")
                            outObj.put("dims", dimsOut)
                            outObj.put("b64", Base64.encodeToString(bytes, Base64.NO_WRAP))
                            outputsObj.put(outName, outObj)
                        }
                    }

                    // Swap native state tensors atomically and close previous generation
                    for ((stateName, newTensor) in nextStates) {
                        val old = cachedStateTensors.put(stateName, newTensor)
                        try { old?.close() } catch (_: Exception) {}
                    }

                    JSONObject().put("outputs", outputsObj).toString()
                } catch (e: Exception) {
                    Log.e(TAG, "ONNX inference error", e)
                    JSONObject().put("error", e.message ?: "Inference failed").toString()
                } finally {
                    try { result?.close() } catch (_: Exception) {}
                    try { xTensor?.close() } catch (_: Exception) {}
                }
            }
        }

        @JavascriptInterface
        fun onEngineEvent(eventJson: String) {
            try {
                val ev = JSONObject(eventJson)
                when (ev.optString("type")) {
                    "position" -> {
                        val trState = ev.optString("state", "acquiring")
                        val hasHoldOrLoss = ev.optString("hold") == "start" || trState != "locked"
                        val observed = ev.optJSONArray("observed")
                        val nowMs = System.currentTimeMillis()
                        var pos: TilawaWordPosition? = null
                        // Only a locked position moves the highlighted word / scroll. While acquiring, ambiguous or
                        // lost the tracker is guessing (e.g. the reciter is talking to someone): keep the last place.
                        if (trState != "locked") {
                            pos = null
                        } else if (observed != null && observed.length() > 0) {
                            val top = observed.optJSONObject(0)
                            val wordObj = top?.optJSONObject("word")
                            if (wordObj != null) {
                                pos = TilawaWordPosition(
                                    surah = wordObj.optInt("surah", 0),
                                    ayah = wordObj.optInt("ayah", 0),
                                    word = wordObj.optInt("word", 0),
                                    confidence = top.optDouble("confidence", 0.0).toFloat(),
                                    timestampMs = nowMs
                                )
                            }
                        } else {
                            val expObj = ev.optJSONObject("expected")
                            if (expObj != null) {
                                pos = TilawaWordPosition(
                                    surah = expObj.optInt("surah", 0),
                                    ayah = expObj.optInt("ayah", 0),
                                    word = expObj.optInt("word", 0),
                                    confidence = 1f,
                                    timestampMs = nowMs
                                )
                            }
                        }
                        if (pos != null && pos.surah in 1..114 && pos.ayah > 0) onLockedWord(pos, ev.optString("hold") == "start")
                        _state.update { current ->
                            current.copy(
                                trackingState = trState,
                                lastHoldOrLossMs = if (hasHoldOrLoss) nowMs else current.lastHoldOrLossMs,
                                activeWord = if (pos != null && pos.surah in 1..114 && pos.ayah > 0) pos else current.activeWord
                            )
                        }
                    }

                    "checker" -> {
                        val id = ev.optString("id", "")
                        val stateStr = ev.optString("state", "")
                        val errorClass = ev.optString("errorClass", "wrong_word")
                        val confidence = ev.optDouble("confidence", 0.5).toFloat()
                        if (id.isBlank()) return

                        if (stateStr == "resolved") {
                            // Reciter self-corrected this word — remove the highlight
                            _state.update { current ->
                                current.copy(
                                    mistakes = current.mistakes.filterNot { it.id == id },
                                    latestAlert = if (current.latestAlert?.id == id) null else current.latestAlert
                                )
                            }
                        } else if (stateStr == "suspected" || stateStr == "confirmed" || stateStr == "uncertain") {
                            val loc = ev.optJSONObject("location")
                            val ref = loc?.optJSONObject("from") ?: loc
                            val toObj = loc?.optJSONObject("to")
                            val surah = ref?.optInt("surah", 0) ?: 0
                            val ayah = ref?.optInt("ayah", 0) ?: 0
                            val word = ref?.optInt("word", 1) ?: 1
                            val endAyah = toObj?.optInt("ayah", ayah) ?: ayah
                            val endWord = toObj?.optInt("word", word) ?: word

                            if (surah in 1..114 && ayah > 0) {
                                val mistake = TilawaMistake(
                                    id = id,
                                    errorClass = errorClass,
                                    surah = surah,
                                    ayah = ayah,
                                    word = word.coerceAtLeast(1),
                                    endAyah = endAyah.coerceAtLeast(ayah),
                                    endWord = endWord.coerceAtLeast(1),
                                    isConfirmed = stateStr == "confirmed"
                                )
                                _state.update { current ->
                                    val alreadyPresent = current.mistakes.any { it.id == id }
                                    // Keep existing suspected mistakes even if sealed 'uncertain' (e.g. non-Mushaf
                                    // altered words or misfit-hold seal). Only ignore brand-new ultra-low-confidence uncertain noise.
                                    if (stateStr == "uncertain" && !alreadyPresent && confidence < 0.28f) {
                                        current
                                    } else {
                                        val filtered = current.mistakes.filterNot { it.id == id }
                                        current.copy(
                                            mistakes = filtered + mistake,
                                            latestAlert = if (stateStr == "confirmed" || (!alreadyPresent && errorClass == "wrong_word")) {
                                                mistake
                                            } else current.latestAlert
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Event parse error", e)
            }
        }
    }
}
