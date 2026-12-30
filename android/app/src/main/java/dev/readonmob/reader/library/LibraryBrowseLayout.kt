package dev.readonmob.reader.library

import dev.readonmob.reader.data.LibraryBookItem

/** Which book in the plain list may show its saved passage. */
internal object LibraryBrowseLayout {
    fun canExpandSavedPlace(item: LibraryBookItem): Boolean =
        !item.isFinished && item.activeResumeWord != null

    fun resolveExpandedBookId(
        currentlyReading: List<LibraryBookItem>,
        requestedExpandedBookId: String?,
    ): String? {
        if (requestedExpandedBookId == null) return null
        val match = currentlyReading.firstOrNull { it.book.id == requestedExpandedBookId } ?: return null
        return if (canExpandSavedPlace(match)) match.book.id else null
    }
}
