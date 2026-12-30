package dev.readonmob.reader

internal enum class AppDestination {
    LIBRARY,
    NOTES,
    JOURNAL,
    SEARCH,
    PROFILE,
}

internal enum class NotesFilterMode {
    ALL,
    STARRED,
    HIGHLIGHTS,
}

internal data class NotesFilterState(
    val mode: NotesFilterMode = NotesFilterMode.ALL,
    val selectedBookId: String? = null,
    val selectedCategoryId: String? = null,
    val quotesOnly: Boolean = false,
) {
    /** The tab alone is not a filter. */
    val isFiltered: Boolean get() = selectedBookId != null || quotesOnly
}

internal data class ListScrollAnchor(
    val index: Int = 0,
    val offset: Int = 0,
)

internal enum class SearchResultKind {
    BOOK,
    NOTE,
    JOURNAL,
}

internal data class ReturnStackEntry(
    val origin: AppDestination,
    val searchQuery: String? = null,
    val searchAnchor: ListScrollAnchor? = null,
    val selectedResultId: String? = null,
    val selectedResultKind: SearchResultKind? = null,
    val savedNotesFilters: NotesFilterState? = null,
    val savedNotesAnchor: ListScrollAnchor? = null,
    val savedJournalAnchor: ListScrollAnchor? = null,
    val savedFocusedNoteId: String? = null,
    val savedFocusedJournalEntryId: String? = null,
)

internal data class BackNavigationResult(
    val state: NavigationState,
    val poppedEntry: ReturnStackEntry? = null,
    val restoreSearchQuery: String? = null,
    val shouldRefreshSearch: Boolean = false,
)

