package dev.readonmob.reader.library

import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.LibraryBookItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryBrowseLayoutJvmTest {
    @Test
    fun onlyABookInTheListWithASavedPlaceExpands() {
        val saved = bookItem("1", resumeWord = 15)
        val unread = bookItem("2", resumeWord = null)
        assertTrue(LibraryBrowseLayout.canExpandSavedPlace(saved))
        assertFalse(LibraryBrowseLayout.canExpandSavedPlace(unread))
        val books = listOf(saved, unread)
        assertEquals(saved.book.id, LibraryBrowseLayout.resolveExpandedBookId(books, saved.book.id))
        assertNull(LibraryBrowseLayout.resolveExpandedBookId(books, unread.book.id))
        assertNull(LibraryBrowseLayout.resolveExpandedBookId(books, null))
        assertNull(LibraryBrowseLayout.resolveExpandedBookId(books, "9".repeat(64)))
    }

    @Test
    fun rejectsFinishedBooksWithoutActiveRunFromSavedPlaceExpansion() {
        val finished = LibraryBookItem(
            book = BookEntity("f".repeat(64), "Finished Book", "Author", wordCount = 500, importedAtMillis = 1),
            finishedRunCount = 1,
            hasActiveRun = false,
            firstFinishedAtMillis = 500L,
            activeResumeWord = null,
        )
        assertFalse(LibraryBrowseLayout.canExpandSavedPlace(finished))
        assertNull(LibraryBrowseLayout.resolveExpandedBookId(listOf(finished), finished.book.id))
    }

    private fun bookItem(suffix: String, resumeWord: Int?): LibraryBookItem = LibraryBookItem(
        book = BookEntity(
            id = suffix.repeat(64).take(64),
            title = "Book $suffix",
            author = "Author $suffix",
            wordCount = 500,
            importedAtMillis = suffix.toLong(),
        ),
        finishedRunCount = 0,
        hasActiveRun = resumeWord != null,
        firstFinishedAtMillis = null,
        activeResumeWord = resumeWord,
    )
}
