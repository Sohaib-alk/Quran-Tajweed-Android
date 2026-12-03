package com.qurantajweed.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Clear-mistake (لحن جلي) checker, pure Kotlin (no Android): unit-tested against the Python reference.
 *
 * The model (HisnLabs tajweed-v2, Apache-2.0) writes what it heard in the Quran phonetic script. Here that script is
 * compared with how the ayah must sound, and only clear mistakes are reported: another letter, another vowel, a dropped
 * or added sound, a skipped word. Tajweed (madd length, ghunnah, ikhfa, idgham, qalqalah, shadda) is never judged.
 *
 * The expected script of every ayah is precomputed (assets/lahn/ref-hafs.bin) per word in four forms: inside the ayah,
 * stopped on (waqf), started from (ibtida) and alone. A recitation is split into breaths where the reciter paused, so a
 * correct stop or a repeat is not taken for a mistake.
 */
object LahnCore {
    /** CTC vocabulary of the model; index 0 of the output is the blank. */
    val PHONEMES: CharArray = charArrayOf(
        'ء', 'ب', 'ت', 'ث', 'ج', 'ح', 'خ', 'د', 'ذ', 'ر', 'ز', 'س', 'ش', 'ص', 'ض', 'ط', 'ظ', 'ع', 'غ', 'ف', 'ق', 'ك',
        'ل', 'م', 'ن', 'ه', 'و', 'ي', 'ا', 'ۦ', 'ۥ', 'َ', 'ُ', 'ِ', '۪', 'ـ', 'ٲ', 'ڇ', 'ں', '۾', 'ۜ', 'ؙ'
    )
    const val SAMPLE_RATE = 16000
    /** Silence added before and after the audio, as in training. */
    const val LEAD = 6400
    /** The model takes at most 3000 mel frames (30 s) including the lead. */
    const val MAX_CHUNK_SAMPLES = 28 * SAMPLE_RATE

    private const val LONG = "اۥۦ"
    private const val HARAKAT = "َُِ"
    private const val NASAL = "نمں۾"
    private const val MERGE = "يرملون"
    private const val SOFT = LONG + "ڇں۾ـ۪ٲؙۜ"
    private const val ONSET = 3
    const val PAUSE_S = 0.2
    const val DEFAULT_MIN_PROB = 0.8

    // ------------------------------------------------------------------------------------------------ features
    private const val N_FFT = 400
    private const val HOP = 160
    private const val N_MELS = 80
    private const val N_BINS = N_FFT / 2 + 1

    private val window = FloatArray(N_FFT) { (0.5 - 0.5 * cos(2.0 * PI * it / N_FFT)).toFloat() }
    /** exp(-2πi j / 400): every twiddle factor of the mixed-radix (2 · 2 · 2 · 2 · 5 · 5) FFT below. */
    private val twRe = DoubleArray(N_FFT) { cos(2.0 * PI * it / N_FFT) }
    private val twIm = DoubleArray(N_FFT) { -sin(2.0 * PI * it / N_FFT) }
    private val melFilters: Array<FloatArray> = buildMelFilters()

    /** In-place DFT of re/im (length n, a divisor of 400), recursive mixed radix 2 / 5. */
    private fun fft(re: DoubleArray, im: DoubleArray, n: Int) {
        if (n == 1) return
        val p = if (n % 2 == 0) 2 else 5
        val m = n / p
        val subRe = Array(p) { r -> DoubleArray(m) { re[it * p + r] } }
        val subIm = Array(p) { r -> DoubleArray(m) { im[it * p + r] } }
        for (r in 0 until p) fft(subRe[r], subIm[r], m)
        val step = N_FFT / n
        for (k in 0 until n) {
            var sr = 0.0
            var si = 0.0
            val km = k % m
            for (r in 0 until p) {
                val t = (r * k % n) * step
                val wr = twRe[t]
                val wi = twIm[t]
                val yr = subRe[r][km]
                val yi = subIm[r][km]
                sr += yr * wr - yi * wi
                si += yr * wi + yi * wr
            }
            re[k] = sr
            im[k] = si
        }
    }

