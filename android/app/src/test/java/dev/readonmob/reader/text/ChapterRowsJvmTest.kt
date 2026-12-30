package dev.readonmob.reader.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterRowsJvmTest {
    private fun chapter(index: Int, words: Int, start: Int = index * 100, title: String? = "Part $index") =
        TextChapter(index, title, wordStart = start, wordCount = words, blocksFile = "section-$index.json")

    @Test
    fun minutesAreRoundedAndNeverBelowOne() {
        val words = listOf(0, 1, 344, 346, 3761)
        val rows = chapterRows(words.mapIndexed { i, w -> chapter(i, w) }, onPage = 0, saved = 0, wordsPerMinute = 230.0)
        assertEquals(listOf(1, 1, 1, 2, 16), rows.map { it.minutes })
        assertEquals(1, chapterRows(listOf(chapter(0, 90)), 0, 0, wordsPerMinute = 500.0).single().minutes)
    }

    @Test
    fun savedChapterStaysMarkedWhileAnotherIsOnThePage() {
        val rows = chapterRows(listOf(0, 2, 4, 7).map { chapter(it, 100) }, onPage = 7, saved = 4, wordsPerMinute = 240.0)
        assertEquals(listOf(1, 3, 5, 8), rows.map { it.number })
        assertEquals(listOf(true, true, false, false), rows.map { it.finished })
        assertEquals(listOf(4), rows.filter { it.saved }.map { it.index })
        assertEquals(listOf(7), rows.filter { it.onPage }.map { it.index })
    }

    @Test
    fun aTitleThatOnlyRepeatsTheNumberIsLeftOut() {
        val titles = listOf(null, "Chapter 2", "Chapter 3: Harbor Lights", "  ", "Chapter 1")
        val rows = chapterRows(titles.mapIndexed { i, t -> chapter(i, 100, title = t) }, 0, 0, 240.0)
        assertEquals(listOf(null, null, "Harbor Lights", null, "Chapter 1"), rows.map { it.title })
    }

    @Test
    fun numberedTitlesDoNotRepeatTheChapterNumberInTheList() {
        val titles = listOf("1. The Letter", "2: Low Water", "3 – A Borrowed Coat", "1984", "5")
        val rows = chapterRows(titles.mapIndexed { index, title -> chapter(index, 100, title = title) }, 0, 0, 240.0)
        assertEquals(listOf("The Letter", "Low Water", "A Borrowed Coat", "1984", null), rows.map { it.title })
    }

    @Test
    fun theStripOpensOnTheSavedPlaceAndReachesBothEnds() {
        val chapters = List(135) { chapter(it, 100) }
        val share = ChapterStrip.savedShare(chapters, savedChapter = 40, savedWord = 4_030)
        assertEquals(40.3f / 135, share, 0.0001f)
        val strip = ChapterStrip(share, openRow = 36, lastRow = 124)
        assertEquals(share, strip.shareAt(36f), 0.0001f)
        assertEquals(0f, strip.shareAt(0f), 0.0001f)
        assertEquals(1f, strip.shareAt(124f), 0.0001f)
        for (step in 0..100) {
            val at = step / 100f
            assertEquals(at, strip.shareAt(strip.rowAt(at)), 0.001f)
            val named = (at * 135).toInt().coerceAtMost(134)
            // Above -1, part of the named row still shows at the top.
            assertTrue("Chapter $named is in view", named - strip.rowAt(at) in -0.99f..11f)
        }
    }

    @Test
    fun theListOpensWithTheSavedChapterInView() {
        assertEquals(4, ChapterStrip.rowsAbove(height = 588f, fontScale = 1f))
        assertEquals(3, ChapterStrip.rowsAbove(height = 560f, fontScale = 2f))
        // A turned phone has room for the saved row and one more.
        assertEquals(1, ChapterStrip.rowsAbove(height = 152f, fontScale = 1f))
        assertEquals(0, ChapterStrip.rowsAbove(height = 90f, fontScale = 2f))
    }

    @Test
    fun theStripWorksWhenTheListCannotReachTheSavedChapterOrCannotScroll() {
        val nearEnd = ChapterStrip(savedShare = 0.98f, openRow = 128, lastRow = 124)
        assertEquals(0.98f, nearEnd.shareAt(124f), 0.0001f)
        assertEquals(124f, nearEnd.rowAt(1f), 0.0001f)
        val first = ChapterStrip(savedShare = 0.01f, openRow = 0, lastRow = 124)
        assertEquals(0.01f, first.shareAt(0f), 0.0001f)
        assertEquals(0f, first.rowAt(0f), 0.0001f)
        val short = ChapterStrip(savedShare = 0.4f, openRow = 0, lastRow = -5)
        assertEquals(0.4f, short.shareAt(0f), 0.0001f)
        assertEquals(0f, short.rowAt(0.9f), 0.0001f)
        assertFalse(ChapterStrip.savedShare(emptyList(), 3, 9).isNaN())
    }
}
