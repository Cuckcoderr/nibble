package dev.readonmob.reader.text

import android.content.Context
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.AnnotationStore
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.BookCategoryStore
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.HighlightMutationStore
import dev.readonmob.reader.data.ImmutableBookSource
import dev.readonmob.reader.data.ImmutableSourceBlock
import dev.readonmob.reader.data.NoteSaveRequest
import dev.readonmob.reader.data.ReaderDatabase
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReaderHighlightControllerJvmTest {
    private lateinit var context: Context
    private lateinit var database: ReaderDatabase
    private lateinit var annotationStore: AnnotationStore
    private lateinit var mutationStore: HighlightMutationStore
    private lateinit var categoryStore: BookCategoryStore

    private val bookId = "b".repeat(64)
    private val repeatedText = "The silver lantern lit the dark harbor quay. The silver lantern lit the wide harbor pier."
    private val blockWords = Regex("[A-Za-z']+").findAll(repeatedText).mapIndexed { index, match ->
        SourceWordSpan(index, match.range.first, match.range.last + 1)
    }.toList()
    private val bookSource = ImmutableBookSource(
        bookWordCount = blockWords.size,
        blocks = listOf(ImmutableSourceBlock(0, 0, repeatedText, blockWords)),
    )

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(context, ReaderDatabase::class.java)
            // Keep Room transactions and invalidation signals on the test scheduler's thread.
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .allowMainThreadQueries()
            .build()
        annotationStore = AnnotationStore(database)
        mutationStore = HighlightMutationStore(database)
        categoryStore = BookCategoryStore(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun savesSecondOccurrenceRequiresOverlapConfirmationAndUndoesAtomically() = runTest {
        seedBook()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        val controller = ReaderHighlightController(
            bookId = bookId,
            scope = controllerScope,
            annotationStore = annotationStore,
            mutationStore = mutationStore,
            categoryStore = categoryStore,
            loadChapterSource = { bookSource },
            clock = { 1_000L },
            ioDispatcher = dispatcher,
        )
        try {
            controllerScope.advanceUntilIdle()

            // Highlight second "silver lantern" in Sage.
            val secondStart = repeatedText.indexOf("silver lantern", startIndex = repeatedText.indexOf("silver lantern") + 1)
            val secondEnd = secondStart + "silver lantern".length
            val secondSelection = ExactTextSelection(
                text = "silver lantern",
                range = TextSourceRange(
                    start = TextSourcePosition(0, 0, secondStart),
                    endExclusive = TextSourcePosition(0, 0, secondEnd),
                    wordRange = WordRange(9, 11),
                ),
            )
            controller.mark(category(HighlightMarker.SAGE), secondSelection)
            controllerScope.advanceUntilIdle()

            val afterCreate = controller.state.value
            assertEquals(1, afterCreate.highlights.size)
            assertEquals(HighlightMarker.SAGE.id, afterCreate.highlights.single().markerId)
            assertEquals(secondStart, afterCreate.highlights.single().startCharOffset)
            assertEquals(0L, afterCreate.clearSelectionToken)
            assertEquals(1L, afterCreate.inkAnimationToken)
            assertNotNull(afterCreate.undoBanner)

            // Reopening on a shorter page must resolve the entire quote without a warm chapter cache.
            val reopened = ReaderHighlightController(
                bookId, controllerScope, annotationStore, mutationStore, categoryStore, { bookSource }, ioDispatcher = dispatcher,
            )
            try {
                val mark = afterCreate.highlights.single()
                assertEquals("silver lantern", reopened.resolveExcerpt(mark))
                assertNull(reopened.resolveExcerpt(mark.copy(endCharOffset = repeatedText.length + 1)))
                assertNull(reopened.resolveExcerpt(mark.copy(bookId = "c".repeat(64))))
            } finally {
                reopened.dispose()
            }

            // Attach a note to that highlight so we prove partial overlap preserves the linked note on unaffected pieces.
            val noteId = UUID.randomUUID().toString()
            annotationStore.saveNote(
                NoteSaveRequest(
                    noteId = noteId,
                    bookId = bookId,
                    startWord = 9,
                    endWordExclusive = 11,
                    excerpt = "silver lantern",
                    body = "Private note",
                    linkedHighlightIds = listOf(afterCreate.highlights.single().id),
                    nowMillis = 1_100L,
                ),
            )
            controllerScope.advanceUntilIdle()

            // Partial overlap ("lantern lit") requires confirmation and does NOT clear selection yet.
            val overlapStart = repeatedText.indexOf("lantern lit", startIndex = secondStart)
            val overlapEnd = overlapStart + "lantern lit".length
            val overlapSelection = ExactTextSelection(
                text = "lantern lit",
                range = TextSourceRange(
                    start = TextSourcePosition(0, 0, overlapStart),
                    endExclusive = TextSourcePosition(0, 0, overlapEnd),
                    wordRange = WordRange(10, 12),
                ),
            )
            controller.mark(category(HighlightMarker.ROSE), overlapSelection)
            controllerScope.advanceUntilIdle()

            val pendingState = controller.state.value
            assertNotNull(pendingState.pendingOverlap)
            assertEquals(1, pendingState.highlights.size)
            assertEquals(0L, pendingState.clearSelectionToken)

            // Confirming splits into unaffected Sage piece (still linked to note!) + new Rose piece.
            controller.confirmOverlap()
            controllerScope.advanceUntilIdle()

            val splitState = controller.state.value
            assertNull(splitState.pendingOverlap)
            assertEquals(2, splitState.highlights.size)
            assertEquals(0L, splitState.clearSelectionToken)
            val sagePiece = splitState.highlights.single { it.markerId == HighlightMarker.SAGE.id }
            val rosePiece = splitState.highlights.single { it.markerId == HighlightMarker.ROSE.id }
            assertEquals(noteId, sagePiece.noteId)
            assertNull(rosePiece.noteId)

            // Undo restores the single original Sage mark atomically.
            controller.undo()
            controllerScope.advanceUntilIdle()
            assertEquals(1, controller.state.value.highlights.size)
            assertEquals(HighlightMarker.SAGE.id, controller.state.value.highlights.single().markerId)
            assertEquals(noteId, controller.state.value.highlights.single().noteId)
        } finally {
            controller.dispose()
        }
    }

    @Test
    fun retainsSelectionOnSourceErrorAndAllowsRetryWithoutDataLoss() = runTest {
        seedBook()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        var shouldFail = true
        val controller = ReaderHighlightController(
            bookId = bookId,
            scope = controllerScope,
            annotationStore = annotationStore,
            mutationStore = mutationStore,
            categoryStore = categoryStore,
            loadChapterSource = {
                if (shouldFail) throw IOException("Index missing")
                bookSource
            },
            clock = { 2_000L },
            ioDispatcher = dispatcher,
        )
        try {
            controllerScope.advanceUntilIdle()
            val start = repeatedText.indexOf("harbor quay")
            val end = start + "harbor quay".length
            val selection = ExactTextSelection(
                text = "harbor quay",
                range = TextSourceRange(
                    start = TextSourcePosition(0, 0, start),
                    endExclusive = TextSourcePosition(0, 0, end),
                    wordRange = WordRange(6, 8),
                ),
            )
            controller.mark(category(HighlightMarker.HONEY), selection)
            controllerScope.advanceUntilIdle()

            val failed = controller.state.value
            assertNotNull(failed.saveFailure)
            assertEquals(0L, failed.clearSelectionToken)
            assertTrue(failed.highlights.isEmpty())

            // Retry after source recovers succeeds and keeps the words chosen for a note.
            shouldFail = false
            controller.retry()
            controllerScope.advanceUntilIdle()

            val recovered = controller.state.value
            assertNull(recovered.saveFailure)
            assertEquals(1, recovered.highlights.size)
            assertEquals(0L, recovered.clearSelectionToken)

            // Removing the highlight leaves undo available and restores cleanly.
            val createdId = recovered.highlights.single().id
            controller.chooseMark(createdId)
            assertEquals(createdId, controller.state.value.chosenMarkId)
            controller.removeMark(createdId)
            controllerScope.advanceUntilIdle()
            assertTrue(controller.state.value.highlights.isEmpty())
            assertNull(controller.state.value.chosenMarkId)

            controller.undo()
            controllerScope.advanceUntilIdle()
            assertEquals(1, controller.state.value.highlights.size)
        } finally {
            controller.dispose()
        }
    }

    /** A note follows its mark into another category, and one Undo brings both back. */
    @Test
    fun movingAMarkTakesItsNoteAlongAndUndoReturnsBoth() = runTest {
        seedBook()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        val controller = ReaderHighlightController(
            bookId, controllerScope, annotationStore, mutationStore, categoryStore, { bookSource }, ioDispatcher = dispatcher,
        )
        try {
            controllerScope.advanceUntilIdle()
            val (first, second) = controller.state.value.categories
            val words = requireNotNull(bookSource.wholeWords(0, WordRange(1, 3)))
            assertEquals("silver lantern", words.text)
            controller.mark(first, words)
            controllerScope.advanceUntilIdle()
            val mark = controller.state.value.highlights.single()
            assertEquals(first.id, mark.categoryId)
            val noteId = UUID.randomUUID().toString()
            annotationStore.saveNote(
                NoteSaveRequest(
                    noteId = noteId, bookId = bookId, startWord = 1, endWordExclusive = 3, excerpt = words.text, body = "Mine",
                    categoryId = first.id, linkedHighlightIds = listOf(mark.id), nowMillis = 1_100L,
                ),
            )
            controllerScope.advanceUntilIdle()

            assertEquals(first.id, database.readerDao().note(noteId)?.categoryId)
            controller.chooseMark(mark.id)
            controller.moveMark(mark.id, second)
            controllerScope.advanceUntilIdle()
            assertEquals(second.id, database.readerDao().note(noteId)?.categoryId)
            assertEquals(second.color.id, controller.state.value.highlights.single().markerId)
            assertEquals(second, controller.state.value.undoBanner?.category)
            assertEquals("Note can follow on the open mark", mark.id, controller.state.value.chosenMarkId)

            controller.undo()
            controllerScope.advanceUntilIdle()
            assertEquals(first.id, database.readerDao().note(noteId)?.categoryId)
            assertEquals(first.id, controller.state.value.highlights.single().categoryId)
            assertNull(controller.state.value.undoBanner)
        } finally {
            controller.dispose()
        }
    }

    @Test
    fun aMarkMadeJustBeforeLeavingIsSaved() = runTest {
        seedBook()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        val asked = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val controller = ReaderHighlightController(
            bookId, controllerScope, annotationStore, mutationStore, categoryStore,
            loadChapterSource = {
                asked.complete(Unit)
                gate.await()
                bookSource
            },
            ioDispatcher = dispatcher,
        )
        controllerScope.advanceUntilIdle()
        controller.mark(category(HighlightMarker.SAGE), requireNotNull(bookSource.wholeWords(0, WordRange(1, 3))))
        controllerScope.advanceUntilIdle()
        assertTrue(asked.isCompleted)

        controllerScope.cancel()
        gate.complete(Unit)
        controllerScope.advanceUntilIdle()

        assertEquals(1, annotationStore.observeHighlightsForBook(bookId).first().size)
    }

    @Test
    fun undoStaysOnTheSamePassage() = runTest {
        seedBook()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        val controller = ReaderHighlightController(
            bookId, controllerScope, annotationStore, mutationStore, categoryStore, { bookSource }, ioDispatcher = dispatcher,
        )
        try {
            val passage = TextSlide(listOf(TextParagraph(repeatedText)), 0, blockWords.size)
            controller.showPassage(passage)
            controllerScope.advanceUntilIdle()
            controller.mark(category(HighlightMarker.SAGE), requireNotNull(bookSource.wholeWords(0, WordRange(1, 3))))
            controllerScope.advanceUntilIdle()
            assertNotNull(controller.state.value.undoBanner)

            controller.showPassage(passage.copy())
            assertNotNull(controller.state.value.undoBanner)
            controller.keepForTurn()
            val turned = controller.state.value
            assertNotNull(turned.undoBanner)
            assertEquals(0L to 0L, turned.inkAnimationToken to turned.clearSelectionToken)

            controller.showPassage(TextSlide(listOf(TextParagraph("The next words.")), 20, 23))
            assertNull(controller.state.value.undoBanner)
        } finally {
            controller.dispose()
        }
    }

    /** The book's own category with this color. */
    /** The question stayed open while the old mark went away in Notes. Change then failed and saved nothing. */
    @Test
    fun agreeingAfterTheOldMarkIsGoneStillMarksTheWords() = runTest {
        seedBook()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val controller = ReaderHighlightController(
            bookId, scope, annotationStore, mutationStore, categoryStore, { bookSource }, ioDispatcher = dispatcher,
        )
        try {
            controller.mark(category(HighlightMarker.SAGE), checkNotNull(bookSource.wholeWords(0, WordRange(1, 3))))
            scope.advanceUntilIdle()
            controller.mark(category(HighlightMarker.ROSE), checkNotNull(bookSource.wholeWords(0, WordRange(2, 5))))
            scope.advanceUntilIdle()
            assertNotNull(controller.state.value.pendingOverlap)
            mutationStore.removeHighlight(controller.state.value.highlights.single().id)

            controller.confirmOverlap()
            scope.advanceUntilIdle()

            assertNull(controller.state.value.saveFailure)
            assertNull(controller.state.value.pendingOverlap)
            assertEquals(listOf(HighlightMarker.ROSE.id to 2), controller.state.value.highlights.map { it.markerId to it.startWord })
        } finally {
            controller.dispose()
        }
    }

    private suspend fun category(color: HighlightMarker): BookCategory = categoryStore.forBook(bookId).first { it.color == color }

    private suspend fun seedBook() {
        database.readerDao().addBook(
            BookEntity(
                id = bookId,
                title = "Harbor Notes",
                author = "A. Author",
                wordCount = blockWords.size,
                importedAtMillis = 500L,
            ),
        )
    }
}
