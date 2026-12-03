package com.qurantajweed.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The bundled model and reference, run on the device on professional recitations (everyayah.com). */
@RunWith(AndroidJUnit4::class)
class LahnCheckerDeviceTest {
    private val checker = LahnChecker(InstrumentationRegistry.getInstrumentation().targetContext)

    private fun pcm(name: String): FloatArray {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open("$name.pcm").use { it.readBytes() }
        val sb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return FloatArray(sb.remaining()) { sb.get(it) / 32768f }
    }

    private fun timed(label: String, block: () -> Map<Int, List<LahnCore.Mistake>>?): Map<Int, List<LahnCore.Mistake>>? {
        val t = System.currentTimeMillis()
        val r = block()
        Log.i("LahnDeviceTest", "$label: ${System.currentTimeMillis() - t} ms -> ${r?.mapValues { (_, v) -> v.map { "${it.kind}:${it.expected}>${it.heard}" } }}")
        return r
    }

    @Test
    fun correctRecitationsGetNoMarks() {
        timed("warmup 112:1") { checker.check(112, 1, pcm("husary_112_1"), 1, 4) }
        val a = timed("112:1") { checker.check(112, 1, pcm("husary_112_1"), 1, 4) }
        assertNotNull(a); assertTrue("112:1 $a", a!!.isEmpty())
        val b = timed("2:4") { checker.check(2, 4, pcm("husary_2_4"), 1, 12) }
        assertNotNull(b); assertTrue("2:4 $b", b!!.isEmpty())
        val c = timed("67:1") { checker.check(67, 1, pcm("alafasy_67_1"), 1, 9) }
        assertNotNull(c); assertTrue("67:1 $c", c!!.isEmpty())
    }

    @Test
    fun melSpeed() {
        val a = pcm("husary_2_4")
        LahnCore.logMel(a)
        val t = System.currentTimeMillis()
        LahnCore.logMel(a)
        Log.i("LahnDeviceTest", "logMel of ${a.size / 16000.0} s: ${System.currentTimeMillis() - t} ms")
    }

    @Test
    fun anotherAyahIsMarked() {
        // 112:1 recited, judged as 112:4 (same length): almost every word is wrong.
        val r = timed("112:1 as 112:4") { checker.check(112, 4, pcm("husary_112_1"), 1, 5) }
        assertNotNull(r); assertTrue("expected marks, got $r", r!!.size >= 2)
    }
}
