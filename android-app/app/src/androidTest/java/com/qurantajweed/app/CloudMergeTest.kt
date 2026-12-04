package com.qurantajweed.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The cloud-sync merge rules on a real device (same cases as the web app's checks). */
@RunWith(AndroidJUnit4::class)
class CloudMergeTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var repo: QuranRepository

    @Before
    fun setUp() {
        ctx.getSharedPreferences("quran_native_oled_prefs", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        repo = QuranRepository(ctx)
    }

    private fun xml(last: Triple<Int, Int, Long>?, vararg bms: Array<Any>): String {
        val lr = last?.let { """<lastRead surah="${it.first}" verse="${it.second}" updatedAt="${it.third}"/>""" } ?: ""
        val b = bms.joinToString("") { """<bookmark surah="${it[0]}" verse="${it[1]}" timestamp="${it[2]}"${if (it.size > 3) " deleted=\"1\"" else ""}/>""" }
        return """<?xml version="1.0"?><quran_tajweed_backup format="2">$lr<bookmarks>$b</bookmarks></quran_tajweed_backup>"""
    }

    @Test fun emptyCloudNeedsPush() {
        repo.toggleBookmark(2, 255)
        val (changed, push) = repo.mergeCloudXml(null)
        assertFalse(changed); assertTrue(push)
    }

    @Test fun newerCloudLastReadAndBookmarkArrive() {
        repo.saveLastReadPosition(2, 10)
        val now = System.currentTimeMillis()
        val (changed, _) = repo.mergeCloudXml(xml(Triple(18, 5, now + 5000), arrayOf(36, 1, now - 1000)))
        assertTrue(changed)
        assertEquals(Pair(18, 5), repo.getLastReadPosition())
        assertTrue(repo.getBookmarks().any { it.verseKey == "36:1" })
    }

    @Test fun newerLocalLastReadIsKeptAndPushed() {
        repo.saveLastReadPosition(3, 7)
        val (_, push) = repo.mergeCloudXml(xml(Triple(2, 1, System.currentTimeMillis() - 100_000)))
        assertEquals(Pair(3, 7), repo.getLastReadPosition()); assertTrue(push)
    }

    @Test fun remoteDeletionRemovesBookmark() {
        repo.toggleBookmark(55, 13)
        val created = repo.getBookmarks()[0].timestamp
        val (changed, _) = repo.mergeCloudXml(xml(null, arrayOf(55, 13, created + 60_000, true)))
        assertTrue(changed); assertTrue(repo.getBookmarks().isEmpty())
    }

    @Test fun localDeletionBeatsOlderCloudCopyAndKeepsTombstone() {
        repo.toggleBookmark(67, 1)
        val t1 = repo.getBookmarks()[0].timestamp
        Thread.sleep(5)
        repo.removeBookmark(67, 1)
        val (_, push) = repo.mergeCloudXml(xml(null, arrayOf(67, 1, t1)))
        assertTrue(repo.getBookmarks().isEmpty()); assertTrue(push)
        assertTrue(repo.exportCloudXml().contains("deleted=\"1\""))
        assertFalse(repo.exportReadingHistoryXml().contains("deleted="))
        Thread.sleep(5)
        repo.toggleBookmark(67, 1)
        assertEquals(1, repo.getBookmarks().size)
    }

    @Test fun mergeWithOwnExportIsNoOp() {
        repo.saveLastReadPosition(4, 2); repo.toggleBookmark(5, 5); repo.toggleBookmark(6, 6); repo.removeBookmark(6, 6)
        val (changed, push) = repo.mergeCloudXml(repo.exportCloudXml())
        assertFalse(changed); assertFalse(push)
    }

    @Test fun oldFormatFileStillImports() {
        val (last, count) = repo.importReadingHistoryXml(
            """<?xml version="1.0"?><quran_tajweed_backup><lastRead surah="1" verse="3"/><bookmarks><bookmark surah="2" verse="2" timestamp="1700000000000"/></bookmarks></quran_tajweed_backup>"""
        )
        assertEquals(Pair(1, 3), last); assertEquals(1, count)
        assertEquals(1, repo.getBookmarks().size)
    }

    @Test fun invalidXmlThrows() {
        var threw = false
        try { repo.mergeCloudXml("<not xml") } catch (_: Exception) { threw = true }
        assertTrue(threw)
    }

    @Test fun readingHistoryIsRecordedAndSurvivesReinstallThroughTheCloudCopy() {
        repo.recordReading(2, 1); repo.recordReading(2, 2); repo.recordReading(2, 3)
        repo.recordReading(3, 1)                                  // jump to another surah: its own session
        val before = repo.getReadingSessions()
        assertEquals(2, before.size)
        assertEquals(Pair(1, 3), before.first { it.surah == 2 }.let { Pair(it.from, it.to) })
        assertTrue(repo.exportReadingHistoryXml().contains("<readingLog"))
        val cloud = repo.exportCloudXml()

        // "Reinstall": wipe everything, then sync from the cloud copy
        ctx.getSharedPreferences("quran_native_oled_prefs", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        val fresh = QuranRepository(ctx)
        assertTrue(fresh.getReadingSessions().isEmpty())
        val (changed, _) = fresh.mergeCloudXml(cloud)
        assertTrue(changed)
        val after = fresh.getReadingSessions()
        assertEquals(before.map { listOf(it.id, it.surah, it.from, it.to, it.startMs, it.endMs) }.toSet(),
            after.map { listOf(it.id, it.surah, it.from, it.to, it.startMs, it.endMs) }.toSet())
    }

    @Test fun deletedHistoryEntryStaysDeletedAfterSync() {
        repo.recordReading(5, 1)
        val id = repo.getReadingSessions()[0].id
        val older = repo.exportCloudXml()
        Thread.sleep(5)
        repo.deleteReadingSession(id)
        val (_, push) = repo.mergeCloudXml(older)
        assertTrue(repo.getReadingSessions().isEmpty()); assertTrue(push)
        assertFalse(repo.exportReadingHistoryXml().contains("i=\"$id\""))
    }

    @Test fun historyOfAnotherDeviceArrives() {
        val now = System.currentTimeMillis()
        val xml = """<?xml version="1.0"?><quran_tajweed_backup format="2"><readingLog><s i="web1" r="18" f="1" t="10" a="${now - 5000}" e="${now - 1000}"/></readingLog></quran_tajweed_backup>"""
        val (changed, _) = repo.mergeCloudXml(xml)
        assertTrue(changed)
        val s = repo.getReadingSessions().single()
        assertEquals(18, s.surah); assertEquals(1, s.from); assertEquals(10, s.to)
    }

    @Test fun bookmarkKeepsTheOldestCopyAndItsSource() {
        repo.toggleBookmark(2, 255)                                           // added here now (source android)
        val xml = xml(null, arrayOf(2, 255, System.currentTimeMillis() - 3_600_000))
            .replace("<bookmark ", "<bookmark o=\"w\" ")                       // the same bookmark, added on the web an hour ago
        repo.mergeCloudXml(xml)
        val b = repo.getBookmarks().single()
        assertEquals("w", b.source)
        assertTrue(b.timestamp < System.currentTimeMillis() - 3_000_000)
    }

    @Test fun newBookmarksAreTaggedAsAndroid() {
        repo.toggleBookmark(5, 5)
        assertEquals("a", repo.getBookmarks().single().source)
        assertTrue(repo.exportCloudXml().contains("o=\"a\""))
    }

    @Test fun eachDeviceKeepsItsOwnLastPosition() {
        repo.saveLastReadPosition(2, 10)                                      // this device (android)
        val now = System.currentTimeMillis()
        val x = """<?xml version="1.0"?><quran_tajweed_backup format="2"><lastRead src="w" surah="18" verse="5" updatedAt="${now + 100}"/><lastRead src="a" surah="9" verse="9" updatedAt="${now - 100000}"/></quran_tajweed_backup>"""
        val (changed, push) = repo.mergeCloudXml(x)
        assertTrue(changed); assertTrue(push)
        assertEquals(Pair(2, 10), repo.getLastReadPosition())                // not replaced by the older android entry
        val other = repo.getOtherLastRead()!!
        assertEquals(18, other.first); assertEquals(5, other.second)          // the web position is kept apart
        val cloud = repo.exportCloudXml()
        assertTrue(cloud.contains("src=\"w\" surah=\"18\"") && cloud.contains("src=\"a\" surah=\"2\""))
    }

    @Test fun readingsAreTaggedWithTheirSource() {
        repo.recordReading(2, 1)
        assertEquals("a", repo.getReadingSessions().single().src)
        val now = System.currentTimeMillis()
        repo.mergeCloudXml("""<?xml version="1.0"?><quran_tajweed_backup format="2"><readingLog><s i="w1" o="w" r="2" f="2" t="6" a="${now - 5000}" e="${now - 1000}"/></readingLog></quran_tajweed_backup>""")
        val rows = ReadingLogCore.group(repo.getReadingSessions())
        assertEquals(1, rows.size)                                            // 2:1 (android) and 2:2-6 (web) join up
        assertEquals(1, rows[0].from); assertEquals(6, rows[0].to)
        assertEquals(setOf("a", "w"), rows[0].sources.toSet())
    }
}
