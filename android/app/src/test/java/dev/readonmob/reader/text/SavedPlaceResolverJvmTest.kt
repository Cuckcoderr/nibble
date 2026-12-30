package dev.readonmob.reader.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedPlaceResolverJvmTest {
    private val chapters = listOf(
        TextChapter(0, "Opening", wordStart = 0, wordCount = 50, blocksFile = "section-0.json"),
        TextChapter(1, "Middle", wordStart = 50, wordCount = 60, blocksFile = "section-1.json"),
        TextChapter(2, "Ending", wordStart = 110, wordCount = 40, blocksFile = "section-2.json"),
    )

    @Test
    fun resolvesChapterAtOrBeforeWordOffsetIncludingBoundaries() {
        assertNull(SavedPlaceResolver.chapterForWord(emptyList(), 0))
        assertEquals(0, SavedPlaceResolver.chapterForWord(chapters, 0)?.index)
        assertEquals(0, SavedPlaceResolver.chapterForWord(chapters, 49)?.index)
        assertEquals(1, SavedPlaceResolver.chapterForWord(chapters, 50)?.index)
        assertEquals(2, SavedPlaceResolver.chapterForWord(chapters, 110)?.index)
        assertEquals(2, SavedPlaceResolver.chapterForWord(chapters, 999)?.index)
    }

    @Test
    fun keepsChapterHeadingSeparateFromFirstSentenceInPreview() {
        val slide = TextSlide(
            listOf(TextParagraph("The Bell Buoy", headingLevel = 1), TextParagraph("Nora kept the compass.")),
            startWord = 0,
            endWordExclusive = 7,
        )
        assertEquals("The Bell Buoy\nNora kept the compass.", SavedPlaceResolver.formatExcerpt(slide))
    }

    @Test
    fun extractsAndClipsExcerptForMatchingSlide() {
        val slides = listOf(
            TextSlide(listOf(TextParagraph("Opening words.")), startWord = 0, endWordExclusive = 2),
            TextSlide(
                listOf(TextParagraph("It was the sweetest, most mysterious-looking place any one could imagine.")),
                startWord = 2,
                endWordExclusive = 14,
            ),
        )
        assertEquals(
            "It was the sweetest, most mysterious-looking place any one could imagine.",
            SavedPlaceResolver.excerptFromSlides(slides, anchorWord = 7),
        )
        // Stale/out-of-range anchor falls back to first slide rather than crashing.
        assertEquals("Opening words.", SavedPlaceResolver.excerptFromSlides(slides, anchorWord = 500))
        assertNull(SavedPlaceResolver.excerptFromSlides(emptyList(), anchorWord = 0))

        val longText = (1..60).joinToString(" ") { "garden$it" }
        val clipped = SavedPlaceResolver.formatExcerpt(TextSlide(listOf(TextParagraph(longText)), 0, 60))
        assertTrue(clipped != null && clipped.endsWith("…") && clipped.length <= 185)
    }
}