    /** Slaney mel filter bank, as Whisper / faster-whisper build it. */
    private fun buildMelFilters(): Array<FloatArray> {
        val fftFreqs = DoubleArray(N_BINS) { it * SAMPLE_RATE.toDouble() / N_FFT }
        val maxMel = 45.245640471924965
        val fSp = 200.0 / 3
        val minLogHz = 1000.0
        val minLogMel = minLogHz / fSp
        val logStep = ln(6.4) / 27.0
        val freqs = DoubleArray(N_MELS + 2) {
            val mel = maxMel * it / (N_MELS + 1)
            if (mel >= minLogMel) minLogHz * exp(logStep * (mel - minLogMel)) else fSp * mel
        }
        return Array(N_MELS) { i ->
            val enorm = 2.0 / (freqs[i + 2] - freqs[i])
            FloatArray(N_BINS) { j ->
                val lower = -(freqs[i] - fftFreqs[j]) / (freqs[i + 1] - freqs[i])
                val upper = (freqs[i + 2] - fftFreqs[j]) / (freqs[i + 2] - freqs[i + 1])
                (max(0.0, min(lower, upper)) * enorm).toFloat()
            }
        }
    }

    /** Whisper log-mel of [audio] (no padding): [80][frames], frames = len / 160. */
    fun logMel(audio: FloatArray): Array<FloatArray> {
        val pad = N_FFT / 2
        val len = audio.size
        val padded = FloatArray(len + 2 * pad)
        System.arraycopy(audio, 0, padded, pad, len)
        for (i in 1..pad) {  // reflect padding
            padded[pad - i] = audio[min(i, len - 1)]
            padded[pad + len - 1 + i] = audio[max(0, len - 1 - i)]
        }
        val frames = 1 + (padded.size - N_FFT) / HOP - 1  // the last STFT frame is dropped
        val mel = Array(N_MELS) { FloatArray(frames) }
        val re = DoubleArray(N_FFT)
        val im = DoubleArray(N_FFT)
        val power = FloatArray(N_BINS)
        var maxLog = -Float.MAX_VALUE
        for (f in 0 until frames) {
            val o = f * HOP
            for (n in 0 until N_FFT) { re[n] = (padded[o + n] * window[n]).toDouble(); im[n] = 0.0 }
            fft(re, im, N_FFT)
            for (k in 0 until N_BINS) power[k] = (re[k] * re[k] + im[k] * im[k]).toFloat()
            for (m in 0 until N_MELS) {
                val filt = melFilters[m]
                var s = 0f
                for (k in 0 until N_BINS) s += filt[k] * power[k]
                val l = log10(max(s, 1e-10f))
                mel[m][f] = l
                if (l > maxLog) maxLog = l
            }
        }
        val floor = maxLog - 8f
        for (m in 0 until N_MELS) for (f in 0 until frames) mel[m][f] = (max(mel[m][f], floor) + 4f) / 4f
        return mel
    }

    // ------------------------------------------------------------------------------------------------ decoding
    class Heard(val text: String, val probs: FloatArray, val times: DoubleArray)

    /** CTC best path of [logProbs] ([frames][43]); [secondsPerFrame], [offsetS]: time of frame 0 in the recitation. */
    fun decode(logProbs: Array<FloatArray>, secondsPerFrame: Double, offsetS: Double): Heard {
        val sb = StringBuilder()
        val probs = ArrayList<Float>()
        val times = ArrayList<Double>()
        var prev = 0
        var last = -1
        for (t in logProbs.indices) {
            val row = logProbs[t]
            var best = 0
            for (i in 1 until row.size) if (row[i] > row[best]) best = i
            if (best != 0) last = t
            if (best != prev && best != 0) {
                sb.append(PHONEMES[best - 1])
                probs.add(exp(row[best]))
                times.add((t + 0.5) * secondsPerFrame + offsetS)
            }
            prev = best
        }
        times.add(if (last >= 0) (last + 1) * secondsPerFrame + offsetS else offsetS)
        return Heard(sb.toString(), probs.toFloatArray(), times.toDoubleArray())
    }

    fun concat(parts: List<Heard>): Heard {
        if (parts.size == 1) return parts[0]
        val sb = StringBuilder()
        val probs = ArrayList<Float>()
        val times = ArrayList<Double>()
        for (p in parts) {
            sb.append(p.text); p.probs.forEach { probs.add(it) }
            for (i in 0 until p.text.length) times.add(p.times[i])
        }
        times.add(parts.last().times.last())
        return Heard(sb.toString(), probs.toFloatArray(), times.toDoubleArray())
    }