internal data class NavigationState(
    val destination: AppDestination = AppDestination.LIBRARY,
    val returnStack: List<ReturnStackEntry> = emptyList(),
    val libraryAnchor: ListScrollAnchor = ListScrollAnchor(),
    val notesFilters: NotesFilterState = NotesFilterState(),
    val notesAnchor: ListScrollAnchor = ListScrollAnchor(),
    val journalAnchor: ListScrollAnchor = ListScrollAnchor(),
    val searchAnchor: ListScrollAnchor = ListScrollAnchor(),
    val focusedNoteId: String? = null,
    val focusedJournalEntryId: String? = null,
    val focusedSearchResultId: String? = null,
    val missingSearchResultKind: SearchResultKind? = null,
    val focusToken: Int = 0,
) {
    val activeReturnOrigin: AppDestination?
        get() = returnStack.lastOrNull()?.origin

    fun selectTab(target: AppDestination): NavigationState {
        val restoredNotesFilters = if (target != AppDestination.NOTES) {
            returnStack.firstOrNull { it.origin == AppDestination.SEARCH && it.savedNotesFilters != null }?.savedNotesFilters
                ?: notesFilters
        } else {
            notesFilters
        }
        return copy(
            destination = target,
            returnStack = emptyList(),
            notesFilters = restoredNotesFilters,
            focusedNoteId = null,
            focusedJournalEntryId = null,
            missingSearchResultKind = null,
        )
    }

    fun updateNotesFilters(filters: NotesFilterState): NavigationState = copy(
        notesFilters = filters,
        notesAnchor = ListScrollAnchor(),
        focusedNoteId = null,
    )

    fun updateNotesAnchor(anchor: ListScrollAnchor): NavigationState = copy(notesAnchor = anchor)

    fun updateJournalAnchor(anchor: ListScrollAnchor): NavigationState = copy(journalAnchor = anchor)

    fun updateSearchAnchor(anchor: ListScrollAnchor): NavigationState = copy(searchAnchor = anchor)

    fun onSearchQueryEdited(): NavigationState = copy(
        searchAnchor = ListScrollAnchor(),
        focusedSearchResultId = null,
        missingSearchResultKind = null,
    )

    fun dismissMissingSearchResult(): NavigationState = copy(missingSearchResultKind = null)

    fun dismissFocusedItem(): NavigationState = copy(
        focusedNoteId = null,
        focusedJournalEntryId = null,
    )

    fun openBookFromSearch(
        resultId: String,
        query: String,
        resultKind: SearchResultKind = SearchResultKind.BOOK,
    ): NavigationState {
        val entry = ReturnStackEntry(
            origin = AppDestination.SEARCH,
            searchQuery = query,
            searchAnchor = searchAnchor,
            selectedResultId = resultId,
            selectedResultKind = resultKind,
        )
        return copy(
            returnStack = returnStack + entry,
            focusedSearchResultId = resultId,
            missingSearchResultKind = null,
        )
    }

    fun openNoteFromSearch(
        resultId: String,
        noteId: String,
        query: String,
        noteVisibleInCurrentFilters: Boolean,
    ): NavigationState {
        val entry = ReturnStackEntry(
            origin = AppDestination.SEARCH,
            searchQuery = query,
            searchAnchor = searchAnchor,
            selectedResultId = resultId,
            selectedResultKind = SearchResultKind.NOTE,
            savedNotesFilters = notesFilters,
            savedNotesAnchor = notesAnchor,
        )
        return copy(
            destination = AppDestination.NOTES,
            returnStack = returnStack + entry,
            notesFilters = if (noteVisibleInCurrentFilters) notesFilters else NotesFilterState(),
            focusedNoteId = noteId,
            focusedJournalEntryId = null,
            focusedSearchResultId = resultId,
            missingSearchResultKind = null,
            focusToken = focusToken + 1,
        )
    }

    fun openJournalFromSearch(
        resultId: String,
        entryId: String,
        query: String,
    ): NavigationState {
        val entry = ReturnStackEntry(
            origin = AppDestination.SEARCH,
            searchQuery = query,
            searchAnchor = searchAnchor,
            selectedResultId = resultId,
            selectedResultKind = SearchResultKind.JOURNAL,
            savedJournalAnchor = journalAnchor,
        )
        return copy(
            destination = AppDestination.JOURNAL,
            returnStack = returnStack + entry,
            focusedNoteId = null,
            focusedJournalEntryId = entryId,
            focusedSearchResultId = resultId,
            missingSearchResultKind = null,
            focusToken = focusToken + 1,
        )
    }

    fun openSourceFromCurrentDestination(): NavigationState {
        val entry = ReturnStackEntry(
            origin = destination,
            savedNotesFilters = if (destination == AppDestination.NOTES) notesFilters else null,
            savedNotesAnchor = if (destination == AppDestination.NOTES) notesAnchor else null,
            savedJournalAnchor = if (destination == AppDestination.JOURNAL) journalAnchor else null,
            savedFocusedNoteId = focusedNoteId,
            savedFocusedJournalEntryId = focusedJournalEntryId,
        )
        return copy(returnStack = returnStack + entry)
    }

    fun returnFromReader(targetStillAvailable: Boolean = true): BackNavigationResult {
        if (returnStack.isEmpty()) return BackNavigationResult(this)
        return popTopReturnEntry(targetStillAvailable)
    }

    fun navigateBack(targetStillAvailable: Boolean = true): BackNavigationResult {
        if (returnStack.isEmpty()) return BackNavigationResult(this)
        return popTopReturnEntry(targetStillAvailable)
    }

    private fun popTopReturnEntry(targetStillAvailable: Boolean): BackNavigationResult {
        val entry = returnStack.last()
        val remaining = returnStack.dropLast(1)
        val restored = when (entry.origin) {
            AppDestination.SEARCH -> copy(
                destination = AppDestination.SEARCH,
                returnStack = remaining,
                searchAnchor = entry.searchAnchor ?: searchAnchor,
                notesFilters = entry.savedNotesFilters ?: notesFilters,
                notesAnchor = entry.savedNotesAnchor ?: notesAnchor,
                journalAnchor = entry.savedJournalAnchor ?: journalAnchor,
                focusedNoteId = null,
                focusedJournalEntryId = null,
                focusedSearchResultId = if (targetStillAvailable) entry.selectedResultId else null,
                missingSearchResultKind = if (targetStillAvailable) null else (entry.selectedResultKind ?: SearchResultKind.BOOK),
            )
            AppDestination.NOTES -> copy(
                destination = AppDestination.NOTES,
                returnStack = remaining,
                notesFilters = entry.savedNotesFilters ?: notesFilters,
                notesAnchor = entry.savedNotesAnchor ?: notesAnchor,
                focusedNoteId = entry.savedFocusedNoteId,
                focusedJournalEntryId = null,
            )
            AppDestination.JOURNAL -> copy(
                destination = AppDestination.JOURNAL,
                returnStack = remaining,
                journalAnchor = entry.savedJournalAnchor ?: journalAnchor,
                focusedNoteId = null,
                focusedJournalEntryId = entry.savedFocusedJournalEntryId,
            )
            AppDestination.LIBRARY, AppDestination.PROFILE -> copy(
                destination = entry.origin,
                returnStack = remaining,
                focusedNoteId = null,
                focusedJournalEntryId = null,
            )
        }
        return BackNavigationResult(
            state = restored,
            poppedEntry = entry,
            restoreSearchQuery = entry.searchQuery,
            shouldRefreshSearch = entry.origin == AppDestination.SEARCH && !targetStillAvailable,
        )
    }
}

