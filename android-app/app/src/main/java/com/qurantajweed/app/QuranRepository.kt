package com.qurantajweed.app

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.LruCache
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SurahInfo(
    val id: Int,
    val nameArabic: String,
    val isMeccan: Boolean,
    val versesCount: Int,
    val startPage: Int,
    val endPage: Int,
    val iconChar: String,
    val headerChar: String,
    val normalizedName: String
)

data class VerseData(
    val surahId: Int,
    val verseNumber: Int,
    val page: Int,
    val juz: Int,
    val hizb: Int,
    val words: List<String>,
    val endGlyph: String,
    val uthmaniText: String,
    val normalizedText: String
) {
    val verseKey: String get() = "$surahId:$verseNumber"
}

data class BookmarkEntry(
    val surahId: Int,
    val verseNumber: Int,
    /** When the bookmark was added, as recorded on the device it was added on (original time, not sync time). */
    val timestamp: Long,
    /** Where it was added: [Sources.ANDROID], [Sources.WEB], or empty when unknown. */
    val source: String = ""
) {
    val verseKey: String get() = "$surahId:$verseNumber"
}

object TajweedPalette {
    // Official CPAL Palette 1 (OLED / Dark Mode Tajweed Palette)
    // Guaranteed #FFFFFF pure white for normal letters (0, 13, 14) and vibrant Tajweed colors on #000000 OLED black
    val DARK_COLORS = intArrayOf(
        Color.parseColor("#FFFFFF"), // 0: White (Normal Quran letters)
        Color.parseColor("#9D9999"), // 1: Grey (Silent letters / Hamzat Wasl)
        Color.parseColor("#999999"), // 2: Grey (Idgham / Silent)
        Color.parseColor("#E30000"), // 3: Red (Madd Necessary / Lazim)
        Color.parseColor("#FF8E3B"), // 4: Orange (Madd Obligatory / Wajib)
        Color.parseColor("#FFC1E0"), // 5: Pink (Madd Permissible / Jaiz)
        Color.parseColor("#26B55D"), // 6: Green (Ghunnah / Ikhfaa)
        Color.parseColor("#3C84D5"), // 7: Blue (Qalqalah)
        Color.parseColor("#00DEFF"), // 8: Cyan (Iqlab / Tafkheem)
        Color.parseColor("#FF5E8E"), // 9: Rose (Madd Normal)
        Color.parseColor("#009B68"), // 10: Emerald (Ayah ornament outer ring / Surah header frame)
        Color.parseColor("#AA8A1C"), // 11: Gold (Ayah ornament accents / Surah header frame)
        Color.parseColor("#2E544F"), // 12: Dark Teal (Ayah ornament inner fill)
        Color.parseColor("#FFFFFF"), // 13: White (Ayah ornament digits / Surah header calligraphy)
        Color.parseColor("#FBFFFF"), // 14: Pure White
        Color.parseColor("#919999"), // 15: Grey
        Color.parseColor("#CC9E00"), // 16: Gold Accent (Surah header)
        Color.parseColor("#00B000"), // 17: Green Accent
        Color.parseColor("#080808"), // 18: Deep Dark fill
        Color.parseColor("#18322E")  // 19: Deep Emerald fill (Surah header background)
    )

    // Official CPAL Palette 0 (Light Mode & Warm Sepia Paper Palette)
    // Dark Charcoal / Espresso for normal letters and rich, high-contrast Tajweed colors
    val LIGHT_COLORS = intArrayOf(
        Color.parseColor("#18181B"), // 0: Dark Charcoal (Normal Quran letters)
        Color.parseColor("#8E8E93"), // 1: Grey (Silent letters / Hamzat Wasl)
        Color.parseColor("#8E8E93"), // 2: Grey (Idgham / Silent)
        Color.parseColor("#D60000"), // 3: Deep Red (Madd Necessary / Lazim)
        Color.parseColor("#E66E00"), // 4: Deep Orange (Madd Obligatory / Wajib)
        Color.parseColor("#C2185B"), // 5: Rose Pink (Madd Permissible / Jaiz)
        Color.parseColor("#15803D"), // 6: Forest Green (Ghunnah / Ikhfaa)
        Color.parseColor("#1D4ED8"), // 7: Deep Blue (Qalqalah)
        Color.parseColor("#0284C7"), // 8: Deep Cyan (Iqlab / Tafkheem)
        Color.parseColor("#BE185D"), // 9: Deep Rose (Madd Normal)
        Color.parseColor("#047857"), // 10: Emerald (Ayah ornament outer ring)
        Color.parseColor("#B45309"), // 11: Gold (Ayah ornament accents)
        Color.parseColor("#1E3A34"), // 12: Dark Teal (Ayah ornament inner fill)
        Color.parseColor("#FFFFFF"), // 13: White (Ayah ornament digits inside dark circle)
        Color.parseColor("#FFFFFF"), // 14: White
        Color.parseColor("#8E8E93"), // 15: Grey
        Color.parseColor("#B45309"), // 16: Gold Accent
        Color.parseColor("#15803D"), // 17: Green Accent
        Color.parseColor("#18181B"), // 18: Dark fill
        Color.parseColor("#132A24")  // 19: Deep Emerald fill
    )

    fun getColor(colorId: Int, isDark: Boolean = true): Int {
        val palette = if (isDark) DARK_COLORS else LIGHT_COLORS
        return if (colorId in palette.indices) palette[colorId] else if (isDark) Color.WHITE else Color.parseColor("#18181B")
    }

    fun getNormalTextColor(isDark: Boolean = true): Int {
        return if (isDark) Color.WHITE else Color.parseColor("#18181B")
    }
}

class QuranRepository(private val context: Context) {

    val surahs = ArrayList<SurahInfo>(114)
    private val surahMap = HashMap<Int, SurahInfo>(128)
    private val versesBySurah = HashMap<Int, ArrayList<VerseData>>(128)
    val allVerses = ArrayList<VerseData>(6236)

