package dev.readonmob.reader.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.text.CompletionFeedback

/** Connects a book's own page to the library and the reader. */
@Composable
internal fun BookDetailsDestination(
    details: BookDetailsState,
    library: LibraryViewModel,
    importer: EpubImporter,
    onOpen: (String) -> Unit,
    onOpenWord: (String, Int) -> Unit,
    onReread: (String) -> Unit,
) {
    val bookId = details.item.book.id
    val place by library.bookPlace.collectAsStateWithLifecycle()
    BookDetailsScreen(
        state = details,
        coverFile = importer.coverFile(bookId),
        onBack = library::closeDetails,
        onOpenBook = { onOpen(bookId) },
        onMarkFinished = { library.requestCompletion(bookId) },
        onReread = { onReread(bookId) },
        onCreateShelf = library::createShelf,
        onSetBookShelves = { library.setBookShelves(bookId, it) },
        onDismissCompletionFeedback = library::dismissCompletionFeedback,
        onOpenWord = { onOpenWord(bookId, it) },
        place = place,
        indexDirectory = importer.indexDirectory(bookId),
        savedPlace = { library.savedPlace(bookId, it) },
    )
    if (details.completionFeedback is CompletionFeedback.Celebrated) {
        PlaceFinishedBook(library, bookId, importer::coverFile, onLeave = library::dismissCompletionFeedback)
    }
}
