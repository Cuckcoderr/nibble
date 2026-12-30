package dev.readonmob.reader.data

import dev.readonmob.reader.text.ExactTextSelection
import dev.readonmob.reader.text.SourceWordSpan
import dev.readonmob.reader.text.TextSourcePosition
import dev.readonmob.reader.text.TextSourceRange
import dev.readonmob.reader.text.WordRange
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HighlightOverlapEngineJvmTest {
    private val bookId = "a".repeat(64)

    // "alpha beta gamma delta epsilon"
    //  0..5  6..10 11..16 17..22 23..30
    private val block0 = ImmutableSourceBlock(
        chapterIndex = 0,
        blockIndex = 0,
        text = "alpha beta gamma delta epsilon",
        words = listOf(
            SourceWordSpan(0, 0, 5),
            SourceWordSpan(1, 6, 10),
            SourceWordSpan(2, 11, 16),
            SourceWordSpan(3, 17, 22),
            SourceWordSpan(4, 23, 30),
        ),
    )

    // "cafe\u0301 \uD83D\uDE00 lantern"
    //  0..5        6..8            9..16
    private val block1 = ImmutableSourceBlock(
        chapterIndex = 0,
        blockIndex = 1,
        text = "cafe\u0301 \uD83D\uDE00 lantern",
        words = listOf(
            SourceWordSpan(5, 0, 5),
            SourceWordSpan(6, 6, 8),
            SourceWordSpan(7, 9, 16),
        ),
    )

    private val source = ImmutableBookSource(
        bookWordCount = 8,
        blocks = listOf(block0, block1),
    )

    @Test
    fun freshAndAdjacentHighlightsStaySeparateWithoutConfirmation() {
        val firstId = UUID.randomUUID().toString()
        val first = HighlightEntity(
            id = firstId,
            originalMarkId = firstId,
            bookId = bookId,
            startWord = 0,
            endWordExclusive = 1,
            startChapterIndex = 0,
            startBlockIndex = 0,
            startCharOffset = 0,
            endChapterIndex = 0,
            endBlockIndex = 0,
            endCharOffset = 5,
            markerId = HighlightMarker.HONEY.id,
            noteId = null,
            createdAtMillis = 100L,
            updatedAtMillis = 100L,
        )
        // Immediately adjacent right after "alpha" (chars 5..10 trimmed to "beta" 6..10, or exact 5..10).
        val adjacentSel = ExactTextSelection(
            text = "beta",
            range = TextSourceRange(
                start = TextSourcePosition(0, 0, 6),
                endExclusive = TextSourcePosition(0, 0, 10),
                wordRange = WordRange(1, 2),
            ),
        )
        val result = HighlightOverlapEngine.planApply(
            bookId = bookId,
            existingHighlights = listOf(first),
            selection = adjacentSel,
            markerId = HighlightMarker.HONEY.id,
            source = source,
            nowMillis = 200L,
        )
        val ready = result as HighlightPlanResult.Ready
        assertFalse(ready.plan.requiresConfirmation)
        assertTrue(ready.plan.removedIds.isEmpty())
        assertEquals(1, ready.plan.upsertedHighlights.size)
        assertEquals(6, ready.plan.upsertedHighlights.single().startCharOffset)
        assertEquals(10, ready.plan.upsertedHighlights.single().endCharOffset)
    }

    @Test
    fun twoCategoriesWithOneColorNeverJoin() {
        val id = UUID.randomUUID().toString()
        val first = HighlightEntity(
            id = id, originalMarkId = id, bookId = bookId, startWord = 0, endWordExclusive = 1,
            startChapterIndex = 0, startBlockIndex = 0, startCharOffset = 0, endChapterIndex = 0, endBlockIndex = 0, endCharOffset = 5,
            markerId = HighlightMarker.HONEY.id, noteId = null, createdAtMillis = 100L, updatedAtMillis = 100L, categoryId = "ideas",
        )
        val alphaBeta = ExactTextSelection(
            text = "alpha beta",
            range = TextSourceRange(TextSourcePosition(0, 0, 0), TextSourcePosition(0, 0, 10), WordRange(0, 2)),
        )
        val result = HighlightOverlapEngine.planApply(bookId, listOf(first), alphaBeta, HighlightMarker.HONEY.id, source, nowMillis = 200L, categoryId = "quotes")
        val plan = (result as HighlightPlanResult.Ready).plan
        assertTrue("The reader is asked first", plan.requiresConfirmation)
        assertEquals(setOf("quotes"), plan.upsertedHighlights.map { it.categoryId }.toSet())
    }

    @Test
    fun identicalSelectionUpdatesExistingMarkInPlacePreservingIdOriginalMarkAndNoteLink() {
        val markId = UUID.randomUUID().toString()
        val noteId = UUID.randomUUID().toString()
        val existing = HighlightEntity(
            id = markId,
            originalMarkId = markId,
            bookId = bookId,
            startWord = 1,
            endWordExclusive = 3,
            startChapterIndex = 0,
            startBlockIndex = 0,
            startCharOffset = 6,
            endChapterIndex = 0,
            endBlockIndex = 0,
            endCharOffset = 16,
            markerId = HighlightMarker.HONEY.id,
            noteId = noteId,
            createdAtMillis = 100L,
            updatedAtMillis = 100L,
        )
        val sameSel = ExactTextSelection(
            text = "beta gamma",
            range = TextSourceRange(
                start = TextSourcePosition(0, 0, 6),
                endExclusive = TextSourcePosition(0, 0, 16),
                wordRange = WordRange(1, 3),
            ),
        )
        // Same color -> NoChange.
        assertTrue(
            HighlightOverlapEngine.planApply(bookId, listOf(existing), sameSel, HighlightMarker.HONEY.id, source, 200L)
                is HighlightPlanResult.NoChange,
        )
        // Different color -> in-place update, no confirmation required.
        val ready = HighlightOverlapEngine.planApply(
            bookId,
            listOf(existing),
            sameSel,
            HighlightMarker.SAGE.id,
            source,
            250L,
        ) as HighlightPlanResult.Ready
        assertFalse(ready.plan.requiresConfirmation)
        assertTrue(ready.plan.removedIds.isEmpty())
        val updated = ready.plan.upsertedHighlights.single()
        assertEquals(markId, updated.id)
        assertEquals(markId, updated.originalMarkId)
        assertEquals(noteId, updated.noteId)
        assertEquals(100L, updated.createdAtMillis)
        assertEquals(250L, updated.updatedAtMillis)
        assertEquals(HighlightMarker.SAGE.id, updated.markerId)
    }

    @Test
    fun middleOverlapSplitsExistingMarkPreservingOriginalMarkIdCreationTimeNoteLinkAndSiblings() {
        val originalMarkId = UUID.randomUUID().toString()
        val leftId = UUID.randomUUID().toString()
        val siblingId = UUID.randomUUID().toString()
        val noteId = UUID.randomUUID().toString()

        // Existing mark spans "alpha beta gamma delta epsilon" (0..30), plus untouched sibling on block 1.
        val fullMark = HighlightEntity(
            id = leftId,
            originalMarkId = originalMarkId,
            bookId = bookId,
            startWord = 0,
            endWordExclusive = 5,
            startChapterIndex = 0,
            startBlockIndex = 0,
            startCharOffset = 0,
            endChapterIndex = 0,
            endBlockIndex = 0,
            endCharOffset = 30,
            markerId = HighlightMarker.HONEY.id,
            noteId = noteId,
            createdAtMillis = 100L,
            updatedAtMillis = 120L,
        )
        val untouchedSibling = HighlightEntity(
            id = siblingId,
            originalMarkId = originalMarkId,
            bookId = bookId,
            startWord = 7,
            endWordExclusive = 8,
            startChapterIndex = 0,
            startBlockIndex = 1,
            startCharOffset = 9,
            endChapterIndex = 0,
            endBlockIndex = 1,
            endCharOffset = 16,
            markerId = HighlightMarker.HONEY.id,
            noteId = noteId,
            createdAtMillis = 100L,
            updatedAtMillis = 120L,
        )

        // New selection recolors only "gamma" (chars 11..16, words 2..3) to Rose.
        val middleSel = ExactTextSelection(
            text = "gamma",
            range = TextSourceRange(
                start = TextSourcePosition(0, 0, 11),
                endExclusive = TextSourcePosition(0, 0, 16),
                wordRange = WordRange(2, 3),
            ),
        )
        val ready = HighlightOverlapEngine.planApply(
            bookId = bookId,
            existingHighlights = listOf(fullMark, untouchedSibling),
            selection = middleSel,
            markerId = HighlightMarker.ROSE.id,
            source = source,
            nowMillis = 500L,
        ) as HighlightPlanResult.Ready

        assertTrue(ready.plan.requiresConfirmation)
        assertEquals(listOf(fullMark), ready.plan.overlappingHighlights)
        assertEquals(3, ready.plan.upsertedHighlights.size)

        val sorted = ready.plan.upsertedHighlights.sortedBy { it.startCharOffset }
        // Left unaffected piece: "alpha beta" (0..10, words 0..2), keeps originalMarkId, createdAt, noteId, Honey!
        assertEquals(0, sorted[0].startCharOffset)
        assertEquals(10, sorted[0].endCharOffset)
        assertEquals(0, sorted[0].startWord)
        assertEquals(2, sorted[0].endWordExclusive)
        assertEquals(originalMarkId, sorted[0].originalMarkId)
        assertEquals(100L, sorted[0].createdAtMillis)
        assertEquals(noteId, sorted[0].noteId)
        assertEquals(HighlightMarker.HONEY.id, sorted[0].markerId)

        // Middle recolored selection: "gamma" (11..16, words 2..3), Rose, independent new mark!
        assertEquals(11, sorted[1].startCharOffset)
        assertEquals(16, sorted[1].endCharOffset)
        assertEquals(2, sorted[1].startWord)
        assertEquals(3, sorted[1].endWordExclusive)
        assertEquals(HighlightMarker.ROSE.id, sorted[1].markerId)
        assertEquals(sorted[1].id, sorted[1].originalMarkId)
        assertNull(sorted[1].noteId)

        // Right unaffected piece: "delta epsilon" (17..30, words 3..5), keeps originalMarkId, createdAt, noteId, Honey!
        assertEquals(17, sorted[2].startCharOffset)
        assertEquals(30, sorted[2].endCharOffset)
        assertEquals(3, sorted[2].startWord)
        assertEquals(5, sorted[2].endWordExclusive)
        assertEquals(originalMarkId, sorted[2].originalMarkId)
        assertEquals(100L, sorted[2].createdAtMillis)
        assertEquals(noteId, sorted[2].noteId)
        assertEquals(HighlightMarker.HONEY.id, sorted[2].markerId)
        assertTrue(sorted[0].id != sorted[2].id)
    }

    @Test
    fun rejectsUnknownMarkerMidSurrogateMidCombiningMarkAndOutOfBoundsSelections() {
        val validSel = ExactTextSelection(
            text = "alpha",
            range = TextSourceRange(TextSourcePosition(0, 0, 0), TextSourcePosition(0, 0, 5), WordRange(0, 1)),
        )
        assertEquals(
            HighlightPlanResult.Invalid(HighlightRejectionReason.UNKNOWN_MARKER),
            HighlightOverlapEngine.planApply(bookId, emptyList(), validSel, "neon_pink", source, 100L),
        )

        // Mid-combining mark in "cafe\u0301" (offset 4 splits 'e' and '\u0301').
        val midCombining = ExactTextSelection(
            text = "cafe",
            range = TextSourceRange(TextSourcePosition(0, 1, 0), TextSourcePosition(0, 1, 4), WordRange(5, 6)),
        )
        assertEquals(
            HighlightPlanResult.Invalid(HighlightRejectionReason.INVALID_UTF16_BOUNDARY),
            HighlightOverlapEngine.planApply(bookId, emptyList(), midCombining, HighlightMarker.SKY.id, source, 100L),
        )

        // Mid-surrogate pair in emoji "\uD83D\uDE00" (offset 7 splits high/low surrogate).
        val midSurrogate = ExactTextSelection(
            text = "?",
            range = TextSourceRange(TextSourcePosition(0, 1, 6), TextSourcePosition(0, 1, 7), WordRange(6, 7)),
        )
        assertEquals(
            HighlightPlanResult.Invalid(HighlightRejectionReason.INVALID_UTF16_BOUNDARY),
            HighlightOverlapEngine.planApply(bookId, emptyList(), midSurrogate, HighlightMarker.SKY.id, source, 100L),
        )

        // Out-of-bounds block/char coordinate.
        val outOfBounds = ExactTextSelection(
            text = "missing",
            range = TextSourceRange(TextSourcePosition(0, 9, 0), TextSourcePosition(0, 9, 5), WordRange(0, 1)),
        )
        assertEquals(
            HighlightPlanResult.Invalid(HighlightRejectionReason.OUT_OF_BOOK_BOUNDS),
            HighlightOverlapEngine.planApply(bookId, emptyList(), outOfBounds, HighlightMarker.SKY.id, source, 100L),
        )
    }
}
