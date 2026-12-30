package dev.readonmob.reader.text

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.readonmob.reader.ReaderApplication

/** Keeps the marks of the open book while the phone turns, with Undo and a save that is still running. */
internal class OpenBookMarks(application: Application) : AndroidViewModel(application) {
    private val app = application as ReaderApplication
    private var kept: ReaderHighlightController? = null

    fun of(bookId: String): ReaderHighlightController = kept?.takeIf { it.bookId == bookId } ?: open(bookId).also {
        kept?.dispose()
        kept = it
    }

    /** The reader left the book. */
    fun letGo(controller: ReaderHighlightController) {
        controller.dispose()
        if (kept === controller) kept = null
    }

    private fun open(bookId: String) = ReaderHighlightController(
        bookId = bookId,
        scope = viewModelScope,
        annotationStore = app.annotationStore,
        mutationStore = app.highlightMutationStore,
        categoryStore = app.bookCategoryStore,
        // The controller calls this away from the main thread.
        loadChapterSource = { chapterIndex ->
            val index = TextBookIndex(app.epubImporter.indexDirectory(bookId))
            index.chapters().firstOrNull { it.index == chapterIndex }?.let { chapter ->
                index.immutableChapterSource(chapter, app.database.readerDao().book(bookId)?.wordCount ?: index.bookWordCount())
            }
        },
    )
}
