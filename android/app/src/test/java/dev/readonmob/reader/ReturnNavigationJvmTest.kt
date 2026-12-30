package dev.readonmob.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReturnNavigationJvmTest {

    @Test
    fun searchBookHitReturnsToSearchWithQueryAnchorAndFocusedResult() {
        val initial = NavigationState(
            destination = AppDestination.SEARCH,
            searchAnchor = ListScrollAnchor(index = 7, offset = 42),
        )

        val opened = initial.openBookFromSearch(
            resultId = "book:b1:2:140",
            query = "lantern",
            resultKind = SearchResultKind.BOOK,
        )
        assertEquals(AppDestination.SEARCH, opened.destination)
        assertEquals(1, opened.returnStack.size)
        assertEquals("book:b1:2:140", opened.focusedSearchResultId)

        val returned = opened.returnFromReader(targetStillAvailable = true)
        assertEquals(AppDestination.SEARCH, returned.state.destination)
        assertEquals(ListScrollAnchor(index = 7, offset = 42), returned.state.searchAnchor)
        assertEquals("book:b1:2:140", returned.state.focusedSearchResultId)
        assertEquals("lantern", returned.restoreSearchQuery)
        assertNull(returned.state.missingSearchResultKind)
        assertTrue(returned.state.returnStack.isEmpty())
    }

    @Test
    fun searchNoteHitOpensExactNoteClearsConflictingFiltersAndRestoresBothOnBack() {
        val savedFilters = NotesFilterState(
            mode = NotesFilterMode.STARRED,
            selectedBookId = "other-book",
            selectedCategoryId = "cat-1",
        )
        val initial = NavigationState(
            destination = AppDestination.SEARCH,
            notesFilters = savedFilters,
            notesAnchor = ListScrollAnchor(index = 3, offset = 18),
            searchAnchor = ListScrollAnchor(index = 5, offset = 90),
        )

        val opened = initial.openNoteFromSearch(
            resultId = "note:n-42",
            noteId = "n-42",
            query = "harbor",
            noteVisibleInCurrentFilters = false,
        )
        assertEquals(AppDestination.NOTES, opened.destination)
        assertEquals("n-42", opened.focusedNoteId)
        assertEquals(NotesFilterState(), opened.notesFilters)
        assertEquals(AppDestination.SEARCH, opened.activeReturnOrigin)

        val returned = opened.navigateBack(targetStillAvailable = true)
        assertEquals(AppDestination.SEARCH, returned.state.destination)
        assertEquals("harbor", returned.restoreSearchQuery)
        assertEquals(ListScrollAnchor(index = 5, offset = 90), returned.state.searchAnchor)
        assertEquals("note:n-42", returned.state.focusedSearchResultId)
        assertEquals(savedFilters, returned.state.notesFilters)
        assertEquals(ListScrollAnchor(index = 3, offset = 18), returned.state.notesAnchor)
        assertNull(returned.state.focusedNoteId)
    }

    @Test
    fun searchJournalHitToSourceAndTwoStepBackRestoresJournalThenSearch() {
        val initial = NavigationState(
            destination = AppDestination.SEARCH,
            searchAnchor = ListScrollAnchor(index = 4, offset = 24),
            journalAnchor = ListScrollAnchor(index = 1, offset = 10),
        )

        val inJournal = initial.openJournalFromSearch(
            resultId = "journal:j-9",
            entryId = "j-9",
            query = "river",
        )
        assertEquals(AppDestination.JOURNAL, inJournal.destination)
        assertEquals("j-9", inJournal.focusedJournalEntryId)
        assertEquals(AppDestination.SEARCH, inJournal.activeReturnOrigin)

        val scrolledJournal = inJournal.updateJournalAnchor(ListScrollAnchor(index = 6, offset = 35))
        val inReader = scrolledJournal.openSourceFromCurrentDestination()
        assertEquals(2, inReader.returnStack.size)

        val backToJournal = inReader.returnFromReader(targetStillAvailable = true)
        assertEquals(AppDestination.JOURNAL, backToJournal.state.destination)
        assertEquals("j-9", backToJournal.state.focusedJournalEntryId)
        assertEquals(ListScrollAnchor(index = 6, offset = 35), backToJournal.state.journalAnchor)
        assertEquals(AppDestination.SEARCH, backToJournal.state.activeReturnOrigin)

        val backToSearch = backToJournal.state.navigateBack(targetStillAvailable = true)
        assertEquals(AppDestination.SEARCH, backToSearch.state.destination)
        assertEquals("river", backToSearch.restoreSearchQuery)
        assertEquals(ListScrollAnchor(index = 4, offset = 24), backToSearch.state.searchAnchor)
        assertEquals("journal:j-9", backToSearch.state.focusedSearchResultId)
        assertNull(backToSearch.state.focusedJournalEntryId)
        assertTrue(backToSearch.state.returnStack.isEmpty())
    }

    @Test
    fun disappearedItemRetainsSearchAnchorAndRecordsMissingKindOnBack() {
        val opened = NavigationState(
            destination = AppDestination.SEARCH,
            searchAnchor = ListScrollAnchor(index = 9, offset = 50),
        ).openJournalFromSearch(
            resultId = "journal:deleted-1",
            entryId = "deleted-1",
            query = "echo",
        )

        val returned = opened.navigateBack(targetStillAvailable = false)
        assertEquals(AppDestination.SEARCH, returned.state.destination)
        assertEquals("echo", returned.restoreSearchQuery)
        assertEquals(ListScrollAnchor(index = 9, offset = 50), returned.state.searchAnchor)
        assertNull(returned.state.focusedSearchResultId)
        assertEquals(SearchResultKind.JOURNAL, returned.state.missingSearchResultKind)
        assertTrue(returned.shouldRefreshSearch)
    }

    @Test
    fun notesOpenPassagePreservesFiltersAndAnchorAcrossReaderReturn() {
        val filters = NotesFilterState(
            selectedBookId = "book-a",
            selectedCategoryId = "cat-b",
            quotesOnly = true,
        )
        val initial = NavigationState(
            destination = AppDestination.NOTES,
            notesFilters = filters,
            notesAnchor = ListScrollAnchor(index = 8, offset = 120),
        )

        val opened = initial.openSourceFromCurrentDestination()
        val returned = opened.returnFromReader(targetStillAvailable = true)

        assertEquals(AppDestination.NOTES, returned.state.destination)
        assertEquals(filters, returned.state.notesFilters)
        assertEquals(ListScrollAnchor(index = 8, offset = 120), returned.state.notesAnchor)
    }

    @Test
    fun explicitTabSelectionClearsReturnStackAndRestoresTemporaryNoteFilters() {
        val originalFilters = NotesFilterState(mode = NotesFilterMode.STARRED, selectedBookId = "b1")
        val inNotesFromSearch = NavigationState(
            destination = AppDestination.SEARCH,
            notesFilters = originalFilters,
        ).openNoteFromSearch(
            resultId = "note:n1",
            noteId = "n1",
            query = "tide",
            noteVisibleInCurrentFilters = false,
        )

        val switched = inNotesFromSearch.selectTab(AppDestination.LIBRARY)
        assertEquals(AppDestination.LIBRARY, switched.destination)
        assertTrue(switched.returnStack.isEmpty())
        assertNull(switched.focusedNoteId)
        assertEquals(originalFilters, switched.notesFilters)
    }

    @Test
    fun resolvesExactLazyListIndicesForJournal() {
        val sections = listOf(
            listOf("j1", "j2"),
            emptyList(),
            listOf("j3"),
        )
        // leading=1 (header):
        // section 0: header(1), j1(2), j2(3), add(4)
        // section 1: header(5), empty(6), add(7)
        // section 2: header(8), j3(9), add(10)
        assertEquals(2, findJournalEntryListIndex(sections, targetEntryId = "j1", leadingItemCount = 1))
        assertEquals(3, findJournalEntryListIndex(sections, targetEntryId = "j2", leadingItemCount = 1))
        assertEquals(9, findJournalEntryListIndex(sections, targetEntryId = "j3", leadingItemCount = 1))
        assertNull(findJournalEntryListIndex(sections, targetEntryId = "gone", leadingItemCount = 1))
    }

    @Test
    fun roundTripsNavigationStateThroughSerializableSnapshot() {
        val original = NavigationState(
            destination = AppDestination.NOTES,
            returnStack = listOf(
                ReturnStackEntry(
                    origin = AppDestination.SEARCH,
                    searchQuery = "lantern",
                    searchAnchor = ListScrollAnchor(index = 4, offset = 66),
                    selectedResultId = "note:n9",
                    selectedResultKind = SearchResultKind.NOTE,
                    savedNotesFilters = NotesFilterState(NotesFilterMode.STARRED, "b1", "c1", quotesOnly = true),
                    savedNotesAnchor = ListScrollAnchor(index = 2, offset = 15),
                ),
            ),
            libraryAnchor = ListScrollAnchor(index = 3, offset = 12),
            notesFilters = NotesFilterState(NotesFilterMode.ALL, null, null),
            notesAnchor = ListScrollAnchor(index = 1, offset = 5),
            journalAnchor = ListScrollAnchor(index = 5, offset = 20),
            searchAnchor = ListScrollAnchor(index = 4, offset = 66),
            focusedNoteId = "n9",
            focusedJournalEntryId = null,
            focusedSearchResultId = "note:n9",
            missingSearchResultKind = null,
            focusToken = 2,
        )

        val encoded = NavigationStateCodec.encode(original)
        val decoded = NavigationStateCodec.decode(encoded)

        assertEquals(original, decoded)
        assertFalse(encoded.isEmpty())
    }

    /** Version 2 is what 1.3.0 leaves behind when Android closes the app in the background. */
    @Test
    fun aSavedQuotesTabOpensAsAllWithQuotesOnly() {
        fun saved(filters: String) = "2;5:NOTES;0;0;$filters" + "1;5;0;0;0;0;" + "-1;-1;-1;-1;" + "0;0;"
        assertEquals(
            NotesFilterState(NotesFilterMode.ALL, "b1", "c1", quotesOnly = true),
            NavigationStateCodec.decode(saved("6:QUOTES;2:b1;2:c1;-1;")).notesFilters,
        )
        val marked = NavigationStateCodec.decode(saved("10:HIGHLIGHTS;-1;-1;3:sky;"))
        assertEquals("A color without a book has no place in the filter", NotesFilterState(NotesFilterMode.HIGHLIGHTS), marked.notesFilters)
        assertEquals(ListScrollAnchor(1, 5), marked.notesAnchor)
        assertEquals("A category needs a book", NotesFilterState(), NavigationStateCodec.decode(saved("3:ALL;-1;2:c1;-1;")).notesFilters)
    }
}
