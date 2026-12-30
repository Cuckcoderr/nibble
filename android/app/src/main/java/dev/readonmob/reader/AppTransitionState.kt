package dev.readonmob.reader

import dev.readonmob.reader.library.BookDetailsState
import dev.readonmob.reader.library.LibraryUiState
import dev.readonmob.reader.text.TextReaderState

/**
 * Pure Kotlin state and math for app-level destination and book-open transitions.
 */
internal fun shouldAnimateDestinationChange(
    current: AppDestination,
    target: AppDestination,
    reducedMotion: Boolean,
): Boolean = !reducedMotion && current != target

internal data class TabSelectionOutcome(
    val nextState: NavigationState,
    val isReselect: Boolean,
    val stateChanged: Boolean,
    val shouldCollapseLibraryPreview: Boolean,
)

internal fun selectAppTab(
    current: NavigationState,
    target: AppDestination,
): TabSelectionOutcome {
    val next = current.selectTab(target)
    return TabSelectionOutcome(
        nextState = next,
        isReselect = current.destination == target,
        stateChanged = next != current,
        shouldCollapseLibraryPreview = target != AppDestination.LIBRARY,
    )
}

internal data class OpeningBookCover(
    val bookId: String,
    val title: String,
    val author: String? = null,
)

internal fun resolveOpeningBookCover(
    bookId: String,
    libraryState: LibraryUiState,
    detailsState: BookDetailsState?,
    fallbackTitle: String? = null,
    fallbackAuthor: String? = null,
): OpeningBookCover {
    val fromDetails = detailsState?.item?.book?.takeIf { it.id == bookId }
    val fromLibrary = (libraryState as? LibraryUiState.Ready)
        ?.allBooks
        ?.firstOrNull { it.book.id == bookId }
        ?.book
    val resolved = fromDetails ?: fromLibrary
    return OpeningBookCover(
        bookId = bookId,
        title = resolved?.title ?: fallbackTitle.orEmpty(),
        author = resolved?.author ?: fallbackAuthor,
    )
}

internal object OpeningBookCoverCodec {
    private const val VERSION = 1

    fun encode(cover: OpeningBookCover?): String {
        if (cover == null) return ""
        return buildString {
            append(VERSION).append(';')
            appendToken(cover.bookId)
            appendToken(cover.title)
            if (cover.author == null) append("-1;") else appendToken(cover.author)
        }
    }

    fun decode(raw: String): OpeningBookCover? {
        if (raw.isEmpty()) return null
        return runCatching {
            val reader = SavedText(raw)
            if (reader.readInt() != VERSION) return null
            OpeningBookCover(
                bookId = reader.readString(),
                title = reader.readString(),
                author = reader.readNullableString(),
            )
        }.getOrNull()
    }

    private fun StringBuilder.appendToken(value: String) {
        append(value.length).append(':').append(value).append(';')
    }
}

internal object BookOpenTransitionMath {
    private const val COVER_EXIT_SPEED = 1.4f
    private const val READER_ENTER_START = 0.25f

    fun coverOverlayAlpha(progress: Float, reducedMotion: Boolean): Float {
        if (reducedMotion) return 0f
        val clamped = progress.coerceIn(0f, 1f)
        return (1f - clamped * COVER_EXIT_SPEED).coerceIn(0f, 1f)
    }

    fun readerContentAlpha(progress: Float, reducedMotion: Boolean): Float {
        if (reducedMotion) return 1f
        val clamped = progress.coerceIn(0f, 1f)
        return ((clamped - READER_ENTER_START) / (1f - READER_ENTER_START)).coerceIn(0f, 1f)
    }
}

internal object BookOpenTransitionRules {
    fun canBeginOpen(
        currentState: TextReaderState,
        dispatchPending: Boolean,
    ): Boolean = currentState is TextReaderState.Closed && !dispatchPending

    fun needsOpenFade(
        openRequestToken: Int,
        settledOpenToken: Int,
        sawLoadingInProcess: Boolean,
        reducedMotion: Boolean,
    ): Boolean {
        if (reducedMotion) return false
        return openRequestToken > settledOpenToken || sawLoadingInProcess
    }

    fun shouldPlayReturnFade(
        wasReaderActive: Boolean,
        reducedMotion: Boolean,
    ): Boolean = wasReaderActive && !reducedMotion
}

/**
 * Coordinates reader credit timer pause/resume with the 180 ms book-open transition so timers
 * never advance while a passage is hidden or fading in, while respecting pauses requested by
 * the reader itself (lifecycle backgrounding or dialogs/sheets).
 */
internal class BookOpenTimerGate(
    private val onPause: () -> Unit,
    private val onResume: () -> Unit,
    initialSettled: Boolean = false,
) {
    private var transitionSettled: Boolean = initialSettled
    private var readerRequestedPause: Boolean = false
    private var timerRunning: Boolean? = null

    fun onTransitionSettledChanged(settled: Boolean) {
        transitionSettled = settled
        syncTimer()
    }

    fun onReaderPauseRequested() {
        readerRequestedPause = true
        syncTimer()
    }

    fun onReaderResumeRequested() {
        readerRequestedPause = false
        syncTimer()
    }

    fun reset() {
        transitionSettled = false
        readerRequestedPause = false
        timerRunning = null
    }

    private fun syncTimer() {
        val shouldRun = transitionSettled && !readerRequestedPause
        if (shouldRun) {
            if (timerRunning != true) {
                timerRunning = true
                onResume()
            }
        } else {
            if (timerRunning != false) {
                timerRunning = false
                onPause()
            }
        }
    }
}
