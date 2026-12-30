package dev.readonmob.reader

import dev.readonmob.reader.text.TextChapter
import dev.readonmob.reader.text.TextReaderState
import dev.readonmob.reader.text.TextSlide
import dev.readonmob.reader.text.ReaderSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppTransitionsJvmTest {

    @Test
    fun destinationAnimationSkipsReselectAndReducedMotion() {
        assertTrue(shouldAnimateDestinationChange(AppDestination.LIBRARY, AppDestination.NOTES, reducedMotion = false))
        assertFalse(shouldAnimateDestinationChange(AppDestination.LIBRARY, AppDestination.LIBRARY, reducedMotion = false))
        assertFalse(shouldAnimateDestinationChange(AppDestination.LIBRARY, AppDestination.NOTES, reducedMotion = true))
    }

    @Test
    fun selectAppTabAvoidsChurnOnIdleReselectAndPreservesReturnStackRules() {
        val idleLibrary = NavigationState(destination = AppDestination.LIBRARY)
        val reselectIdle = selectAppTab(idleLibrary, AppDestination.LIBRARY)
        assertTrue(reselectIdle.isReselect)
        assertFalse(reselectIdle.stateChanged)
        assertFalse(reselectIdle.shouldCollapseLibraryPreview)
        assertEquals(idleLibrary, reselectIdle.nextState)

        val switchToNotes = selectAppTab(idleLibrary, AppDestination.NOTES)
        assertFalse(switchToNotes.isReselect)
        assertTrue(switchToNotes.stateChanged)
        assertTrue(switchToNotes.shouldCollapseLibraryPreview)
        assertEquals(AppDestination.NOTES, switchToNotes.nextState.destination)

        val savedFilters = NotesFilterState(mode = NotesFilterMode.STARRED, selectedBookId = "b1")
        val inNotesFromSearch = NavigationState(
            destination = AppDestination.SEARCH,
            notesFilters = savedFilters,
        ).openNoteFromSearch(
            resultId = "note:n1",
            noteId = "n1",
            query = "harbor",
            noteVisibleInCurrentFilters = false,
        )
        val reselectNotesWithReturnStack = selectAppTab(inNotesFromSearch, AppDestination.NOTES)
        assertTrue(reselectNotesWithReturnStack.isReselect)
        assertTrue(reselectNotesWithReturnStack.stateChanged)
        assertTrue(reselectNotesWithReturnStack.nextState.returnStack.isEmpty())
        assertNull(reselectNotesWithReturnStack.nextState.focusedNoteId)
    }

    @Test
    fun bookOpenAlphasCrossfadeCoverIntoStablePageBackgroundAndSnapOnReducedMotion() {
        assertEquals(1f, BookOpenTransitionMath.coverOverlayAlpha(0f, reducedMotion = false), 0.0001f)
        assertEquals(0f, BookOpenTransitionMath.readerContentAlpha(0f, reducedMotion = false), 0.0001f)

        val midCover = BookOpenTransitionMath.coverOverlayAlpha(0.5f, reducedMotion = false)
        val midReader = BookOpenTransitionMath.readerContentAlpha(0.5f, reducedMotion = false)
        assertTrue("Mid-open cover alpha should be strictly between 0 and 1", midCover in 0.01f..0.99f)
        assertTrue("Mid-open reader alpha should be strictly between 0 and 1", midReader in 0.01f..0.99f)

        assertEquals(0f, BookOpenTransitionMath.coverOverlayAlpha(1f, reducedMotion = false), 0.0001f)
        assertEquals(1f, BookOpenTransitionMath.readerContentAlpha(1f, reducedMotion = false), 0.0001f)

        // Reduced motion collapses immediately to final visible reader with no cover overlay.
        assertEquals(0f, BookOpenTransitionMath.coverOverlayAlpha(0f, reducedMotion = true), 0.0001f)
        assertEquals(1f, BookOpenTransitionMath.readerContentAlpha(0f, reducedMotion = true), 0.0001f)
    }

    @Test
    fun bookOpenTimerGateBlocksTimerWhileHiddenAndResumesOnceSettledUnlessReaderPaused() {
        var pauses = 0
        var resumes = 0
        val gate = BookOpenTimerGate(
            onPause = { pauses++ },
            onResume = { resumes++ },
        )

        // Enter Ready while book-open fade is still running -> timer paused immediately.
        gate.onTransitionSettledChanged(settled = false)
        assertEquals(1, pauses)
        assertEquals(0, resumes)

        // Reader mounts and asks to resume timer -> blocked because passage is still hidden/fading.
        gate.onReaderResumeRequested()
        assertEquals(0, resumes)

        // Transition finishes -> timer resumes exactly once.
        gate.onTransitionSettledChanged(settled = true)
        assertEquals(1, resumes)

        // Duplicate settle call does not double-resume.
        gate.onTransitionSettledChanged(settled = true)
        assertEquals(1, resumes)

        // Overlay opens -> pauses timer.
        gate.onReaderPauseRequested()
        assertEquals(2, pauses)

        // Overlay closes while settled -> resumes timer.
        gate.onReaderResumeRequested()
        assertEquals(2, resumes)
    }

    @Test
    fun bookOpenTimerGateRespectsOverlayOrLifecyclePauseDuringOpenFade() {
        var pauses = 0
        var resumes = 0
        val gate = BookOpenTimerGate(
            onPause = { pauses++ },
            onResume = { resumes++ },
        )

        gate.onTransitionSettledChanged(settled = false)
        gate.onReaderPauseRequested()
        gate.onTransitionSettledChanged(settled = true)

        assertEquals(0, resumes)
        assertTrue(pauses >= 1)

        // Only resumes once the overlay/lifecycle pause clears.
        gate.onReaderResumeRequested()
        assertEquals(1, resumes)
    }

    @Test
    fun bookOpenTimerGateRunsImmediatelyUnderReducedMotionAndNeverResumesWhenInterrupted() {
        var pauses = 0
        var resumes = 0
        val reducedGate = BookOpenTimerGate(
            onPause = { pauses++ },
            onResume = { resumes++ },
        )
        reducedGate.onTransitionSettledChanged(settled = true)
        reducedGate.onReaderResumeRequested()
        assertEquals(0, pauses)
        assertEquals(1, resumes)

        var interruptedResumes = 0
        val interruptedGate = BookOpenTimerGate(
            onPause = {},
            onResume = { interruptedResumes++ },
        )
        interruptedGate.onTransitionSettledChanged(settled = false)
        interruptedGate.onReaderResumeRequested()
        interruptedGate.reset()
        assertEquals(0, interruptedResumes)
    }

    @Test
    fun bookOpenGuardPreventsDoubleOpenAndTracksRotationAndReturnFade() {
        assertTrue(BookOpenTransitionRules.canBeginOpen(TextReaderState.Closed, dispatchPending = false))
        assertFalse(BookOpenTransitionRules.canBeginOpen(TextReaderState.Closed, dispatchPending = true))
        assertFalse(BookOpenTransitionRules.canBeginOpen(TextReaderState.Loading, dispatchPending = false))
        assertFalse(BookOpenTransitionRules.canBeginOpen(sampleReadyState(), dispatchPending = false))

        // Fresh open needs transition under normal motion, but not under reduced motion.
        assertTrue(
            BookOpenTransitionRules.needsOpenFade(
                openRequestToken = 1,
                settledOpenToken = 0,
                sawLoadingInProcess = true,
                reducedMotion = false,
            ),
        )
        assertFalse(
            BookOpenTransitionRules.needsOpenFade(
                openRequestToken = 1,
                settledOpenToken = 0,
                sawLoadingInProcess = true,
                reducedMotion = true,
            ),
        )
        // Rotation while already reading (settled token matches, no loading) must NOT replay fade.
        assertFalse(
            BookOpenTransitionRules.needsOpenFade(
                openRequestToken = 1,
                settledOpenToken = 1,
                sawLoadingInProcess = false,
                reducedMotion = false,
            ),
        )
        // Process-restored or reread Loading -> Ready (tokens match, sawLoadingInProcess = true) fades cleanly.
        assertTrue(
            BookOpenTransitionRules.needsOpenFade(
                openRequestToken = 1,
                settledOpenToken = 1,
                sawLoadingInProcess = true,
                reducedMotion = false,
            ),
        )

        // Return fade plays only when returning from an active reader under normal motion.
        assertTrue(BookOpenTransitionRules.shouldPlayReturnFade(wasReaderActive = true, reducedMotion = false))
        assertFalse(BookOpenTransitionRules.shouldPlayReturnFade(wasReaderActive = false, reducedMotion = false))
        assertFalse(BookOpenTransitionRules.shouldPlayReturnFade(wasReaderActive = true, reducedMotion = true))
    }

    @Test
    fun openingBookCoverCodecRoundTripsAndHandlesMalformedInput() {
        val cover = OpeningBookCover(
            bookId = "a".repeat(64),
            title = "The Harbor: Notes; Part 1",
            author = "Ada Lovelace",
        )
        val encoded = OpeningBookCoverCodec.encode(cover)
        assertEquals(cover, OpeningBookCoverCodec.decode(encoded))

        val noAuthor = OpeningBookCover(bookId = "b".repeat(64), title = "Untitled", author = null)
        assertEquals(noAuthor, OpeningBookCoverCodec.decode(OpeningBookCoverCodec.encode(noAuthor)))

        assertNull(OpeningBookCoverCodec.decode(OpeningBookCoverCodec.encode(null)))
        assertNull(OpeningBookCoverCodec.decode("corrupted-payload"))
    }

    private fun sampleReadyState(): TextReaderState.Ready = TextReaderState.Ready(
        bookTitle = "Harbor Nights",
        chapters = listOf(TextChapter(index = 0, title = "Chapter 1", wordStart = 0, wordCount = 10, blocksFile = "ch0.json")),
        chapterIndex = 0,
        previous = null,
        current = TextSlide.BLANK,
        next = null,
        canGoBack = false,
        canGoForward = false,
        settings = ReaderSettings(),
        isPreview = false,
        bookId = "a".repeat(64),
    )
}
