package com.qurantajweed.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Parity with the Python reference (fixtures generated from it on real recitations). */
class LahnCoreTest {
    private val fx: JSONObject by lazy {
        JSONObject(javaClass.classLoader!!.getResourceAsStream("lahn-fixtures.json")!!.bufferedReader(Charsets.UTF_8).readText())
    }

    private fun floats(a: JSONArray) = FloatArray(a.length()) { a.getDouble(it).toFloat() }
    private fun doubles(a: JSONArray) = DoubleArray(a.length()) { a.getDouble(it) }
    private fun mistakesOf(a: JSONArray) = (0 until a.length()).map { a.getJSONArray(it).let { m -> "${m.getInt(0)}|${m.getString(1)}|${m.getString(2)}|${m.getString(3)}" } }

    @Test
    fun logMelMatchesWhisper() {
        val pcm = floats(fx.getJSONArray("pcm"))
        val audio = FloatArray(pcm.size + 2 * LahnCore.LEAD)
        System.arraycopy(pcm, 0, audio, LahnCore.LEAD, pcm.size)
        val mel = LahnCore.logMel(audio)
        val shape = fx.getJSONArray("mel_shape")
        assertEquals(shape.getInt(0), mel.size)
        assertEquals(shape.getInt(1), mel[0].size)
        val col = floats(fx.getJSONArray("mel_cols"))
        var worst = 0f
        for (m in 0 until 80) worst = maxOf(worst, abs(mel[m][100] - col[m]))
        val head = floats(fx.getJSONArray("mel_head"))
        for (m in 0 until 80) for (f in 0 until 5) worst = maxOf(worst, abs(mel[m][f] - head[m * 5 + f]))
        assertTrue("mel differs by $worst", worst < 2e-3f)
        val sum = mel.sumOf { r -> r.sumOf { it.toDouble() } }
        assertTrue("mel sum $sum vs ${fx.getDouble("mel_sum")}", abs(sum - fx.getDouble("mel_sum")) / abs(fx.getDouble("mel_sum")) < 1e-4)
    }

    @Test
    fun ctcDecodeMatchesPython() {
        val lpJ = fx.getJSONArray("lp")
        val lp = Array(lpJ.length()) { floats(lpJ.getJSONArray(it)) }
        val h = LahnCore.decode(lp, fx.getDouble("lp_step"), -LahnCore.LEAD.toDouble() / LahnCore.SAMPLE_RATE)
        assertEquals(fx.getString("lp_heard"), h.text)
        val probs = floats(fx.getJSONArray("lp_probs"))
        val times = doubles(fx.getJSONArray("lp_times"))
        assertEquals(times.size, h.times.size)
        for (i in probs.indices) assertTrue(abs(probs[i] - h.probs[i]) < 1e-4f)
        for (i in times.indices) assertTrue(abs(times[i] - h.times[i]) < 1e-6)
    }

    @Test
    fun recitedAndMistakesMatchPython() {
        val cases = fx.getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val pc = LahnCore.Pieces.parse(c.getString("line").substringAfter('\t'))!!
            val heard = LahnCore.Heard(c.getString("heard"), floats(c.getJSONArray("probs")), doubles(c.getJSONArray("times")))
            val p = LahnCore.recited(pc, heard)
            val key = c.getString("key")
            assertEquals("script $key", c.getString("ph"), p.script)
            val idx = c.getJSONArray("index")
            assertEquals("index $key", (0 until idx.length()).map { idx.getInt(it) }, p.index)
            val spans = c.getJSONArray("spans")
            assertEquals("spans $key", (0 until spans.length()).map { spans.getJSONArray(it).let { s -> "${s.getInt(0)}-${s.getInt(1)}" } },
                p.spans.map { "${it[0]}-${it[1]}" })
            val got = LahnCore.mistakes(p, heard, 0.9).map { "${it.word}|${it.kind}|${it.expected}|${it.heard}" }
            assertEquals("mistakes $key", mistakesOf(c.getJSONArray("mistakes")), got)
            val mod = LahnCore.mistakes(c.getString("mod"), p.spans, heard.text, heard.probs, 0.9).map { "${it.word}|${it.kind}|${it.expected}|${it.heard}" }
            assertEquals("mod mistakes $key", mistakesOf(c.getJSONArray("mod_mistakes")), mod)
        }
    }
}
