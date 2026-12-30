package dev.readonmob.reader.text

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import dev.readonmob.reader.notes.ReaderNoteRequest
import dev.readonmob.reader.notes.ReaderNoteRequestSaver

/** What can stand over the page. Only one is open at a time. */
internal enum class ReaderOverlay { NONE, CHAPTERS, SETTINGS, NOTES, LOOKUP, NOTE, PICTURE }

/** The slide and the pages of the bar under it. A sideways swipe goes from one to the next. */
internal enum class BookPage { SLIDE, CHAPTERS, NOTES, LOOKUP }

internal val ReaderOverlay.page: BookPage
    get() = when (this) {
        ReaderOverlay.CHAPTERS -> BookPage.CHAPTERS
        ReaderOverlay.NOTES -> BookPage.NOTES
        ReaderOverlay.LOOKUP -> BookPage.LOOKUP
        else -> BookPage.SLIDE
    }

/** The page that a swipe leads to. Chapters stand after the slide, and a swipe either way leads back. The others open by a tap only. */
internal fun BookPage.next(step: Int): BookPage? = when (this) {
    BookPage.SLIDE -> BookPage.CHAPTERS.takeIf { step > 0 }
    BookPage.CHAPTERS, BookPage.NOTES -> BookPage.SLIDE
    BookPage.LOOKUP -> null
}

/** The words to look up and where they stand in the book. */
internal data class ReaderLookup(
    val query: String? = null,
    val startWord: Int? = null,
    val endWord: Int? = null,
)

/** The words the reader has chosen on the page. */
@Stable
internal class ChosenWords {
    var text by mutableStateOf<String?>(null)
    var exact by mutableStateOf<ExactTextSelection?>(null)
    var bounds by mutableStateOf<Rect?>(null)

    /** The finger is up, so the page may move out from under the panel. */
    var settled by mutableStateOf(false)

    /** A field has the keyboard, and the words must still be here when it closes. */
    var keep by mutableStateOf(false)

    /** A higher number chooses every word of the passage. */
    var allToken by mutableLongStateOf(0L)
        private set

    fun chooseAll() {
        allToken++
    }

    /** A higher number clears the choice on the page. */
    var clearToken by mutableLongStateOf(0L)
        private set

    fun clear() {
        clearToken++
    }

    /** The words from before the phone turned. The page chooses them again, and then this is null. */
    var returning: ExactTextSelection? = null

    /** The open mark, for the saved state. */
    var markId: String? = null

    /** The mark that was open before the phone turned, until the book's marks are here. */
    var returningMark by mutableStateOf<String?>(null)

    companion object {
        /** Words that do not stand on [slide] are not chosen again. */
        fun saver(slide: TextSlide): Saver<ChosenWords, Any> = listSaver(
            save = { chosen ->
                val words = chosen.exact
                val range = words?.range
                listOf(
                    chosen.markId ?: chosen.returningMark, chosen.keep, words?.text,
                    range?.start?.chapterIndex, range?.start?.blockIndex, range?.start?.charOffset,
                    range?.endExclusive?.chapterIndex, range?.endExclusive?.blockIndex, range?.endExclusive?.charOffset,
                    range?.wordRange?.startWord, range?.wordRange?.endWordExclusive,
                )
            },
            restore = { saved ->
                ChosenWords().apply {
                    returningMark = saved[0] as String?
                    val words = (saved[2] as String?)?.let { text ->
                        val at = saved.drop(3).map { it as Int }
                        ExactTextSelection(text, TextSourceRange(TextSourcePosition(at[0], at[1], at[2]), TextSourcePosition(at[3], at[4], at[5]), WordRange(at[6], at[7])))
                    }
                    if (words != null && slide.paragraphs.any { TextSourceMapper.intersect(words.range, it) != null }) {
                        text = words.text
                        exact = words
                        returning = words
                        settled = true
                        keep = saved[1] as Boolean
                    }
                }
            },
        )
    }
}

@Stable
internal class ReaderOverlayState(
    open: ReaderOverlay = ReaderOverlay.NONE,
    noteRequest: ReaderNoteRequest? = null,
    lookup: ReaderLookup = ReaderLookup(),
) {
    var open by mutableStateOf(open)
        private set
    var noteRequest by mutableStateOf(noteRequest)
        private set
    var lookup by mutableStateOf(lookup)
        private set

    val isOpen: Boolean get() = open != ReaderOverlay.NONE

    fun show(overlay: ReaderOverlay) {
        close()
        open = overlay
    }

    fun close() {
        open = ReaderOverlay.NONE
        noteRequest = null
        lookup = ReaderLookup()
    }

    fun write(request: ReaderNoteRequest) {
        show(ReaderOverlay.NOTE)
        noteRequest = request
    }

    fun lookUp(words: ReaderLookup) {
        show(ReaderOverlay.LOOKUP)
        lookup = words
    }

    companion object {
        private const val SAVED_VALUES = 5

        val Saver: Saver<ReaderOverlayState, Any> = listSaver(
            save = { state ->
                listOf(
                    state.open.name,
                    with(ReaderNoteRequestSaver) { save(state.noteRequest) },
                    state.lookup.query,
                    state.lookup.startWord,
                    state.lookup.endWord,
                )
            },
            restore = { saved ->
                // Android keeps what an older version saved. Its list was longer, so the panel then stays closed.
                if (saved.size != SAVED_VALUES) null else ReaderOverlayState(
                    // A panel that this version no longer has stays closed too.
                    open = ReaderOverlay.entries.firstOrNull { it.name == saved[0] } ?: ReaderOverlay.NONE,
                    noteRequest = (saved[1] as String?)?.let(ReaderNoteRequestSaver::restore),
                    lookup = ReaderLookup(saved[2] as String?, saved[3] as Int?, saved[4] as Int?),
                )
            },
        )
    }
}
