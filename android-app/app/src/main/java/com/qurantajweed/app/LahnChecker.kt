package com.qurantajweed.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.zip.GZIPInputStream
import kotlin.math.min

/**
 * Runs the clear-mistake check of one ayah on the phone: the HisnLabs tajweed-v2 model (bundled, ONNX int8, 23 MB)
 * hears the audio, [LahnCore] compares it with the ayah. Not thread-safe: call from one worker thread.
 */
class LahnChecker(private val context: Context) {
    companion object {
        private const val TAG = "LahnChecker"
        private const val MODEL_ASSET = "lahn/model-int8.onnx"
        private const val REF_ASSET = "lahn/ref-hafs.bin"
        private const val MAX_FRAMES = 3000
    }

    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null
    private var refs: Map<String, String>? = null

    private fun ensureLoaded(): Boolean {
        if (session != null && refs != null) return true
        return try {
            if (refs == null) {
                val map = HashMap<String, String>(6400)
                GZIPInputStream(context.assets.open(REF_ASSET)).bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        val tab = line.indexOf('\t')
                        if (tab > 0) map[line.substring(0, tab)] = line.substring(tab + 1)
                    }
                }
                refs = map
            }
            if (session == null) {
                val e = OrtEnvironment.getEnvironment()
                val bytes = context.assets.open(MODEL_ASSET).use { it.readBytes() }
                val opts = OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) }
                session = e.createSession(bytes, opts)
                env = e
            }
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to load the lahn model", t)
            false
        }
    }

    /** What the model heard in [audio] (16 kHz mono, any length): long audio is cut at quiet points. */
    private fun hear(audio: FloatArray): LahnCore.Heard? {
        val s = session ?: return null
        val e = env ?: return null
        val parts = ArrayList<LahnCore.Heard>()
        for (range in LahnCore.chunkBounds(audio)) {
            val len = range.last - range.first + 1
            if (len < LahnCore.SAMPLE_RATE / 4) continue
            val padded = FloatArray(len + 2 * LahnCore.LEAD)
            System.arraycopy(audio, range.first, padded, LahnCore.LEAD, len)
            val mel = LahnCore.logMel(padded)
            val frames = min(MAX_FRAMES, mel[0].size / 2 * 2)
            if (frames < 4) continue
            val buf = FloatBuffer.allocate(80 * frames)
            for (m in 0 until 80) buf.put(mel[m], 0, frames)
            buf.rewind()
            OnnxTensor.createTensor(e, buf, longArrayOf(1, 80, frames.toLong())).use { melT ->
                OnnxTensor.createTensor(e, LongBuffer.wrap(longArrayOf(0)), longArrayOf(1)).use { rT ->
                    s.run(mapOf("mel" to melT, "riwaya" to rT)).use { res ->
                        @Suppress("UNCHECKED_CAST")
                        val lp = (res[0].value as Array<Array<FloatArray>>)[0]
                        val step = padded.size.toDouble() / LahnCore.SAMPLE_RATE / lp.size
                        val offset = (range.first - LahnCore.LEAD).toDouble() / LahnCore.SAMPLE_RATE
                        parts.add(LahnCore.decode(lp, step, offset))
                    }
                }
            }
        }
        return if (parts.isEmpty()) null else LahnCore.concat(parts)
    }

    /**
     * Clear mistakes of surah:ayah in [audio], judged only on words [fromWord]..[toWord] (1-based, the words the
     * tracker followed). → word number (1-based) → mistakes; null when the ayah cannot be checked.
     */
    fun check(surah: Int, ayah: Int, audio: FloatArray, fromWord: Int, toWord: Int): Map<Int, List<LahnCore.Mistake>>? {
        if (!ensureLoaded()) return null
        val pc = LahnCore.Pieces.parse(refs?.get("$surah:$ayah") ?: return null) ?: return null
        val heard = hear(audio) ?: return null
        if (heard.text.length < 4) return null
        val passage = LahnCore.recited(pc, heard)
        return LahnCore.mistakesByAyahWord(passage, heard)
            .mapKeys { it.key + 1 }
            .filterKeys { it in fromWord..toWord }
            // A skipped word is the tracker's job (it sees it live): only how a word was said is judged here.
            .mapValues { (_, ms) -> ms.filter { it.kind != "word" } }
            .filterValues { it.isNotEmpty() }
    }

    fun close() {
        try { session?.close() } catch (_: Exception) {}
        session = null
    }
}