    /** Where to cut long audio: chunks of at most [MAX_CHUNK_SAMPLES], each cut at the quietest 50 ms after 15 s. */
    fun chunkBounds(audio: FloatArray): List<IntRange> {
        val out = ArrayList<IntRange>()
        var start = 0
        val win = SAMPLE_RATE / 20
        while (audio.size - start > MAX_CHUNK_SAMPLES) {
            var bestAt = start + MAX_CHUNK_SAMPLES
            var bestE = Double.MAX_VALUE
            var s = start + 15 * SAMPLE_RATE
            while (s + win <= start + MAX_CHUNK_SAMPLES) {
                var e = 0.0
                for (i in s until s + win) e += audio[i] * audio[i]
                if (e < bestE) { bestE = e; bestAt = s + win / 2 }
                s += win / 2
            }
            out.add(start until bestAt)
            start = bestAt
        }
        out.add(start until audio.size)
        return out
    }

    // ------------------------------------------------------------------------------------------------ reference
    /** Per word of an ayah: connected form, and the stop / start / alone forms when they differ (else null). */
    class Pieces(val c: Array<String>, val p: Array<String?>, val s: Array<String?>, val a: Array<String?>) {
        val size get() = c.size

        companion object {
            /** One line body of ref-hafs.bin: words separated by U+001F, forms by U+001E. */
            fun parse(body: String): Pieces? {
                if (body.isEmpty()) return null
                val words = body.split('\u001f')
                val c = Array(words.size) { "" }
                val p = arrayOfNulls<String>(words.size)
                val s = arrayOfNulls<String>(words.size)
                val a = arrayOfNulls<String>(words.size)
                words.forEachIndexed { k, w ->
                    val f = w.split('\u001e')
                    c[k] = f[0]
                    p[k] = f.getOrNull(1)?.takeIf { it.isNotEmpty() }
                    s[k] = f.getOrNull(2)?.takeIf { it.isNotEmpty() }
                    a[k] = f.getOrNull(3)?.takeIf { it.isNotEmpty() }
                }
                return Pieces(c, p, s, a)
            }
        }
    }

    class Passage(val script: String, val spans: List<IntArray>, val index: List<Int>)

    /** Script and word spans of words [a, b) read in one breath. */
    fun breath(pc: Pieces, a: Int, b: Int): Passage {
        val n = pc.size
        val sb = StringBuilder()
        val spans = ArrayList<IntArray>()
        for (k in a until b) {
            val start = k == a && a > 0
            val stop = k == b - 1 && b < n
            val part = when {
                start && stop -> pc.a[k] ?: pc.p[k] ?: pc.c[k]
                start -> pc.s[k] ?: pc.c[k]
                stop -> pc.p[k] ?: pc.c[k]
                else -> pc.c[k]
            }
            spans.add(intArrayOf(sb.length, sb.length + part.length))
            sb.append(part)
        }
        return Passage(sb.toString(), spans, (a until b).toList())
    }