    // fontId (1..604 = page fonts, 605 = bismillah, 606 = chapter_headers) -> Map<baseCodepoint, IntArray of packed (layerCodepoint shl 8) or colorId>
    private val colrLayersByFont = Array<HashMap<Int, IntArray>?>(607) { null }

    private val pageTypefaceCache = object : LruCache<Int, Typeface>(45) {
        override fun create(page: Int): Typeface {
            val fileName = when (page) {
                605 -> "fonts/bismillah.ttf"
                606 -> "fonts/chapter_headers.ttf"
                else -> String.format("fonts/pages/p%03d.ttf", page.coerceIn(1, 604))
            }
            return Typeface.createFromAsset(context.assets, fileName)
        }
    }

    val uthmaniTypeface: Typeface by lazy {
        Typeface.createFromAsset(context.assets, "fonts/uthmani.ttf")
    }

    val surahIconsTypeface: Typeface by lazy {
        Typeface.createFromAsset(context.assets, "fonts/surah_icons.ttf")
    }

    val bismillahTypeface: Typeface get() = getTypefaceForFontId(605)
    val chapterHeadersTypeface: Typeface get() = getTypefaceForFontId(606)

    private val prefs = context.getSharedPreferences("quran_native_oled_prefs", Context.MODE_PRIVATE)

    @Volatile
    var isLoaded = false
        private set

    fun ensureLoaded() {
        if (isLoaded) return
        synchronized(this) {
            if (isLoaded) return
            loadSurahs()
            loadVerses()
            loadColrLayers()
            isLoaded = true
        }
    }

    private fun loadSurahs() {
        surahs.clear()
        surahMap.clear()
        BufferedReader(InputStreamReader(context.assets.open("data/surahs.tsv"), Charsets.UTF_8)).use { reader ->
            var line = reader.readLine()
            while (line != null) {
                if (line.isNotBlank()) {
                    val parts = line.split('\t')
                    if (parts.size >= 8) {
                        val id = parts[0].toInt()
                        val name = parts[1]
                        val isMeccan = parts[2].toInt() == 1
                        val versesCount = parts[3].toInt()
                        val startPage = parts[4].toInt()
                        val endPage = parts[5].toInt()
                        val iconChar = parts[6]
                        val headerChar = parts[7]
                        val info = SurahInfo(
                            id = id,
                            nameArabic = name,
                            isMeccan = isMeccan,
                            versesCount = versesCount,
                            startPage = startPage,
                            endPage = endPage,
                            iconChar = iconChar,
                            headerChar = headerChar,
                            normalizedName = normalizeArabic("سورة $name")
                        )
                        surahs.add(info)
                        surahMap[id] = info
                    }
                }
                line = reader.readLine()
            }
        }
    }

    private fun loadVerses() {
        versesBySurah.clear()
        allVerses.clear()
        for (i in 1..114) {
            versesBySurah[i] = ArrayList()
        }
        BufferedReader(InputStreamReader(context.assets.open("data/verses.tsv"), Charsets.UTF_8)).use { reader ->
            var line = reader.readLine()
            while (line != null) {
                if (line.isNotBlank()) {
                    val parts = line.split('\t')
                    if (parts.size >= 8) {
                        val sid = parts[0].toInt()
                        val vid = parts[1].toInt()
                        val page = parts[2].toInt()
                        val juz = parts[3].toInt()
                        val hizb = parts[4].toInt()
                        val words = if (parts[5].isEmpty()) emptyList() else parts[5].split('|')
                        val endGlyph = parts[6]
                        val uthmani = parts[7]
                        val verse = VerseData(
                            surahId = sid,
                            verseNumber = vid,
                            page = page,
                            juz = juz,
                            hizb = hizb,
                            words = words,
                            endGlyph = endGlyph,
                            uthmaniText = uthmani,
                            normalizedText = normalizeArabic(uthmani)
                        )
                        versesBySurah[sid]?.add(verse)
                        allVerses.add(verse)
                    }
                }
                line = reader.readLine()
            }
        }
    }

    private fun loadColrLayers() {
        val bytes = context.assets.open("data/colr_layers.bin").use { it.readBytes() }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val numFonts = buf.short.toInt() and 0xFFFF
        for (f in 0 until numFonts) {
            val fontId = buf.short.toInt() and 0xFFFF
            val numGlyphs = buf.short.toInt() and 0xFFFF
            val map = HashMap<Int, IntArray>(numGlyphs * 4 / 3 + 1)
            for (g in 0 until numGlyphs) {
                val baseCp = buf.short.toInt() and 0xFFFF
                val numLayers = buf.get().toInt() and 0xFF
                val packedLayers = IntArray(numLayers)
                for (l in 0 until numLayers) {
                    val layerCp = buf.short.toInt() and 0xFFFF
                    val colorId = buf.get().toInt() and 0xFF
                    packedLayers[l] = (layerCp shl 8) or colorId
                }
                map[baseCp] = packedLayers
            }
            if (fontId in colrLayersByFont.indices) {
                colrLayersByFont[fontId] = map
            }
        }
    }

    fun getSurah(surahId: Int): SurahInfo {
        return surahMap[surahId] ?: surahs.first()
    }

    fun getVersesForSurah(surahId: Int): List<VerseData> {
        return versesBySurah[surahId] ?: emptyList()
    }

    fun getTypefaceForFontId(fontId: Int): Typeface {
        return pageTypefaceCache.get(fontId)
    }

    fun getColrLayers(fontId: Int, baseCodepoint: Int): IntArray? {
        if (fontId !in colrLayersByFont.indices) return null
        return colrLayersByFont[fontId]?.get(baseCodepoint)
    }

