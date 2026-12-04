package com.qurantajweed.app

/** One reading session: an unbroken stretch of verses read in one surah. */
data class ReadingSession(
    val id: String,
    val surah: Int,
    /** First and last verse read in this session (inclusive). */
    val from: Int,
    val to: Int,
    /** When the first verse of the session was read / when the last one was. */
    val startMs: Long,
    val endMs: Long,
    /** A removed entry, kept (dated) so that the removal reaches the other devices. */
    val deleted: Boolean = false,
    /** Where it was read: [Sources.ANDROID], [Sources.WEB], or empty when unknown (written by an older version). */
    val src: String = ""
)

/** The devices a reading, a bookmark or a last position can come from. */
object Sources {
    const val ANDROID = "a"
    const val WEB = "w"
    fun other(src: String) = if (src == ANDROID) WEB else ANDROID
}

/** One row of the history page: readings of one surah that join up, shown as a single connected part. */
data class HistoryRow(
    val ids: List<String>,
    val surah: Int,
    val from: Int,
    val to: Int,
    /** When the first / the last verse of the row was read (original reading time, not sync time). */
    val startMs: Long,
    val endMs: Long,
    val sources: List<String>,
    /** The separate readings this row joins (each keeps its own original time and source). */
    val parts: List<ReadingSession> = emptyList()
) {
    /** When the most recent of the joined readings happened (where the reader stopped last). */
    val lastMs: Long get() = parts.maxOfOrNull { it.startMs } ?: startMs
}

/**
 * The automatic reading history (pure logic, no Android): which verses were read and when.
 *
 * A verse counts as read once it has been the verse in front of the reader for [MIN_DWELL_MS]; verses only scrolled
 * past do not. Reading continues one session while the reader stays in the same surah near the verses already read
 * ([CONTINUITY_GAP] verses) and does not stop for more than [SESSION_IDLE_MS]. Jumping to another surah, or far away inside
 * the same one, starts a new session. The history is independent of bookmarks and of the "last position" marker.
 */
object ReadingLogCore {
    const val MIN_DWELL_MS = 3_000L
    const val SESSION_IDLE_MS = 10 * 60_000L
    /** A screen shows several verses, so scrolling a page at a time moves the verse in front of the reader by about this many. */
    const val CONTINUITY_GAP = 12
    const val MAX_LIVE_SESSIONS = 8_000
    const val TOMBSTONE_MAX_AGE_MS = 90L * 24 * 3600 * 1000

    /** A new session may begin at the topmost verse on screen (not just the one in the middle), up to this far back. */
    const val START_HINT_MAX_BACK = 6

    /**
     * Credits [verse] of [surah] as read at [now]; returns the new list and the id of the session it went into.
     * [startHint]: the topmost verse on screen; a session that starts here begins at it (the reader read from the top).
     */
    fun credit(
        list: List<ReadingSession>,
        activeId: String?,
        surah: Int,
        verse: Int,
        now: Long,
        newId: () -> String,
        startHint: Int? = null,
        src: String = ""
    ): Pair<List<ReadingSession>, String> {
        val active = if (activeId == null) null else list.firstOrNull { it.id == activeId && !it.deleted }
        val continues = active != null && active.surah == surah &&
            verse >= active.from - CONTINUITY_GAP && verse <= active.to + CONTINUITY_GAP &&
            now - active.endMs <= SESSION_IDLE_MS
        if (continues && active != null) {
            val updated = active.copy(from = minOf(active.from, verse), to = maxOf(active.to, verse), endMs = maxOf(active.endMs, now))
            return Pair(list.map { if (it.id == active.id) updated else it }, active.id)
        }
        val first = if (startHint != null && startHint >= 1 && startHint <= verse && verse - startHint <= START_HINT_MAX_BACK) startHint else verse
        val created = ReadingSession(newId(), surah, first, verse, now, now, src = src)
        return Pair(list + created, created.id)
    }

    /** Removes one entry (as a dated tombstone, newer than any change the entry had). */
    fun delete(list: List<ReadingSession>, id: String, now: Long): List<ReadingSession> =
        list.map { if (it.id == id && !it.deleted) it.copy(deleted = true, endMs = maxOf(it.endMs + 1, now)) else it }

