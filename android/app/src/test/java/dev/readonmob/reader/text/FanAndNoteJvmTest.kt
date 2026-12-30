package dev.readonmob.reader.text

import androidx.compose.foundation.layout.size
import androidx.compose.ui.text.TextRange
import dev.readonmob.reader.at
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.notes.ReaderNoteRequest
import dev.readonmob.reader.notes.ReaderNoteRequestCodec
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FanAndNoteJvmTest {
    private val words = "The silver lantern lit the dark harbor quay."
    private val spans = Regex("[A-Za-z']+").findAll(words).mapIndexed { i, m -> SourceWordSpan(i, m.range.first, m.range.last + 1) }.toList()
    private val page = TextSlide(listOf(TextParagraph(words, source = TextParagraphSource(0, 0, 0, words.length, spans))), 0, spans.size)
    private val request = ReaderNoteRequest("book", 1, 3, "silver lantern", marksWords = true)

    @Test
    fun theFanRisesAboveTallSystemButtons() {
        assertEquals(28f, FanGeometry.lift(0f))
        assertEquals(28f, FanGeometry.lift(24f))
        assertEquals(48f, FanGeometry.lift(48f))
    }

    @Test
    fun theWordsBesideTheFanMoveToTheEdgeOnlyAsFarAsNeeded() {
        // Remove, More and Copy, from the lowest row up.
        val words = listOf(62.3f, 38.4f, 39.4f)
        fun side(window: Float, widths: List<Float> = words) = FanGeometry.side(window, widths, row = 48f, line = 22f)
        assertEquals(FanGeometry.SIDE, side(390f))
        assertEquals(28f to 12f, side(360f)?.let { it.space to it.gap })
        val narrow = requireNotNull(side(320f))
        assertEquals(8f, narrow.space)
        assertEquals(5.38f, narrow.gap, 0.01f)
        assertEquals("The touch area stops before the fan", 9f, narrow.end, 0.01f)
        assertNull("A longer word needs the list", side(320f, listOf(63f, 38.4f, 39.4f)))
    }

    @Test
    fun aTapFindsItsSliceAndTheFanStopsAtItsEnds() {
        for (count in listOf(5, 7, 8, 11)) {
            val ring = FanGeometry.ring(count)
            assertEquals(0, ring.at(ring.middle(0), 0f))
            assertEquals(count - 1, ring.at(ring.middle(count - 1) - ring.maxTurn, ring.maxTurn))
            assertTrue("$count slices end inside the fan", ring.end(count - 1) - ring.maxTurn <= 90.01f)
        }
    }

    @Test
    fun thePageMovesOnlyWhenThePanelWouldHideTheWords() {
        assertEquals(0f, pageLift(bottom = null, panelTop = 600f, gap = 24f))
        assertEquals(0f, pageLift(bottom = 500f, panelTop = 600f, gap = 24f))
        assertEquals(124f, pageLift(bottom = 700f, panelTop = 600f, gap = 24f))
    }

    @Test
    fun thePageEndsUnderTheLastLineWhoseLettersFitAboveThePanel() {
        val lines = sequenceOf(LineSpan(0f, 30f), LineSpan(35f, 65f), LineSpan(70f, 100f))
        assertEquals("The panel cuts the second line", 35f, wholeLinesEnd(lines, 55f))
        assertEquals("Its letters fit, only the space under them is covered", 66f, wholeLinesEnd(lines, 66f))
        assertEquals(200f, wholeLinesEnd(lines, 200f))
    }

    @Test
    fun aPageMovedUpShowsOnlyLinesThatStartInItsWindow() {
        val lines = sequenceOf(LineSpan(0f, 30f), LineSpan(35f, 65f), LineSpan(70f, 100f))
        assertEquals("One pixel of the second line is above the edge", 70f, wholeLinesStart(lines, 36f, 105f))
        assertEquals("A line at the edge stays", 35f, wholeLinesStart(lines, 35f, 105f))
        assertEquals("With no line left nothing is drawn", 105f, wholeLinesStart(lines, 71f, 105f))
    }

    @Test
    fun theNotesPassageStartsWhereItsWordsShow() {
        assertEquals(140, notePassageStart(markTop = null, line = 35f, end = 140))
        assertEquals(140, notePassageStart(markTop = 175f, line = 35f, end = 140))
        assertEquals(65, notePassageStart(markTop = 100f, line = 35f, end = 140))
        assertEquals(0, notePassageStart(markTop = 10f, line = 35f, end = 140))
        assertEquals("With room for two lines, the words come first", 100, notePassageStart(markTop = 100f, line = 35f, end = 140, room = 80))
    }

    @Test
    fun chosenWordsAreFoundAgainAcrossTheTextsOfThePage() {
        val texts = listOf("The lantern, the lantern.", "Harbor", "The lantern burned.")
        val page = texts.mapIndexed { index, text -> PassageSelectionCodec.encodeParagraph(text, index) }
        val paragraphs = texts.map { TextParagraph(it) }
        val second = page[0].subSequence(17, 24)
        assertEquals(TextRange(17, 24), PassageSelectionCodec.rangeInAll(paragraphs, page, listOf(second)))
        val across = listOf(page[0].subSequence(17, 25), page[1], page[2].subSequence(0, 3))
        assertEquals(TextRange(17, 25 + 6 + 3), PassageSelectionCodec.rangeInAll(paragraphs, page, across))
        assertEquals(null, PassageSelectionCodec.rangeInAll(paragraphs, page.take(2), listOf(page[2])))
    }

    @Test
    fun aNewNoteShowsItsWordsMarkedBeforeAnythingIsStored() {
        val chosen = page.wordsOf(request)
        assertEquals("silver lantern", chosen?.text)
        val shown = emptyList<HighlightEntity>().withNote(request, chosen, HighlightMarker.SKY).single()
        assertEquals(HighlightMarker.SKY.id, shown.markerId)
        assertEquals(4 to 18, shown.startCharOffset to shown.endCharOffset)
        assertTrue(emptyList<HighlightEntity>().withNote(request.copy(marksWords = false), chosen, HighlightMarker.SKY).isEmpty())
    }

    @Test
    fun anExistingMarkTakesTheNotesColorAndOthersKeepTheirs() {
        val mine = emptyList<HighlightEntity>().withNote(request, page.wordsOf(request), HighlightMarker.SKY).single().copy(id = "mine", noteId = "n")
        val other = mine.copy(id = "other", noteId = null, startCharOffset = 27, endCharOffset = 31)
        val shown = listOf(mine, other).withNote(request.copy(noteId = "n", marksWords = false), null, HighlightMarker.ROSE)
        assertEquals(listOf(HighlightMarker.ROSE.id, HighlightMarker.SKY.id), shown.map { it.markerId })
    }

    @Test
    fun aNoteWithoutWordsOnThisPageHasNone() {
        assertNull(page.wordsOf(request.copy(startWord = 40, endWordExclusive = 42)))
        assertNull(page.wordsOf(request.copy(startWord = 2, endWordExclusive = 2)))
    }

    @Test
    fun anOpenNoteSurvivesATurnOfThePhoneAlsoFromTheLastVersion() {
        assertEquals(request, ReaderNoteRequestCodec.decode(ReaderNoteRequestCodec.encode(request)))
        assertEquals(request.copy(marksWords = false), ReaderNoteRequestCodec.decode("1;4:book;1;3;14:silver lantern;0;-1;-1;"))
    }

    @Test
    fun aDragDownLeavesTheFanAndADragAlongTheRingTurnsIt() {
        // At the top of the ring the way along it is sideways, and at its side it is down.
        assertTrue(FanGeometry.goesOut(inward = 0f, down = 20f, angle = 80f, canTurn = true))
        assertFalse(FanGeometry.goesOut(inward = -20f, down = 3f, angle = 85f, canTurn = true))
        assertFalse(FanGeometry.goesOut(inward = 0f, down = 20f, angle = 5f, canTurn = true))
        assertTrue("A fan at its end has no turn left", FanGeometry.goesOut(inward = 0f, down = 20f, angle = 5f, canTurn = false))
        assertFalse(FanGeometry.goesOut(inward = 0f, down = -20f, angle = 80f, canTurn = false))
    }

    @Test
    fun aSwipeOpensChaptersAndNoSwipeOpensTheNotes() {
        assertEquals(BookPage.CHAPTERS, BookPage.SLIDE.next(1))
        assertEquals("One more goes back to the slide", BookPage.SLIDE, BookPage.CHAPTERS.next(1))
        assertEquals(BookPage.SLIDE, BookPage.CHAPTERS.next(-1))
        assertEquals("The notes were opened by a tap", BookPage.SLIDE, BookPage.NOTES.next(-1))
        assertNull("To the right the slide closes the book", BookPage.SLIDE.next(-1))
        assertNull(BookPage.LOOKUP.next(1) ?: BookPage.LOOKUP.next(-1))
    }

    @Test
    fun theBookmarkEndsAboveTheWordsAndNeverGrowsLongerThanItsDrawing() {
        for (free in 0..200) {
            val end = bookmarkLength(button = 48f, free = 17f + free) - 5
            assertTrue("With $free free it ends at $end", end < 48 + 17 + free)
        }
        assertEquals(122f, bookmarkLength(48f, 300f), 0f)
        assertEquals("A low window has only the bar", 48f, bookmarkLength(48f, 0f), 0f)
    }

    @Test
    fun onlyTheMarkOnExactlyTheChosenWordsGetsTheArc() {
        val chosen = page.wordsOf(request)
        val mark = emptyList<HighlightEntity>().withNote(request, chosen, HighlightMarker.SKY).single()
        assertEquals(mark, listOf(mark).markOn(chosen))
        assertNull(listOf(mark.copy(endCharOffset = 22)).markOn(chosen))
    }
}