    fun getBismillahText(surahId: Int): String {
        return when (surahId) {
            2 -> "\uFC9A\uFC9B\uFC9E\uFCA4"
            95, 97 -> "\uFB57\uFCAB\uFCAE\uFCB4"
            else -> "\uFCAA\uFCAB\uFCAE\uFCB4"
        }
    }

    // Search Surahs and Verses
    fun searchSurahs(query: String): List<SurahInfo> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return surahs
        val norm = normalizeArabic(trimmed)
        val lower = trimmed.lowercase()
        val numQuery = trimmed.toIntOrNull()
        return surahs.filter { s ->
            val enName = ENGLISH_SURAH_NAMES.getOrElse(s.id - 1) { "" }.lowercase()
            (numQuery != null && (s.id == numQuery || numQuery in s.startPage..s.endPage)) ||
                s.normalizedName.contains(norm) ||
                s.nameArabic.contains(trimmed) ||
                enName.contains(lower)
        }
    }

    fun searchVerses(query: String, limit: Int = 150): List<VerseData> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()

        // Support "2:255" or "2 255" direct key search
        val keyMatch = Regex("""^(\d{1,3})\s*[:/\s]\s*(\d{1,3})$""").matchEntire(trimmed)
        if (keyMatch != null) {
            val sid = keyMatch.groupValues[1].toIntOrNull()
            val vid = keyMatch.groupValues[2].toIntOrNull()
            if (sid != null && vid != null) {
                val v = versesBySurah[sid]?.find { it.verseNumber == vid }
                if (v != null) return listOf(v)
            }
        }

        val norm = normalizeArabic(trimmed)
        if (norm.isEmpty()) return emptyList()

        val results = ArrayList<VerseData>()
        for (v in allVerses) {
            if (v.normalizedText.contains(norm) || v.uthmaniText.contains(trimmed)) {
                results.add(v)
                if (results.size >= limit) break
            }
        }
        return results
    }

    // Persistence: App Language ("system", "ar", "en")
    fun getAppLanguage(): String {
        return prefs.getString("app_language", "system") ?: "system"
    }

    fun saveAppLanguage(langCode: String) {
        prefs.edit().putString("app_language", langCode).apply()
    }

    // Persistence: Theme (OLED, Dark, Sepia, Light)
    fun getAppTheme(): String {
        return prefs.getString("app_theme", "oled") ?: "oled"
    }

    fun saveAppTheme(themeId: String) {
        prefs.edit().putString("app_theme", themeId).apply()
    }

    // Persistence: Design Style (Material 3 Expressive vs Classic Minimal)
    fun getDesignStyle(): String {
        return prefs.getString("design_style", "m3_expressive") ?: "m3_expressive"
    }

    fun saveDesignStyle(style: String) {
        prefs.edit().putString("design_style", style).apply()
    }

    // Persistence: Tajweed Coloring vs Normal Uniform Coloring
    fun isTajweedEnabled(): Boolean {
        return prefs.getBoolean("tajweed_enabled", true)
    }

    fun saveTajweedEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("tajweed_enabled", enabled).apply()
    }

    // Persistence: Font Size & Auto-Scroll Speed
    fun getFontSizeSp(): Float {
        return prefs.getFloat("font_size_sp", 30f).coerceIn(18f, 64f)
    }

    fun saveFontSizeSp(sizeSp: Float) {
        prefs.edit().putFloat("font_size_sp", sizeSp.coerceIn(18f, 64f)).apply()
    }

    fun getAutoScrollSpeed(): Float {
        return prefs.getFloat("auto_scroll_speed", 1.5f).coerceIn(0.25f, 8.0f)
    }

    fun saveAutoScrollSpeed(speed: Float) {
        prefs.edit().putFloat("auto_scroll_speed", speed.coerceIn(0.25f, 8.0f)).apply()
    }

    // Persistence: Local AI Voice Recitation Tracking (Tilawa v2 Full)
    fun isVoiceFollowEnabled(): Boolean {
        return prefs.getBoolean("voice_follow_enabled", false)
    }

    fun saveVoiceFollowEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("voice_follow_enabled", enabled).apply()
    }

    /** While following the voice: when the reader reaches the last words of the surah, open the next surah (on by default). */
    fun isAutoNextSurahEnabled(): Boolean = prefs.getBoolean("voice_auto_next_surah", true)
    fun saveAutoNextSurahEnabled(enabled: Boolean) { prefs.edit().putBoolean("voice_auto_next_surah", enabled).apply() }

    /** Show 0-9 digits even in the Arabic interface (off by default). */
    fun isWesternDigits(): Boolean = prefs.getBoolean("western_digits", false)
    fun saveWesternDigits(enabled: Boolean) { prefs.edit().putBoolean("western_digits", enabled).apply() }

    /** Keep the voice tracker following the recitation when the app is in the background (off by default). */
    fun isBackgroundTracking(): Boolean = prefs.getBoolean("voice_background_tracking", false)
    fun saveBackgroundTracking(enabled: Boolean) { prefs.edit().putBoolean("voice_background_tracking", enabled).apply() }

    fun isVoiceMistakesEnabled(): Boolean {
        return prefs.getBoolean("voice_mistakes_enabled", false)
    }

    fun saveVoiceMistakesEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("voice_mistakes_enabled", enabled).apply()
    }

    fun getVoiceHighlightOpacity(): Float {
        return prefs.getFloat("voice_highlight_opacity", 0.40f).coerceIn(0.15f, 1.0f)
    }

    fun saveVoiceHighlightOpacity(opacity: Float) {
        prefs.edit().putFloat("voice_highlight_opacity", opacity.coerceIn(0.15f, 1.0f)).apply()
    }

    fun isVoiceVibrateEnabled(): Boolean {
        return prefs.getBoolean("voice_vibrate_enabled", false)
    }

    fun saveVoiceVibrateEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("voice_vibrate_enabled", enabled).apply()
    }

    fun getVoiceVibrateStrength(): Float {
        return prefs.getFloat("voice_vibrate_strength", 0.65f).coerceIn(0.15f, 1.0f)
    }

    fun saveVoiceVibrateStrength(strength: Float) {
        prefs.edit().putFloat("voice_vibrate_strength", strength.coerceIn(0.15f, 1.0f)).apply()
    }

    // Persistence: Last Read Position
    fun getLastReadPosition(): Pair<Int, Int>? {
        val sid = prefs.getInt("last_surah_id", 0)
        val vid = prefs.getInt("last_verse_num", 1)
        if (sid !in 1..114) return null
        return Pair(sid, vid)
    }

    /** When the last-read position was last changed (ms). 1 for positions saved before sync existed: any real change wins. */
    private fun getLastReadTs(): Long {
        val t = prefs.getLong("last_read_ts", 0L)
        if (t > 0L) return t
        return if (getLastReadPosition() != null) 1L else 0L
    }

    fun saveLastReadPosition(surahId: Int, verseNumber: Int) {
        if (surahId !in 1..114) return
        prefs.edit()
            .putInt("last_surah_id", surahId)
            .putInt("last_verse_num", verseNumber.coerceAtLeast(1))
            .putLong("last_read_ts", System.currentTimeMillis())
            .apply()
        markDirty("d")
        notifyLocalChange()
    }

    fun commitLastReadPosition(surahId: Int, verseNumber: Int) {
        if (surahId !in 1..114) return
        prefs.edit()
            .putInt("last_surah_id", surahId)
            .putInt("last_verse_num", verseNumber.coerceAtLeast(1))
            .putLong("last_read_ts", System.currentTimeMillis())
            .commit()
        markDirty("d")
        notifyLocalChange()
    }

    /** A bookmark, or a dated tombstone of a removed one (so the removal reaches the other devices). */
    private data class BookmarkRecord(val surahId: Int, val verseNumber: Int, val timestamp: Long, val deleted: Boolean, val src: String = "") {
        val verseKey: String get() = "$surahId:$verseNumber"
    }

    // Persistence: Bookmarks
    private fun readBookmarkRecords(): List<BookmarkRecord> {
        val raw = prefs.getString("bookmarks_v2", "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split(';').mapNotNull { token ->
            val p = token.split(',')
            if (p.size >= 3) {
                val s = p[0].toIntOrNull()
                val v = p[1].toIntOrNull()
                val t = p[2].toLongOrNull()
                if (s != null && v != null && t != null && s in 1..114 && v >= 1) {
                    BookmarkRecord(s, v, t, p.getOrNull(3) == "1", p.getOrNull(4).orEmpty())
                } else null
            } else null
        }
    }

    private fun writeBookmarkRecords(list: Collection<BookmarkRecord>) {
        val cutoff = System.currentTimeMillis() - TOMBSTONE_MAX_AGE_MS
        val serialized = list
            .filter { !it.deleted || it.timestamp > cutoff }
            .sortedByDescending { it.timestamp }
            .joinToString(";") { "${it.surahId},${it.verseNumber},${it.timestamp},${if (it.deleted) 1 else 0},${it.src}" }
        prefs.edit().putString("bookmarks_v2", serialized).apply()
    }

    fun getBookmarks(): List<BookmarkEntry> {
        return readBookmarkRecords()
            .filter { !it.deleted }
            .map { BookmarkEntry(it.surahId, it.verseNumber, it.timestamp, it.src) }
            .sortedByDescending { it.timestamp }
    }

    fun isBookmarked(surahId: Int, verseNumber: Int): Boolean {
        return getBookmarks().any { it.surahId == surahId && it.verseNumber == verseNumber }
    }

    fun toggleBookmark(surahId: Int, verseNumber: Int): Boolean {
        val all = readBookmarkRecords()
        val key = "$surahId:$verseNumber"
        val wasLive = all.any { it.verseKey == key && !it.deleted }
        val rest = all.filter { it.verseKey != key }.toMutableList()
        rest.add(BookmarkRecord(surahId, verseNumber, System.currentTimeMillis(), deleted = wasLive, src = SOURCE))
        writeBookmarkRecords(rest)
        markDirty("b:${surahId}_$verseNumber")
        notifyLocalChange()
        return !wasLive
    }

    fun removeBookmark(surahId: Int, verseNumber: Int) {
        val all = readBookmarkRecords()
        val key = "$surahId:$verseNumber"
        if (all.none { it.verseKey == key && !it.deleted }) return
        val rest = all.filter { it.verseKey != key }.toMutableList()
        rest.add(BookmarkRecord(surahId, verseNumber, System.currentTimeMillis(), deleted = true, src = SOURCE))
        writeBookmarkRecords(rest)
        markDirty("b:${surahId}_$verseNumber")
        notifyLocalChange()
    }

    // --- Automatic reading history (see ReadingLogCore) ---
    private var readingLogCache: List<ReadingSession>? = null
    /** The session this process is extending (null until the first verse is credited). */
    private var activeReadingSessionId: String? = null

    private fun readReadingLog(): List<ReadingSession> {
        readingLogCache?.let { return it }
        val raw = prefs.getString("reading_log_v1", "") ?: ""
        val list = if (raw.isBlank()) emptyList() else raw.split(';').mapNotNull { token ->
            val p = token.split(',')
            if (p.size >= 6) {
                val surah = p[1].toIntOrNull(); val from = p[2].toIntOrNull(); val to = p[3].toIntOrNull()
                val st = p[4].toLongOrNull(); val en = p[5].toLongOrNull()
                if (p[0].isNotEmpty() && surah != null && from != null && to != null && st != null && en != null && surah in 1..114 && from >= 1 && to >= from) {
                    ReadingSession(p[0], surah, from, to, st, en, p.getOrNull(6) == "1", p.getOrNull(7).orEmpty())
                } else null
            } else null
        }
        readingLogCache = list
        return list
    }

    private fun writeReadingLog(list: List<ReadingSession>) {
        readingLogCache = list
        val serialized = list.joinToString(";") {
            "${it.id},${it.surah},${it.from},${it.to},${it.startMs},${it.endMs},${if (it.deleted) 1 else 0},${it.src}"
        }
        prefs.edit().putString("reading_log_v1", serialized).apply()
    }

    /** The reading history, newest first. */
    @Synchronized
    fun getReadingSessions(): List<ReadingSession> = ReadingLogCore.live(readReadingLog())

    /** [verse] of [surahId] was read (it stayed in front of the reader long enough). Called by the reader. */
    @Synchronized
    fun recordReading(surahId: Int, verse: Int, startHint: Int? = null) {
        if (surahId !in 1..114 || verse < 1) return
        val now = System.currentTimeMillis()
        val (updated, id) = ReadingLogCore.credit(
            readReadingLog(), activeReadingSessionId, surahId, verse, now,
            newId = { java.lang.Long.toString(now, 36) + java.lang.Integer.toString((Math.random() * 1296).toInt(), 36).padStart(2, '0') },
            startHint = startHint,
            src = SOURCE
        )
        activeReadingSessionId = id
        writeReadingLog(ReadingLogCore.prune(updated, now))
        markDirty("s:$id")
        notifyLocalChange()
    }

    @Synchronized
    fun deleteReadingSession(id: String) {
        writeReadingLog(ReadingLogCore.delete(readReadingLog(), id, System.currentTimeMillis()))
        if (activeReadingSessionId == id) activeReadingSessionId = null
        markDirty("s:$id")
        notifyLocalChange()
    }

    @Synchronized
    fun clearReadingLog() {
        val before = readReadingLog()
        writeReadingLog(ReadingLogCore.clearAll(before, System.currentTimeMillis()))
        activeReadingSessionId = null
        before.forEach { markDirty("s:${it.id}") }
        notifyLocalChange()
    }

    /**
     * One record per bookmark out of all the copies there are (this device's and the cloud's). A removal removes the
     * bookmark unless it was added again after it; when several copies are alive, the oldest one stands (the original
     * time and the device it was first added on). The result does not depend on the order the copies are merged in.
     */
    private fun resolveBookmarks(all: Collection<BookmarkRecord>, now: Long): List<BookmarkRecord> {
        val cutoff = now - TOMBSTONE_MAX_AGE_MS
        val out = ArrayList<BookmarkRecord>()
        for ((_, copies) in all.groupBy { it.verseKey }) {
            val lastRemoval = copies.filter { it.deleted }.maxByOrNull { it.timestamp }
            val alive = copies.filter { !it.deleted && (lastRemoval == null || it.timestamp > lastRemoval.timestamp) }
            val pick = when {
                alive.isNotEmpty() -> alive.minWithOrNull(compareBy<BookmarkRecord> { it.timestamp }.thenBy { if (it.src.isEmpty()) 1 else 0 })
                else -> lastRemoval
            }
            if (pick != null && (!pick.deleted || pick.timestamp > cutoff)) out.add(pick)
        }
        return out
    }

    // --- Where this reading position came from, and the other device's position (from the cloud) ---
    /** The last position of the other device (web, when this is the Android app): (surah, verse, when it was read). */
    fun getOtherLastRead(): Triple<Int, Int, Long>? {
        val p = (prefs.getString("other_last_read", "") ?: "").split(',')
        if (p.size < 3) return null
        val s = p[0].toIntOrNull(); val v = p[1].toIntOrNull(); val t = p[2].toLongOrNull()
        return if (s != null && v != null && t != null && s in 1..114 && v >= 1) Triple(s, v, t) else null
    }

    private fun saveOtherLastRead(v: Triple<Int, Int, Long>?) {
        prefs.edit().putString("other_last_read", if (v == null) "" else "${v.first},${v.second},${v.third}").commit()
    }

    // --- Delta sync with the cloud: one record per reading / bookmark / device position, only changes travel ---
    private val dirty = LinkedHashSet<String>()
    private var dirtyLoaded = false

    private fun loadDirty() {
        if (dirtyLoaded) return
        dirtyLoaded = true
        (prefs.getString("sync_dirty", "") ?: "").split(';').filter { it.isNotEmpty() }.forEach { dirty.add(it) }
    }

    private fun saveDirty() { prefs.edit().putString("sync_dirty", dirty.joinToString(";")).apply() }

    @Synchronized private fun markDirty(token: String) {
        loadDirty()
        if (dirty.add(token)) saveDirty()
    }

    /** Whether the cloud is synced automatically (the default) or only when the user taps "Sync now". */
    fun isAutoSyncEnabled(): Boolean = prefs.getBoolean("cloud_auto_sync", true)
    fun setAutoSyncEnabled(enabled: Boolean) { prefs.edit().putBoolean("cloud_auto_sync", enabled).apply() }

    /** Cloud time (nanoseconds since 1970) of the newest change already pulled; only newer ones are pulled next time. */
    fun getSyncCursor(): Long = prefs.getLong("sync_cursor_ns", 0L)
    fun setSyncCursor(ns: Long) { prefs.edit().putLong("sync_cursor_ns", ns).apply() }

    @Synchronized fun getPendingCount(): Int { loadDirty(); return dirty.size }

    /** Everything that is on this device is sent once (data from before delta sync, or imported from the old cloud copy). */
    @Synchronized fun markEverythingDirty() {
        loadDirty()
        readReadingLog().forEach { dirty.add("s:${it.id}") }
        readBookmarkRecords().forEach { dirty.add("b:${it.surahId}_${it.verseNumber}") }
        if (getLastReadPosition() != null) dirty.add("d")
        saveDirty()
    }

    fun isLegacyMigrated(uid: String): Boolean = prefs.getBoolean("legacy_migrated_$uid", false)
    fun setLegacyMigrated(uid: String) { prefs.edit().putBoolean("legacy_migrated_$uid", true).apply() }
    fun isDeltaInitialized(): Boolean = prefs.getBoolean("delta_init", false)
    fun setDeltaInitialized() { prefs.edit().putBoolean("delta_init", true).apply() }

    @Synchronized fun getPendingChanges(): PendingChanges {
        loadDirty()
        val sessions = readReadingLog().filter { "s:${it.id}" in dirty }
        val bookmarks = readBookmarkRecords().filter { "b:${it.surahId}_${it.verseNumber}" in dirty }
            .map { BookmarkSync(it.surahId, it.verseNumber, it.timestamp, it.deleted, it.src) }
        val device = if ("d" in dirty) getLastReadPosition()?.let { DevicePos(SOURCE, it.first, it.second, getLastReadTs()) } else null
        return PendingChanges(sessions, bookmarks, device)
    }

    /** These were stored in the cloud: they are no longer pending (unless they changed again meanwhile). */
    @Synchronized fun markPushed(p: PendingChanges) {
        loadDirty()
        val sess = readReadingLog().associateBy { it.id }
        p.sessions.forEach { if (sess[it.id] == it) dirty.remove("s:${it.id}") }
        val bms = readBookmarkRecords().associateBy { "${it.surahId}_${it.verseNumber}" }
        p.bookmarks.forEach {
            val cur = bms[it.id]
            if (cur != null && cur.timestamp == it.ts && cur.deleted == it.deleted && cur.src == it.src) dirty.remove("b:${it.id}")
        }
        p.device?.let { d ->
            val pos = getLastReadPosition()
            if (pos != null && pos.first == d.surah && pos.second == d.verse && getLastReadTs() == d.ts) dirty.remove("d")
        }
        saveDirty()
        notifyPendingChanged()
    }

    /** Merges what was pulled from the cloud into this device. Returns whether anything on this device changed. */
    @Synchronized fun applyPulled(sessions: List<ReadingSession>, bookmarks: List<BookmarkSync>, devices: List<DevicePos>): Boolean {
        val now = System.currentTimeMillis()
        var changed = false
        if (sessions.isNotEmpty()) {
            val local = readReadingLog()
            val merged = ReadingLogCore.merge(local, sessions, now)
            if (ReadingLogCore.signature(merged) != ReadingLogCore.signature(ReadingLogCore.prune(local, now))) {
                writeReadingLog(merged); changed = true
            }
            val byId = merged.associateBy { it.id }
            for (r in sessions) { val m = byId[r.id]; if (m != null && m != r) markDirty("s:${r.id}") } // this device's version is newer
        }
        if (bookmarks.isNotEmpty()) {
            val local = readBookmarkRecords()
            val remote = bookmarks.map { BookmarkRecord(it.surah, it.verse, it.ts, it.deleted, it.src) }
            val resolved = resolveBookmarks(local + remote, now)
            fun sig(l: Collection<BookmarkRecord>) = l.map { "${it.verseKey}|${it.timestamp}|${if (it.deleted) 1 else 0}|${it.src}" }.sorted()
            if (sig(resolved) != sig(local)) { writeBookmarkRecords(resolved); changed = true }
            val byKey = resolved.associateBy { it.verseKey }
            for (r in remote) { val m = byKey[r.verseKey]; if (m != null && m != r) markDirty("b:${r.surahId}_${r.verseNumber}") }
        }
        for (d in devices) {
            if (d.surah !in 1..114 || d.verse < 1) continue
            if (d.src == SOURCE) {
                val localTs = getLastReadTs()
                if (d.ts > localTs) {
                    prefs.edit().putInt("last_surah_id", d.surah).putInt("last_verse_num", d.verse).putLong("last_read_ts", d.ts).commit()
                    changed = true
                } else if (d.ts < localTs) markDirty("d")
            } else {
                val cur = getOtherLastRead()
                if (cur == null || d.ts > cur.third) { saveOtherLastRead(Triple(d.surah, d.verse, d.ts)); changed = true }
            }
        }
        if (changed) remoteAppliedListeners.forEach { it() }
        return changed
    }

    private val pendingListeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    fun addPendingListener(cb: () -> Unit) { pendingListeners.add(cb) }
    private fun notifyPendingChanged() { pendingListeners.forEach { it() } }

    // --- Change notifications (cloud sync) ---
    private val localChangeListeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    private val remoteAppliedListeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    /** Called after the user changes the last-read position or a bookmark on this device. */
    fun addLocalChangeListener(cb: () -> Unit) { localChangeListeners.add(cb) }

    /** Called (from any thread) after data from another device was merged into this one. */
    fun addRemoteAppliedListener(cb: () -> Unit) { remoteAppliedListeners.add(cb) }

    private fun notifyLocalChange() {
        localChangeListeners.forEach { it() }
        notifyPendingChanged()
    }

    fun generateBackupFileName(): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        return "Quran-Tajweed_$stamp.xml"
    }

    /** The backup XML. [forCloud] adds removed-bookmark tombstones, which the cloud copy needs to sync removals. */
    private fun buildXml(appVersion: String, forCloud: Boolean): String {
        val exportedAt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val lastRead = getLastReadPosition()
        val records = readBookmarkRecords().filter { forCloud || !it.deleted }.sortedByDescending { it.timestamp }
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<quran_tajweed_backup app=\"Quran Tajweed\" appArabic=\"القرآن الكريم بالتجويد الملون\" package=\"com.qurantajweed.app\" version=\"")
            .append(escapeXmlAttr(appVersion))
            .append("\" format=\"2\" exportedAt=\"")
            .append(escapeXmlAttr(exportedAt))
            .append("\">\n")

        if (lastRead != null) {
            val sName = surahMap[lastRead.first]?.nameArabic ?: ""
            sb.append("  <lastRead src=\"").append(SOURCE).append("\" surah=\"").append(lastRead.first)
                .append("\" surahName=\"").append(escapeXmlAttr(sName))
                .append("\" verse=\"").append(lastRead.second)
                .append("\" updatedAt=\"").append(getLastReadTs()).append("\" />\n")
        }
        val other = getOtherLastRead()
        if (forCloud && other != null) {
            sb.append("  <lastRead src=\"").append(Sources.other(SOURCE)).append("\" surah=\"").append(other.first)
                .append("\" verse=\"").append(other.second).append("\" updatedAt=\"").append(other.third).append("\" />\n")
        }

        sb.append("  <bookmarks count=\"").append(records.count { !it.deleted }).append("\">\n")
        for (bm in records) {
            val sName = surahMap[bm.surahId]?.nameArabic ?: ""
            sb.append("    <bookmark surah=\"").append(bm.surahId)
                .append("\" surahName=\"").append(escapeXmlAttr(sName))
                .append("\" verse=\"").append(bm.verseNumber)
                .append("\" timestamp=\"").append(bm.timestamp).append("\"")
            if (bm.src.isNotEmpty()) sb.append(" o=\"").append(bm.src).append("\"")
            if (bm.deleted) sb.append(" deleted=\"1\"")
            sb.append(" />\n")
        }
        sb.append("  </bookmarks>\n")
        val sessions = readReadingLog().filter { forCloud || !it.deleted }.sortedByDescending { it.startMs }
        sb.append("  <readingLog count=\"").append(sessions.count { !it.deleted }).append("\">\n")
        for (r in sessions) {
            sb.append("    <s i=\"").append(r.id).append("\" r=\"").append(r.surah).append("\" f=\"").append(r.from)
                .append("\" t=\"").append(r.to).append("\" a=\"").append(r.startMs).append("\" e=\"").append(r.endMs).append("\"")
            if (r.src.isNotEmpty()) sb.append(" o=\"").append(r.src).append("\"")
            if (r.deleted) sb.append(" d=\"1\"")
            sb.append(" />\n")
        }
        sb.append("  </readingLog>\n")
        sb.append("</quran_tajweed_backup>\n")
        return sb.toString()
    }

    fun exportReadingHistoryXml(appVersion: String = BuildConfig.VERSION_NAME): String = buildXml(appVersion, forCloud = false)

    /** The XML kept in the user's cloud copy. */
    fun exportCloudXml(): String = buildXml(BuildConfig.VERSION_NAME, forCloud = true)

    private class ParsedBackup(val lastReads: Map<String, Triple<Int, Int, Long>>, val bookmarks: List<BookmarkRecord>, val sessions: List<ReadingSession>)

    private fun parseBackupXml(xmlContent: String): ParsedBackup {
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(xmlContent))
        val lastReads = HashMap<String, Triple<Int, Int, Long>>()
        val bookmarks = ArrayList<BookmarkRecord>()
        val sessions = ArrayList<ReadingSession>()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "lastRead" -> {
                        val s = parser.getAttributeValue(null, "surah")?.toIntOrNull()
                        val v = parser.getAttributeValue(null, "verse")?.toIntOrNull()
                        val ts = parser.getAttributeValue(null, "updatedAt")?.toLongOrNull()
                        if (s != null && v != null && s in 1..114 && v >= 1) {
                            lastReads[parser.getAttributeValue(null, "src").orEmpty()] = Triple(s, v, if (ts != null && ts > 0L) ts else 1L)
                        }
                    }
                    "s" -> {
                        val id = parser.getAttributeValue(null, "i")
                        val r = parser.getAttributeValue(null, "r")?.toIntOrNull()
                        val f = parser.getAttributeValue(null, "f")?.toIntOrNull()
                        val t = parser.getAttributeValue(null, "t")?.toIntOrNull()
                        val a = parser.getAttributeValue(null, "a")?.toLongOrNull()
                        val e = parser.getAttributeValue(null, "e")?.toLongOrNull()
                        val d = parser.getAttributeValue(null, "d") == "1"
                        if (!id.isNullOrEmpty() && r != null && f != null && t != null && a != null && e != null && r in 1..114 && f >= 1 && t >= f) {
                            sessions.add(ReadingSession(id, r, f, t, a, e, d, parser.getAttributeValue(null, "o").orEmpty()))
                        }
                    }
                    "bookmark" -> {
                        val s = parser.getAttributeValue(null, "surah")?.toIntOrNull()
                        val v = parser.getAttributeValue(null, "verse")?.toIntOrNull()
                        val ts = parser.getAttributeValue(null, "timestamp")?.toLongOrNull() ?: System.currentTimeMillis()
                        val deleted = parser.getAttributeValue(null, "deleted") == "1"
                        if (s != null && v != null && s in 1..114 && v >= 1) {
                            bookmarks.add(BookmarkRecord(s, v, ts, deleted, parser.getAttributeValue(null, "o").orEmpty()))
                        }
                    }
                }
            }
            event = parser.next()
        }
        return ParsedBackup(lastReads, bookmarks, sessions)
    }

    /** Restores lastRead and bookmarks from an exported XML backup. Returns (restoredLastRead, bookmarkCount). */
    fun importReadingHistoryXml(xmlContent: String): Pair<Pair<Int, Int>?, Int> {
        val parsed = parseBackupXml(xmlContent)
        val imported = parsed.bookmarks.filter { !it.deleted }
        val ownLast = parsed.lastReads[SOURCE] ?: parsed.lastReads[""]
        val restoredLastRead = ownLast?.let { Pair(it.first, it.second) }
        if (restoredLastRead != null) {
            commitLastReadPosition(restoredLastRead.first, restoredLastRead.second)
        }
        if (imported.isNotEmpty()) {
            val now = System.currentTimeMillis()
            val local = readBookmarkRecords()
            val localByKey = local.associateBy { it.verseKey }
            // A bookmark removed after the backup was made is brought back by restoring it (as added now).
            val restored = imported.map { bm ->
                val removed = localByKey[bm.verseKey]
                if (removed != null && removed.deleted && removed.timestamp >= bm.timestamp) bm.copy(timestamp = now) else bm
            }
            writeBookmarkRecords(resolveBookmarks(local + restored, now))
        }
        val importedSessions = parsed.sessions.filter { !it.deleted }
        if (importedSessions.isNotEmpty()) {
            synchronized(this) { writeReadingLog(ReadingLogCore.merge(readReadingLog(), importedSessions, System.currentTimeMillis())) }
        }
        notifyLocalChange()
        return Pair(restoredLastRead, imported.size)
    }

    /**
     * Merges the cloud copy into this device (the newest change to each bookmark / the last-read position wins).
     * Returns (changedLocal, needsPush): whether this device changed, and whether the cloud copy must be updated.
     */
    fun mergeCloudXml(remoteXml: String?): Pair<Boolean, Boolean> {
        val remote = if (remoteXml != null) parseBackupXml(remoteXml) else ParsedBackup(emptyMap(), emptyList(), emptyList())
        val nowMs = System.currentTimeMillis()

        // Bookmarks: one resolved record per bookmark out of this device's and the cloud's copies
        val localRecords = readBookmarkRecords()
        val merged = resolveBookmarks(localRecords + remote.bookmarks, nowMs)

        // Last positions: this device's own and the other device's, each kept apart; the newest of each wins
        val localPos = getLastReadPosition()
        val localTs = getLastReadTs()
        val localOwn = localPos?.let { Triple(it.first, it.second, localTs) }
        var own = localOwn
        remote.lastReads[SOURCE]?.let { r -> if (own == null || r.third > own!!.third) own = r }
        val localOther = getOtherLastRead()
        var other = localOther
        remote.lastReads[Sources.other(SOURCE)]?.let { r -> if (other == null || r.third > other!!.third) other = r }

        // Reading history
        val localSessions = synchronized(this) { readReadingLog() }
        val mergedSessions = ReadingLogCore.merge(localSessions, remote.sessions, nowMs)
        val remoteSessionsPruned = ReadingLogCore.prune(remote.sessions, nowMs)

        fun sig(list: Collection<BookmarkRecord>) =
            list.map { "${it.verseKey}|${it.timestamp}|${if (it.deleted) 1 else 0}|${it.src}" }.sorted().joinToString(";")
        fun lastSig(l: Triple<Int, Int, Long>?) = if (l == null) "" else "${l.first}:${l.second}@${l.third}"

        val changedLocal = sig(merged) != sig(localRecords) ||
            lastSig(own) != lastSig(localOwn) || lastSig(other) != lastSig(localOther) ||
            ReadingLogCore.signature(mergedSessions) != ReadingLogCore.signature(ReadingLogCore.prune(localSessions, nowMs))
        val needsPush = remoteXml == null || sig(merged) != sig(remote.bookmarks) ||
            lastSig(own) != lastSig(remote.lastReads[SOURCE]) || lastSig(other) != lastSig(remote.lastReads[Sources.other(SOURCE)]) ||
            ReadingLogCore.signature(mergedSessions) != ReadingLogCore.signature(remoteSessionsPruned)

        if (changedLocal) {
            writeBookmarkRecords(merged)
            synchronized(this) { writeReadingLog(mergedSessions) }
            own?.let {
                prefs.edit().putInt("last_surah_id", it.first).putInt("last_verse_num", it.second).putLong("last_read_ts", it.third).commit()
            }
            if (lastSig(other) != lastSig(localOther)) saveOtherLastRead(other)
            remoteAppliedListeners.forEach { it() }
        }
        return Pair(changedLocal, needsPush)
    }

    private fun escapeXmlAttr(value: String): String {
        return value
            .replace("&", "&amp;")
            .replace("\"", "&quot;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
    }

    companion object {
        private const val TOMBSTONE_MAX_AGE_MS = 90L * 24 * 3600 * 1000
        /** What this app is, for tagging where a reading / bookmark / position was made. */
        const val SOURCE = Sources.ANDROID

        fun normalizeArabic(input: String): String {
            val sb = StringBuilder(input.length)
            for (ch in input) {
                when (ch) {
                    // Strip tashkeel / harakat / Quranic annotation marks / tatweel
                    in '\u0610'..'\u061A',
                    in '\u064B'..'\u065F',
                    '\u0670', // dagger alif
                    in '\u06D6'..'\u06ED',
                    '\u0640' -> {
                        // skip
                    }
                    // Normalize Alif variants to bare Alif 'ا'
                    'أ', 'إ', 'آ', 'ٱ' -> sb.append('ا')
                    // Normalize Taa Marbuta to Haa (optional, helps flexible search) or keep distinct
                    'ؤ' -> sb.append('و')
                    'ئ', 'ى' -> sb.append('ي')
                    else -> sb.append(ch)
                }
            }
            return sb.toString().lowercase().trim()
        }

        private val ARABIC_DIGITS = charArrayOf('٠', '١', '٢', '٣', '٤', '٥', '٦', '٧', '٨', '٩')

        fun toArabicDigits(num: Int): String {
            val s = num.toString()
            if (UiPrefs.westernDigits) return s
            val sb = StringBuilder(s.length)
            for (c in s) {
                if (c in '0'..'9') {
                    sb.append(ARABIC_DIGITS[c - '0'])
                } else {
                    sb.append(c)
                }
            }
            return sb.toString()
        }
    }
}