internal fun findJournalEntryListIndex(
    sectionEntryIds: List<List<String>>,
    targetEntryId: String,
    leadingItemCount: Int,
): Int? {
    var cursor = leadingItemCount
    for (entries in sectionEntryIds) {
        cursor += 1 // section header
        if (entries.isEmpty()) {
            cursor += 1 // section empty placeholder
        } else {
            val matchIndex = entries.indexOf(targetEntryId)
            if (matchIndex >= 0) return cursor + matchIndex
            cursor += entries.size
        }
        cursor += 1 // section "Add writing" action
    }
    return null
}

internal object NavigationStateCodec {
    private const val VERSION = 3

    fun encode(state: NavigationState): String {
        val writer = TokenWriter()
        writer.writeInt(VERSION)
        writer.writeString(state.destination.name)
        writer.writeAnchor(state.libraryAnchor)
        writer.writeFilters(state.notesFilters)
        writer.writeAnchor(state.notesAnchor)
        writer.writeAnchor(state.journalAnchor)
        writer.writeAnchor(state.searchAnchor)
        writer.writeNullableString(state.focusedNoteId)
        writer.writeNullableString(state.focusedJournalEntryId)
        writer.writeNullableString(state.focusedSearchResultId)
        writer.writeNullableString(state.missingSearchResultKind?.name)
        writer.writeInt(state.focusToken)
        writer.writeInt(state.returnStack.size)
        state.returnStack.forEach { entry ->
            writer.writeString(entry.origin.name)
            writer.writeNullableString(entry.searchQuery)
            writer.writeNullableAnchor(entry.searchAnchor)
            writer.writeNullableString(entry.selectedResultId)
            writer.writeNullableString(entry.selectedResultKind?.name)
            writer.writeNullableFilters(entry.savedNotesFilters)
            writer.writeNullableAnchor(entry.savedNotesAnchor)
            writer.writeNullableAnchor(entry.savedJournalAnchor)
            writer.writeNullableString(entry.savedFocusedNoteId)
            writer.writeNullableString(entry.savedFocusedJournalEntryId)
        }
        return writer.build()
    }