    fun clearAll(list: List<ReadingSession>, now: Long): List<ReadingSession> =
        list.map { if (!it.deleted) it.copy(deleted = true, endMs = maxOf(it.endMs + 1, now)) else it }

    /** Union by id; for the same id the newest change wins (a removal wins a tie). Old tombstones and overflow are dropped. */
    fun merge(a: List<ReadingSession>, b: List<ReadingSession>, now: Long): List<ReadingSession> {
        val byId = HashMap<String, ReadingSession>()
        for (s in a + b) {
            val cur = byId[s.id]
            if (cur == null || s.endMs > cur.endMs || (s.endMs == cur.endMs && ((s.deleted && !cur.deleted) || (cur.src.isEmpty() && s.src.isNotEmpty())))) byId[s.id] = s
        }
        return prune(byId.values.toList(), now)
    }

    fun prune(list: List<ReadingSession>, now: Long): List<ReadingSession> {
        val cutoff = now - TOMBSTONE_MAX_AGE_MS
        val live = list.filter { !it.deleted }.sortedByDescending { it.endMs }.take(MAX_LIVE_SESSIONS)
        val tombs = list.filter { it.deleted && it.endMs > cutoff }
        return (live + tombs).sortedByDescending { it.startMs }
    }

    /** Live entries, newest first. */
    fun live(list: List<ReadingSession>): List<ReadingSession> =
        list.filter { !it.deleted }.sortedByDescending { it.startMs }

    fun signature(list: Collection<ReadingSession>): String =
        list.map { "${it.id}|${it.surah}|${it.from}|${it.to}|${it.startMs}|${it.endMs}|${if (it.deleted) 1 else 0}|${it.src}" }.sorted().joinToString(";")

    private fun dayOf(ms: Long): Int {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = ms }
        return c.get(java.util.Calendar.YEAR) * 1000 + c.get(java.util.Calendar.DAY_OF_YEAR)
    }

    /**
     * The rows of the history page. Every reading stays a separate record (with its own source and original time);
     * only the display joins readings of the same surah, read on the same (local) day, whose verses touch or overlap,
     * whichever device they were read on. Rows are ordered by the original reading time, newest first.
     */
    fun group(sessions: List<ReadingSession>): List<HistoryRow> {
        val rows = ArrayList<HistoryRow>()
        for ((_, ofSurah) in sessions.filter { !it.deleted }.groupBy { it.surah }) {
            val open = ArrayList<HistoryRow>() // rows still able to take more readings
            for (s in ofSurah.sortedBy { it.startMs }) {
                val i = open.indexOfLast { dayOf(it.startMs) == dayOf(s.startMs) && s.from <= it.to + 1 && s.to >= it.from - 1 }
                if (i >= 0) {
                    val c = open[i]
                    open[i] = c.copy(
                        ids = c.ids + s.id, from = minOf(c.from, s.from), to = maxOf(c.to, s.to),
                        endMs = maxOf(c.endMs, s.endMs),
                        sources = if (s.src.isNotEmpty() && s.src !in c.sources) c.sources + s.src else c.sources,
                        parts = c.parts + s
                    )
                } else {
                    open.add(HistoryRow(listOf(s.id), s.surah, s.from, s.to, s.startMs, s.endMs,
                        if (s.src.isNotEmpty()) listOf(s.src) else emptyList(), listOf(s)))
                }
            }
            rows.addAll(open)
        }
        return rows.sortedByDescending { it.lastMs }
    }
}

/** A bookmark as it travels to / from the cloud (one record per bookmark; a removed one stays as a dated tombstone). */
data class BookmarkSync(val surah: Int, val verse: Int, val ts: Long, val deleted: Boolean, val src: String) {
    val id: String get() = "${surah}_$verse"
}

/** The last reading position of one device. */
data class DevicePos(val src: String, val surah: Int, val verse: Int, val ts: Long)

/** What changed on this device and has not reached the cloud yet. */
data class PendingChanges(val sessions: List<ReadingSession>, val bookmarks: List<BookmarkSync>, val device: DevicePos?) {
    val count: Int get() = sessions.size + bookmarks.size + (if (device != null) 1 else 0)
}
