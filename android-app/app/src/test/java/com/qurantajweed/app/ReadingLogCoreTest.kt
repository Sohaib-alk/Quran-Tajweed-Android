package com.qurantajweed.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingLogCoreTest {
    private var n = 0
    private fun id() = "id${n++}"
    private val t0 = 1_700_000_000_000L

    @Test fun consecutiveVersesExtendOneSession() {
        var (list, active) = ReadingLogCore.credit(emptyList(), null, 2, 1, t0, ::id)
        for (v in 2..5) { val r = ReadingLogCore.credit(list, active, 2, v, t0 + v * 20_000L, ::id); list = r.first; active = r.second }
        assertEquals(1, list.size)
        assertEquals(2, list[0].surah); assertEquals(1, list[0].from); assertEquals(5, list[0].to)
        assertEquals(t0, list[0].startMs); assertEquals(t0 + 100_000L, list[0].endMs)
    }

    @Test fun aNewSessionStartsAtTheTopVisibleVerse() {
        val (list, _) = ReadingLogCore.credit(emptyList(), null, 2, 4, t0, ::id, startHint = 1)
        assertEquals(1, list[0].from); assertEquals(4, list[0].to)
        // a hint far above the middle verse (a long jump) is ignored
        val (list2, _) = ReadingLogCore.credit(emptyList(), null, 2, 40, t0, ::id, startHint = 1)
        assertEquals(40, list2[0].from)
    }

    @Test fun jumpToAnotherSurahStartsANewSession() {
        var (list, active) = ReadingLogCore.credit(emptyList(), null, 2, 1, t0, ::id)
        for (v in 2..5) { val r = ReadingLogCore.credit(list, active, 2, v, t0 + v * 1000L, ::id); list = r.first; active = r.second }
        for (v in 1..10) { val r = ReadingLogCore.credit(list, active, 3, v, t0 + 60_000L + v * 1000L, ::id); list = r.first; active = r.second }
        val live = ReadingLogCore.live(list)
        assertEquals(2, live.size)
        val a = live.first { it.surah == 2 }; val b = live.first { it.surah == 3 }
        assertEquals(1, a.from); assertEquals(5, a.to)
        assertEquals(1, b.from); assertEquals(10, b.to)
    }

    @Test fun farJumpInsideTheSameSurahStartsANewSession() {
        var (list, active) = ReadingLogCore.credit(emptyList(), null, 2, 1, t0, ::id)
        val r = ReadingLogCore.credit(list, active, 2, 100, t0 + 5_000L, ::id)
        assertEquals(2, r.first.size)
    }

    @Test fun scrollingAPageAtATimeStaysOneSession() {
        var (list, active) = ReadingLogCore.credit(emptyList(), null, 2, 4, t0, ::id, startHint = 1)
        for (v in listOf(11, 18, 25, 32)) { val r = ReadingLogCore.credit(list, active, 2, v, t0 + v * 1000L, ::id); list = r.first; active = r.second }
        assertEquals(1, list.size); assertEquals(1, list[0].from); assertEquals(32, list[0].to)
    }

    @Test fun smallSkipAndReReadingStayInTheSession() {
        var (list, active) = ReadingLogCore.credit(emptyList(), null, 2, 10, t0, ::id)
        var r = ReadingLogCore.credit(list, active, 2, 12, t0 + 1000, ::id); list = r.first; active = r.second   // skipped one verse
        r = ReadingLogCore.credit(list, active, 2, 8, t0 + 2000, ::id); list = r.first; active = r.second        // went back a little
        assertEquals(1, list.size); assertEquals(8, list[0].from); assertEquals(12, list[0].to)
    }

    @Test fun longPauseStartsANewSession() {
        var (list, active) = ReadingLogCore.credit(emptyList(), null, 2, 1, t0, ::id)
        val r = ReadingLogCore.credit(list, active, 2, 2, t0 + ReadingLogCore.SESSION_IDLE_MS + 1, ::id)
        assertEquals(2, r.first.size)
    }

    @Test fun mergeKeepsNewestAndUnionsDevices() {
        val a = listOf(ReadingSession("x", 2, 1, 3, t0, t0 + 10), ReadingSession("y", 3, 1, 1, t0, t0))
        val b = listOf(ReadingSession("x", 2, 1, 6, t0, t0 + 99), ReadingSession("z", 4, 5, 9, t0 + 5, t0 + 9))
        val m = ReadingLogCore.merge(a, b, t0 + 1000)
        assertEquals(3, m.size)
        assertEquals(6, m.first { it.id == "x" }.to)
    }

    @Test fun deletionSyncsAndBeatsTheOlderLiveCopy() {
        val live = listOf(ReadingSession("x", 2, 1, 3, t0, t0 + 10))
        val deleted = ReadingLogCore.delete(live, "x", t0 + 500)
        val m = ReadingLogCore.merge(deleted, live, t0 + 1000)
        assertTrue(ReadingLogCore.live(m).isEmpty())
        assertEquals(1, m.size) // the tombstone is kept so other devices learn about it
        assertFalse(ReadingLogCore.live(ReadingLogCore.merge(live, deleted, t0 + 1000)).isNotEmpty())
    }

    @Test fun clearAllRemovesEverything() {
        val live = listOf(ReadingSession("x", 2, 1, 3, t0, t0), ReadingSession("y", 3, 1, 3, t0, t0))
        assertTrue(ReadingLogCore.live(ReadingLogCore.clearAll(live, t0 + 1)).isEmpty())
    }

    @Test fun oldTombstonesAndOverflowArePruned() {
        val now = t0 + 200L * 24 * 3600 * 1000
        val old = ReadingSession("old", 2, 1, 1, t0, t0, deleted = true)
        val many = (1..ReadingLogCore.MAX_LIVE_SESSIONS + 5).map { ReadingSession("s$it", 2, 1, 1, now - it, now - it) }
        val pruned = ReadingLogCore.prune(many + old, now)
        assertEquals(ReadingLogCore.MAX_LIVE_SESSIONS, pruned.size)
        assertFalse(pruned.any { it.id == "old" })
    }

    @Test fun voiceOnlySessionRunsFromTheFirstToTheLastRecognisedVerse() {
        var (list, active) = ReadingLogCore.credit(emptyList(), null, 2, 7, t0, ::id)   // first verse the tracker recognised
        for (v in 8..12) { val r = ReadingLogCore.credit(list, active, 2, v, t0 + v * 5000L, ::id); list = r.first; active = r.second }
        assertEquals(1, list.size); assertEquals(7, list[0].from); assertEquals(12, list[0].to)
    }

    @Test fun scrollThenVoiceThenScrollIsOneSessionWhoseEndFollowsTheLastSource() {
        // 1) scrolling by hand: the session starts at the top verse on screen
        var (list, active) = ReadingLogCore.credit(emptyList(), null, 2, 4, t0, ::id, startHint = 1)
        assertEquals(1, list[0].from); assertEquals(4, list[0].to)
        // 2) voice tracking takes over and recognises verses 5..9: same session, now ending where the voice stopped
        for (v in 5..9) { val r = ReadingLogCore.credit(list, active, 2, v, t0 + 60_000L + v * 4000L, ::id); list = r.first; active = r.second }
        assertEquals(1, list.size); assertEquals(1, list[0].from); assertEquals(9, list[0].to)
        // 3) voice stopped; the reader scrolls on by hand to verse 14: the end follows
        for (v in listOf(11, 14)) { val r = ReadingLogCore.credit(list, active, 2, v, t0 + 200_000L + v * 1000L, ::id); list = r.first; active = r.second }
        assertEquals(1, list.size); assertEquals(1, list[0].from); assertEquals(14, list[0].to)
    }

    private fun ses(id: String, surah: Int, from: Int, to: Int, start: Long, end: Long = start, src: String = "") =
        ReadingSession(id, surah, from, to, start, end, src = src)

    @Test fun contiguousReadingsFromTwoDevicesJoinIntoOneRow() {
        val h = 3_600_000L
        val rows = ReadingLogCore.group(listOf(
            ses("w1", 2, 1, 5, t0, t0 + 600_000, Sources.WEB),
            ses("a1", 2, 6, 10, t0 + h / 2, t0 + h / 2 + 300_000, Sources.ANDROID)
        ))
        assertEquals(1, rows.size)
        assertEquals(1, rows[0].from); assertEquals(10, rows[0].to)
        assertEquals(t0, rows[0].startMs)                                 // the original reading time of the first part
        assertEquals(listOf(Sources.WEB, Sources.ANDROID), rows[0].sources)
        assertEquals(setOf("w1", "a1"), rows[0].ids.toSet())
    }

    @Test fun readingsThatDoNotJoinStaySeparateAndAreOrderedByReadingTime() {
        val day = 24 * 3_600_000L
        val rows = ReadingLogCore.group(listOf(
            ses("a", 2, 1, 5, t0, src = Sources.WEB),
            ses("b", 2, 6, 10, t0 + 3 * day, src = Sources.ANDROID),         // adjacent verses, but another day
            ses("c", 3, 1, 4, t0 + 2 * day, src = Sources.ANDROID),          // another surah
            ses("d", 2, 30, 40, t0 + day / 24, src = Sources.WEB)            // same day, not adjacent
        ))
        assertEquals(4, rows.size)
        assertEquals(listOf("b", "c", "d", "a"), rows.map { it.ids.single() })   // newest first by original time
    }

    @Test fun connectedReadingsOfTheSameDayAreOneExpandableRow() {
        val h = 3_600_000L
        val base = java.util.Calendar.getInstance().apply { set(2026, 5, 10, 8, 0, 0); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis
        val rows = ReadingLogCore.group(listOf(
            ses("a", 2, 1, 5, base, src = Sources.WEB),
            ses("b", 2, 6, 10, base + 5 * h, src = Sources.ANDROID)           // same day, touching verses, hours apart
        ))
        assertEquals(1, rows.size)
        assertEquals(2, rows[0].parts.size)
        assertEquals(listOf(Sources.WEB, Sources.ANDROID), rows[0].sources)
        assertEquals(1, rows[0].from); assertEquals(10, rows[0].to)
    }

    @Test fun deletedReadingsAreNotShown() {
        assertTrue(ReadingLogCore.group(listOf(ses("x", 2, 1, 5, t0).copy(deleted = true))).isEmpty())
    }
}