    fun decode(raw: String): NavigationState = runCatching {
        val reader = TokenReader(raw)
        if (reader.version !in 1..VERSION) return NavigationState()
        val destination = AppDestination.valueOf(reader.readString())
        val libraryAnchor = reader.readAnchor()
        val notesFilters = reader.readFilters()
        val notesAnchor = reader.readAnchor()
        val journalAnchor = reader.readAnchor()
        val searchAnchor = reader.readAnchor()
        val focusedNoteId = reader.readNullableString()
        val focusedJournalEntryId = reader.readNullableString()
        val focusedSearchResultId = reader.readNullableString()
        val missingSearchResultKind = reader.readNullableString()?.let(SearchResultKind::valueOf)
        val focusToken = reader.readInt()
        val stackSize = reader.readInt().coerceIn(0, 16)
        val stack = buildList(stackSize) {
            repeat(stackSize) {
                add(
                    ReturnStackEntry(
                        origin = AppDestination.valueOf(reader.readString()),
                        searchQuery = reader.readNullableString(),
                        searchAnchor = reader.readNullableAnchor(),
                        selectedResultId = reader.readNullableString(),
                        selectedResultKind = reader.readNullableString()?.let(SearchResultKind::valueOf),
                        savedNotesFilters = reader.readNullableFilters(),
                        savedNotesAnchor = reader.readNullableAnchor(),
                        savedJournalAnchor = reader.readNullableAnchor(),
                        savedFocusedNoteId = reader.readNullableString(),
                        savedFocusedJournalEntryId = reader.readNullableString(),
                    ),
                )
            }
        }
        NavigationState(
            destination = destination,
            returnStack = stack,
            libraryAnchor = libraryAnchor,
            notesFilters = notesFilters,
            notesAnchor = notesAnchor,
            journalAnchor = journalAnchor,
            searchAnchor = searchAnchor,
            focusedNoteId = focusedNoteId,
            focusedJournalEntryId = focusedJournalEntryId,
            focusedSearchResultId = focusedSearchResultId,
            missingSearchResultKind = missingSearchResultKind,
            focusToken = focusToken,
        )
    }.getOrDefault(NavigationState())

    private class TokenWriter {
        private val out = StringBuilder()

        fun writeInt(value: Int) {
            out.append(value).append(';')
        }

        fun writeString(value: String) {
            out.append(value.length).append(':').append(value).append(';')
        }

        fun writeNullableString(value: String?) {
            if (value == null) out.append("-1;")
            else writeString(value)
        }

        fun writeAnchor(anchor: ListScrollAnchor) {
            writeInt(anchor.index)
            writeInt(anchor.offset)
        }

        fun writeNullableAnchor(anchor: ListScrollAnchor?) {
            if (anchor == null) writeInt(0)
            else {
                writeInt(1)
                writeAnchor(anchor)
            }
        }

        fun writeFilters(filters: NotesFilterState) {
            writeString(filters.mode.name)
            writeNullableString(filters.selectedBookId)
            writeNullableString(filters.selectedCategoryId)
            writeInt(if (filters.quotesOnly) 1 else 0)
        }

        fun writeNullableFilters(filters: NotesFilterState?) {
            if (filters == null) writeInt(0)
            else {
                writeInt(1)
                writeFilters(filters)
            }
        }

        fun build(): String = out.toString()
    }

    private class TokenReader(private val input: String) {
        private var pos = 0
        val version = readInt()

        fun readInt(): Int {
            val sep = input.indexOf(';', pos)
            require(sep >= pos) { "Malformed navigation snapshot" }
            val result = input.substring(pos, sep).toInt()
            pos = sep + 1
            return result
        }

        fun readString(): String {
            val colon = input.indexOf(':', pos)
            require(colon >= pos) { "Malformed string token" }
            val length = input.substring(pos, colon).toInt()
            require(length >= 0) { "Negative string length" }
            val start = colon + 1
            val end = start + length
            require(end < input.length && input[end] == ';') { "Unterminated string token" }
            pos = end + 1
            return input.substring(start, end)
        }

        fun readNullableString(): String? {
            if (input.startsWith("-1;", pos)) {
                pos += 3
                return null
            }
            return readString()
        }

        fun readAnchor(): ListScrollAnchor = ListScrollAnchor(readInt(), readInt())

        fun readNullableAnchor(): ListScrollAnchor? = if (readInt() == 0) null else readAnchor()

        /**
         * Until version 3, Quotes was a tab, Highlights had a filter by color, and a category could be chosen without a book.
         * Quotes becomes the switch. The other two have no place in the new filter.
         */
        fun readFilters(): NotesFilterState {
            val mode = readString()
            val bookId = readNullableString()
            val categoryId = readNullableString()?.takeIf { bookId != null }
            if (version == 2) readNullableString()
            return NotesFilterState(
                mode = if (mode == "QUOTES") NotesFilterMode.ALL else NotesFilterMode.valueOf(mode),
                selectedBookId = bookId,
                selectedCategoryId = categoryId,
                quotesOnly = if (version >= 3) readInt() == 1 else mode == "QUOTES",
            )
        }

        fun readNullableFilters(): NotesFilterState? = if (readInt() == 0) null else readFilters()
    }
}
