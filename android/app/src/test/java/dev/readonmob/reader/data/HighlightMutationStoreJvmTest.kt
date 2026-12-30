package dev.readonmob.reader.data

import android.content.Context
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.text.ExactTextSelection
import dev.readonmob.reader.text.SourceWordSpan
import dev.readonmob.reader.text.TextSourcePosition
import dev.readonmob.reader.text.TextSourceRange
import dev.readonmob.reader.text.WordRange
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HighlightMutationStoreJvmTest {
    private lateinit var context: Context
    private lateinit var db: ReaderDatabase
    private lateinit var mutationStore: HighlightMutationStore

    private val book = BookEntity("c".repeat(64), "Lantern Keep", "Author", wordCount = 5, importedAtMillis = 100L)
    private val source = ImmutableBookSource(
        bookWordCount = 5,
        blocks = listOf(
            ImmutableSourceBlock(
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
            ),
        ),
    )

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, ReaderDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        mutationStore = HighlightMutationStore(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun enforcesConfirmationRejectsStalePlanPreservesNoteAnchorsAndUndoesAtomically() = runBlocking {
        db.readerDao().addBook(book)
        val noteId = UUID.randomUUID().toString()
        val originalNote = NoteEntity(noteId, book.id, 0, 5, "alpha beta gamma delta epsilon", "linked note", 100L, 100L)
        db.readerDao().addNote(originalNote)

        val initialSel = ExactTextSelection(
            text = "alpha beta gamma delta epsilon",
            range = TextSourceRange(TextSourcePosition(0, 0, 0), TextSourcePosition(0, 0, 30), WordRange(0, 5)),
        )
        val plan0 = (mutationStore.planHighlight(book.id, initialSel, HighlightMarker.HONEY.id, source, 200L) as HighlightPlanResult.Ready).plan
        assertFalse(plan0.requiresConfirmation)
        val applied0 = mutationStore.commitHighlightPlan(plan0) as HighlightCommitResult.Applied
        val originalHighlight = applied0.highlights.single()
        db.highlightDao().updateNoteLink(originalHighlight.id, noteId, 210L)
        val linkedBeforeSplit = requireNotNull(db.highlightDao().byId(originalHighlight.id))

        // Plan a partial overlap over "gamma" (11..16).
        val partialSel = ExactTextSelection(
            text = "gamma",
            range = TextSourceRange(TextSourcePosition(0, 0, 11), TextSourcePosition(0, 0, 16), WordRange(2, 3)),
        )
        val overlapPlan = (mutationStore.planHighlight(book.id, partialSel, HighlightMarker.LILAC.id, source, 300L) as HighlightPlanResult.Ready).plan
        assertTrue(overlapPlan.requiresConfirmation)

        // Commit without confirmation is rejected and mutates nothing.
        assertTrue(mutationStore.commitHighlightPlan(overlapPlan, confirmedOverlapReplacement = false) is HighlightCommitResult.ConfirmationRequired)
        assertEquals(listOf(linkedBeforeSplit), db.highlightDao().forBook(book.id))

        // Confirm and apply overlap split -> 3 fragments; note's word range stays completely untouched!
        val appliedSplit = mutationStore.commitHighlightPlan(overlapPlan, confirmedOverlapReplacement = true) as HighlightCommitResult.Applied
        assertEquals(3, db.highlightDao().forBook(book.id).size)
        assertEquals(originalNote, db.readerDao().note(noteId))

        // Re-committing the now-stale plan is rejected cleanly!
        assertEquals(
            HighlightCommitResult.StalePlan,
            mutationStore.commitHighlightPlan(overlapPlan, confirmedOverlapReplacement = true),
        )

        // Undo restores the EXACT original single linked highlight in one atomic operation.
        assertEquals(HighlightUndoResult.Restored, mutationStore.undoHighlightMutation(appliedSplit.undoToken))
        assertEquals(listOf(linkedBeforeSplit), db.highlightDao().forBook(book.id))

        // Repeating the exact same undo token is rejected as stale.
        assertEquals(HighlightUndoResult.StaleUndo, mutationStore.undoHighlightMutation(appliedSplit.undoToken))
    }

    @Test
    fun inspectorRecolorAndRemoveSupportUndoAndRejectStaleUndoAfterSubsequentEdit() = runBlocking {
        db.readerDao().addBook(book)
        val sel = ExactTextSelection(
            text = "beta",
            range = TextSourceRange(TextSourcePosition(0, 0, 6), TextSourcePosition(0, 0, 10), WordRange(1, 2)),
        )
        val plan = (mutationStore.planHighlight(book.id, sel, HighlightMarker.SKY.id, source, 100L) as HighlightPlanResult.Ready).plan
        val created = (mutationStore.commitHighlightPlan(plan) as HighlightCommitResult.Applied).highlights.single()

        val recolored = mutationStore.recolorHighlight(created.id, HighlightMarker.ROSE.id, 200L) as HighlightCommitResult.Applied
        assertEquals(HighlightMarker.ROSE.id, db.highlightDao().byId(created.id)?.markerId)

        // Another edit occurs -> previous recolor undo token is now stale and must be rejected!
        val removed = mutationStore.removeHighlight(created.id) as HighlightCommitResult.Applied
        assertTrue(db.highlightDao().forBook(book.id).isEmpty())
        assertEquals(HighlightUndoResult.StaleUndo, mutationStore.undoHighlightMutation(recolored.undoToken))

        // Latest remove undo succeeds and restores Rose highlight.
        assertEquals(HighlightUndoResult.Restored, mutationStore.undoHighlightMutation(removed.undoToken))
        assertEquals(HighlightMarker.ROSE.id, db.highlightDao().byId(created.id)?.markerId)
    }
}
