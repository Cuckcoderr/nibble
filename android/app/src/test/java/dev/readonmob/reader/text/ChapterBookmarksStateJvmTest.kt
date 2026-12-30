package dev.readonmob.reader.text

import dev.readonmob.reader.data.BookmarkEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterBookmarksStateJvmTest {
    private val chapters = listOf(
        TextChapter(0, "Opening", wordStart = 0, wordCount = 50, blocksFile = "section-0.json"),
        TextChapter(2, "Crossing", wordStart = 50, wordCount = 60, blocksFile = "section-2.json"),
        TextChapter(4, null, wordStart = 110, wordCount = 40, blocksFile = "section-4.json"),
        TextChapter(7, "Chapter 8: Harbor Lights", wordStart = 150, wordCount = 80, blocksFile = "section-7.json"),
    )

    private val bm1 = BookmarkEntity(
        id = "11111111-1111-1111-1111-111111111111",
        bookId = "a".repeat(64),
        wordOffset = 12,
        label = "The morning mist lifted slowly from the narrow stone quay.",
        createdAtMillis = 1_000L,
    )
    private val bm2 = BookmarkEntity(
        id = "22222222-2222-2222-2222-222222222222",
        bookId = "a".repeat(64),
        wordOffset = 75,
        label = "Crossing",
        createdAtMillis = 2_000L,
    )
    private val bm3 = BookmarkEntity(
        id = "33333333-3333-3333-3333-333333333333",
        bookId = "a".repeat(64),
        wordOffset = 125,
        label = null,
        createdAtMillis = 3_000L,
    )

    @Test
    fun buildsBookmarkDisplayItemsWithAccessibleChapterContextAndCleanSnippets() {
        val longLabel = "   A   very long passage   with\nnewlines and extra spaces " +
            (1..20).joinToString(" ") { "word$it" }
        val bmLong = BookmarkEntity(
            id = "44444444-4444-4444-4444-444444444444",
            bookId = "a".repeat(64),
            wordOffset = 180,
            label = longLabel,
            createdAtMillis = 4_000L,
        )

        val items = buildBookmarkDisplayItems(listOf(bm1, bm2, bm3, bmLong), chapters)
        assertEquals(4, items.size)

        // bm1: Chapter 1 · Opening + full clean snippet
        assertEquals(1, items[0].chapterNumber)
        assertEquals("Opening", items[0].chapterTitle)
        assertEquals("The morning mist lifted slowly from the narrow stone quay.", items[0].snippet)

        // bm2: Chapter 3 · Crossing, label duplicates chapter title so snippet is omitted
        assertEquals(3, items[1].chapterNumber)
        assertEquals("Crossing", items[1].chapterTitle)
        assertNull(items[1].snippet)

        // bm3: Untitled Chapter 5 with null label
        assertEquals(5, items[2].chapterNumber)
        assertNull(items[2].chapterTitle)
        assertNull(items[2].snippet)

        // bmLong: Chapter 8 strips redundant "Chapter 8:" prefix and clips long snippet cleanly
        assertEquals(8, items[3].chapterNumber)
        assertEquals("Harbor Lights", items[3].chapterTitle)
        val clipped = requireNotNull(items[3].snippet)
        assertTrue("Expected ellipsis on long snippet: $clipped", clipped.endsWith("…"))
        assertTrue("Expected clipped snippet <= 97 chars, got ${clipped.length}", clipped.length <= 97)
        assertFalse("Expected normalized single spaces", clipped.contains("\n") || clipped.contains("  "))
    }

    @Test
    fun handlesEmptyChaptersListAndDuplicateChapterNumberLabelsForBookmarks() {
        val noChapterItems = buildBookmarkDisplayItems(listOf(bm1, bm3), emptyList())
        assertNull(noChapterItems[0].chapterNumber)
        assertNull(noChapterItems[0].chapterTitle)
        assertEquals(bm1.label, noChapterItems[0].snippet)
        assertNull(noChapterItems[1].chapterNumber)
        assertNull(noChapterItems[1].snippet)

        val chapterNamedOnly = listOf(TextChapter(1, "Chapter 2", 0, 50, "section-1.json"))
        val redundant = BookmarkEntity(
            id = "55555555-5555-5555-5555-555555555555",
            bookId = "a".repeat(64),
            wordOffset = 10,
            label = "chapter 2",
            createdAtMillis = 5_000L,
        )
        val items = buildBookmarkDisplayItems(listOf(redundant), chapterNamedOnly)
        assertEquals(2, items.single().chapterNumber)
        assertNull(items.single().chapterTitle)
        assertNull(items.single().snippet)
    }
}