    // ------------------------------------------------------------------------------------------------ alignment
    fun lev(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            val ca = a[i - 1]
            for (j in 1..b.length) {
                cur[j] = min(min(prev[j] + 1, cur[j - 1] + 1), prev[j - 1] + if (ca != b[j - 1]) 1 else 0)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    class Op(val tag: String, val i1: Int, var i2: Int, val j1: Int, var j2: Int)

    /** Edit script between [a] and [b], adjacent edits merged into one replace (as the Python reference). */
    fun opcodes(a: String, b: String): List<Op> {
        val n = a.length
        val m = b.length
        val w = m + 1
        val d = IntArray((n + 1) * w)
        for (i in 0..n) d[i * w] = i
        for (j in 0..m) d[j] = j
        for (i in 1..n) for (j in 1..m) {
            d[i * w + j] = min(min(d[(i - 1) * w + j] + 1, d[i * w + j - 1] + 1),
                d[(i - 1) * w + j - 1] + if (a[i - 1] != b[j - 1]) 1 else 0)
        }
        val ops = ArrayList<Int>()  // 0 equal, 1 replace, 2 delete, 3 insert
        var i = n
        var j = m
        while (i > 0 || j > 0) {
            if (i > 0 && j > 0 && d[i * w + j] == d[(i - 1) * w + j - 1] + if (a[i - 1] != b[j - 1]) 1 else 0) {
                ops.add(if (a[i - 1] == b[j - 1]) 0 else 1); i--; j--
            } else if (i > 0 && d[i * w + j] == d[(i - 1) * w + j] + 1) {
                ops.add(2); i--
            } else {
                ops.add(3); j--
            }
        }
        ops.reverse()
        val names = arrayOf("equal", "replace", "delete", "insert")
        val out = ArrayList<Op>()
        i = 0; j = 0
        for (op in ops) {
            val di = if (op != 3) 1 else 0
            val dj = if (op != 2) 1 else 0
            val lastOp = out.lastOrNull()
            if (lastOp != null && lastOp.tag == names[op]) {
                lastOp.i2 += di; lastOp.j2 += dj
            } else if (lastOp != null && lastOp.tag != "equal" && op != 0) {
                out[out.size - 1] = Op("replace", lastOp.i1, lastOp.i2 + di, lastOp.j1, lastOp.j2 + dj)
            } else {
                out.add(Op(names[op], i, i + di, j, j + dj))
            }
            i += di; j += dj
        }
        return out
    }

    private fun bounds(ref: String, heard: String, ops: List<Op>): IntArray {
        val b = IntArray(ref.length + 1)
        for (op in ops) for (k in op.i1..op.i2) {
            b[k] = op.j1 + if (op.i2 > op.i1) Math.rint((k - op.i1).toDouble() * (op.j2 - op.j1) / (op.i2 - op.i1)).toInt() else 0
        }
        b[ref.length] = heard.length
        return b
    }

    private fun comparePhrases(x: List<IntArray>, y: List<IntArray>): Int {
        for (k in 0 until min(x.size, y.size)) {
            if (x[k][0] != y[k][0]) return x[k][0].compareTo(y[k][0])
            if (x[k][1] != y[k][1]) return x[k][1].compareTo(y[k][1])
        }
        return x.size.compareTo(y.size)
    }

    /**
     * The passage as the reciter read it: breaths split where they paused (a stop, then the next breath starting at
     * that word or a few words back). Greedy, like the Python reference: a split must explain [margin] sounds better.
     */
    fun recited(pc: Pieces, heard: Heard, back: Int = 4, margin: Int = 3, near: Int = 4): Passage {
        val n = pc.size
        val h = heard.text
        val pauses = (1 until h.length).filter { heard.times[it] - heard.times[it - 1] >= PAUSE_S }
        val full = breath(pc, 0, n)
        val b0 = bounds(full.script, h, opcodes(full.script, h))
        val ks = (1 until n).filter { k -> pauses.any { abs(b0[full.spans[k - 1][1]] - it) <= near } }
        val cache = HashMap<Long, Passage>()
        fun ref(a: Int, c: Int) = cache.getOrPut(a.toLong() * 100_000 + c) { breath(pc, a, c) }
        fun cost(phr: List<IntArray>) = lev(phr.joinToString("") { ref(it[0], it[1]).script }, h)
        var phr: List<IntArray> = listOf(intArrayOf(0, n))
        var best = cost(phr)
        while (true) {
            var bestCost = Int.MAX_VALUE
            var bestPhr: List<IntArray>? = null
            for ((i, ac) in phr.withIndex()) {
                val (a, c) = ac[0] to ac[1]
                for (k in ks) {
                    if (k <= a || k >= c) continue
                    for (j in max(a + 1, k - back)..k) {
                        val cand = phr.subList(0, i) + listOf(intArrayOf(a, k), intArrayOf(j, c)) + phr.subList(i + 1, phr.size)
                        val cc = cost(cand)
                        if (cc < bestCost || (cc == bestCost && comparePhrases(cand, bestPhr!!) < 0)) {
                            bestCost = cc; bestPhr = cand
                        }
                    }
                }
            }
            if (bestPhr == null || bestCost > best - margin) break
            best = bestCost; phr = bestPhr
        }
        val sb = StringBuilder()
        val spans = ArrayList<IntArray>()
        val index = ArrayList<Int>()
        for (ac in phr) {
            val r = ref(ac[0], ac[1])
            for (s in r.spans) spans.add(intArrayOf(s[0] + sb.length, s[1] + sb.length))
            index.addAll(r.index)
            sb.append(r.script)
        }
        return Passage(sb.toString(), spans, index)
    }

    // ------------------------------------------------------------------------------------------------ mistakes
    class Mistake(val word: Int, val kind: String, val expected: String, val heard: String)

    fun core(s: String): String {
        val sb = StringBuilder()
        var last = '\u0000'
        for (ch in s) {
            if (sb.isNotEmpty() && ch == last) continue
            last = ch
            sb.append(ch)
        }
        return sb.filter { it !in SOFT }.toString()
    }

    private fun String.allIn(set: String) = all { it in set }

    /** Clear mistakes in [heard] against [p] (word = index into p.spans). */
    fun mistakes(p: Passage, heard: Heard, minProb: Double = DEFAULT_MIN_PROB): List<Mistake> =
        mistakes(p.script, p.spans, heard.text, heard.probs, minProb)

    fun mistakes(ref: String, spans: List<IntArray>, heard: String, probs: FloatArray, minProb: Double): List<Mistake> {
        val out = ArrayList<Mistake>()
        fun wordAt(i: Int): Int = spans.indexOfFirst { it[0] <= i && i < it[1] }.let { if (it < 0) spans.size - 1 else it }
        fun unsure(j1: Int, j2: Int): Boolean {
            val s = max(0, j1 - 1)
            val e = min(probs.size, j2 + 1)
            if (s >= e) return false
            var mn = Float.MAX_VALUE
            for (x in s until e) mn = min(mn, probs[x])
            return mn < minProb
        }
        val ops = opcodes(ref, heard)
        val bound = bounds(ref, heard, ops)
        val skipped = HashSet<Int>()
        for ((k, sp) in spans.withIndex()) {
            val (a, z) = sp[0] to sp[1]
            if (k > 0 && k < spans.size - 1 && z > a && bound[z] - bound[a] <= max(0, (z - a) / 4)) {
                skipped.add(k); out.add(Mistake(k, "word", ref.substring(a, z), ""))
            }
        }
        val refCore = core(ref)
        for (op in ops) {
            if (op.tag == "equal" || op.i1 < ONSET) continue
            val exp = ref.substring(op.i1, op.i2)
            val got = heard.substring(op.j1, op.j2)
            val w = wordAt(min(op.i1, ref.length - 1))
            if (w in skipped) continue
            val e = core(exp)
            val g = core(got)
            if (e == g) continue
            if ((e + g).allIn(NASAL + MERGE) && (e.allIn(NASAL) || g.allIn(NASAL))) continue
            if (op.tag == "insert" && (op.i1 == 0 || op.i1 == ref.length)) continue
            val we = spans[w][1]
            if (op.i2 >= we - 2 && op.i1 < we && e.allIn(HARAKAT + "نت") && g.allIn(LONG + "ه")) continue
            if (op.tag == "insert" && g.length >= 3 && refCore.contains(g)) continue
            if (op.tag == "delete") {
                if (op.i2 >= ref.length - 1 || op.j1 >= heard.length) continue
                if (e.length <= 1 && e.allIn(HARAKAT)) continue
                if (unsure(op.j1 - 1, op.j1 + 1)) continue
                out.add(Mistake(w, "dropped", exp, ""))
                continue
            }
            if (unsure(op.j1, op.j2)) continue
            when {
                op.tag == "insert" -> {
                    if (g.isEmpty() || (g.length == 1 && g[0] in HARAKAT)) continue
                    out.add(Mistake(w, "added", "", got))
                }
                e.length == 1 && g.length == 1 && e[0] in HARAKAT && g[0] in HARAKAT -> out.add(Mistake(w, "vowel", exp, got))
                else -> out.add(Mistake(w, "letter", exp, got))
            }
        }
        return out
    }

    /**
     * Mistakes per ayah word (0-based), keeping for each word only its last reading: a word read again after a stop
     * (a correction) is judged on the new reading.
     */
    fun mistakesByAyahWord(p: Passage, heard: Heard, minProb: Double = DEFAULT_MIN_PROB): Map<Int, List<Mistake>> {
        val lastSpan = HashMap<Int, Int>()
        p.index.forEachIndexed { span, word -> lastSpan[word] = span }
        val out = HashMap<Int, MutableList<Mistake>>()
        for (m in mistakes(p, heard, minProb)) {
            val word = p.index[m.word]
            if (lastSpan[word] != m.word) continue
            out.getOrPut(word) { ArrayList() }.add(m)
        }
        return out
    }
}
