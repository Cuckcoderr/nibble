package dev.readonmob.reader.library

import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.data.ShelfEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BookDetailsModelJvmTest {
    private val sampleBook = BookEntity(
        id = "a".repeat(64),
        title = "The Left Hand of Darkness",
        author = "Ursula K. Le Guin",
        wordCount = 80_000,
        importedAtMillis = 1_000L,
    )

    @Test
    fun primaryActionUsesReadForBrandNewBookAndActiveRunWithoutSavedWord() {
        val brandNew = LibraryBookItem(
            book = sampleBook,
            finishedRunCount = 0,
            hasActiveRun = false,
            firstFinishedAtMillis = null,
            activeResumeWord = null,
        )
        val startedWithoutSave = LibraryBookItem(
            book = sampleBook,
            finishedRunCount = 0,
            hasActiveRun = true,
            firstFinishedAtMillis = null,
            activeResumeWord = null,
        )

        val newPresentation = resolveBookDetailsPresentation(brandNew)
        val startedPresentation = resolveBookDetailsPresentation(startedWithoutSave)

        assertEquals(PrimaryReadingAction.READ, newPresentation.primaryAction)
        assertFalse(newPresentation.hasSavedPosition)
        assertEquals(BookReadingStatus.READING, newPresentation.status)
        assertTrue(newPresentation.showMarkFinishedAction)
        assertFalse(newPresentation.showRereadAction)
        assertFalse(newPresentation.showReadingHistory)
        assertFalse(newPresentation.showShelvesSection)

        assertEquals(PrimaryReadingAction.READ, startedPresentation.primaryAction)
        assertFalse(startedPresentation.hasSavedPosition)
    }

    @Test
    fun primaryActionUsesResumeReadingWhenSavedAtWordZeroOrLater() {
        val savedAtZero = LibraryBookItem(
            book = sampleBook,
            finishedRunCount = 0,
            hasActiveRun = true,
            firstFinishedAtMillis = null,
            activeResumeWord = 0,
        )
        val savedMidBook = savedAtZero.copy(activeResumeWord = 240)
        val invalidNegative = savedAtZero.copy(activeResumeWord = -1)

        val zeroPresentation = resolveBookDetailsPresentation(savedAtZero)
        val midPresentation = resolveBookDetailsPresentation(savedMidBook)
        val invalidPresentation = resolveBookDetailsPresentation(invalidNegative)

        assertEquals(PrimaryReadingAction.RESUME_READING, zeroPresentation.primaryAction)
        assertTrue(zeroPresentation.hasSavedPosition)
        assertEquals(PrimaryReadingAction.RESUME_READING, midPresentation.primaryAction)
        assertTrue(midPresentation.hasSavedPosition)
        assertEquals(PrimaryReadingAction.READ, invalidPresentation.primaryAction)
        assertFalse(invalidPresentation.hasSavedPosition)
    }

    @Test
    fun finishedBookUsesReadAndShowsDeliberateRereadHistoryAndShelves() {
        val finishedOnce = LibraryBookItem(
            book = sampleBook,
            finishedRunCount = 1,
            hasActiveRun = false,
            firstFinishedAtMillis = 1_700_000_000_000L,
            activeResumeWord = 12, // Stale value must not flip a finished book to Resume reading.
        )
        val finishedMany = finishedOnce.copy(finishedRunCount = 3, activeResumeWord = null)

        val once = resolveBookDetailsPresentation(finishedOnce)
        val many = resolveBookDetailsPresentation(finishedMany)

        assertEquals(PrimaryReadingAction.READ, once.primaryAction)
        assertFalse(once.hasSavedPosition)
        assertEquals(BookReadingStatus.FINISHED_ONCE, once.status)
        assertFalse(once.showMarkFinishedAction)
        assertTrue(once.showRereadAction)
        assertTrue(once.showReadingHistory)
        assertFalse(once.isRereadInProgress)
        assertTrue(once.showShelvesSection)
        assertEquals(1_700_000_000_000L, once.firstFinishedAtMillis)

        assertEquals(BookReadingStatus.FINISHED_MANY, many.status)
        assertEquals(3, many.finishedRunCount)
        assertTrue(many.showRereadAction)
    }

    @Test
    fun activeRereadPreservesPriorFinishHistoryAndResumesAtWordZero() {
        val rereadAtZero = LibraryBookItem(
            book = sampleBook,
            finishedRunCount = 2,
            hasActiveRun = true,
            firstFinishedAtMillis = 1_700_000_000_000L,
            activeResumeWord = 0,
        )
        val rereadBeforeSave = rereadAtZero.copy(activeResumeWord = null)

        val saved = resolveBookDetailsPresentation(rereadAtZero)
        val unsaved = resolveBookDetailsPresentation(rereadBeforeSave)

        assertEquals(PrimaryReadingAction.RESUME_READING, saved.primaryAction)
        assertTrue(saved.hasSavedPosition)
        assertEquals(BookReadingStatus.READING, saved.status)
        assertTrue(saved.showMarkFinishedAction)
        assertFalse(saved.showRereadAction)
        assertTrue(saved.showReadingHistory)
        assertTrue(saved.isRereadInProgress)
        assertTrue(saved.showShelvesSection)
        assertEquals(2, saved.finishedRunCount)

        assertEquals(PrimaryReadingAction.READ, unsaved.primaryAction)
        assertFalse(unsaved.hasSavedPosition)
        assertTrue(unsaved.isRereadInProgress)
    }

    @Test
    fun resolvesAssignedShelfNamesInShelfOrder() {
        val shelves = listOf(
            ShelfEntity("s1", "Favorites", position = 0, createdAtMillis = 10L),
            ShelfEntity("s2", "Sci-Fi", position = 1, createdAtMillis = 20L),
            ShelfEntity("s3", "Re-reads", position = 2, createdAtMillis = 30L),
        )

        assertEquals(listOf("Favorites", "Re-reads"), resolveShelfNames(shelves, setOf("s3", "s1", "missing")))
        assertEquals(emptyList<String>(), resolveShelfNames(shelves, emptySet()))
    }
}
