package dev.readonmob.reader.text

/**
 * UI host bridge linking a mounted reading screen's foreground visibility and passage settlement
 * callbacks to [ReaderPassageTimerCoordinator] without changing external activity wiring.
 */
internal interface ReaderTimerHost {
    fun attachHost(): Long
    fun detachHost(hostToken: Long)
    fun setUiVisible(hostToken: Long, visible: Boolean)
    fun onPassageSettled(hostToken: Long, passageId: Long)
    fun updateExposedWordRanges(passageId: Long, ranges: List<WordRange>) {}

    /** The reader scrolled inside a passage, and [word] is now the first one in view. */
    fun placeInView(passageId: Long, word: Int) {}

    /** The word from [placeInView], or null while the passage stands where it opened. */
    fun placeInView(passageId: Long): Int? = null
}

internal data class FallbackPassageKey(
    val bookId: String,
    val chapterIndex: Int,
    val startWord: Int?,
    val endWordExclusive: Int?,
)

internal fun resolvePassageTransitionKey(
    passageId: Long,
    bookId: String,
    chapterIndex: Int,
    startWord: Int?,
    endWordExclusive: Int?,
): Any = if (passageId > 0L) {
    passageId
} else {
    FallbackPassageKey(
        bookId = bookId,
        chapterIndex = chapterIndex,
        startWord = startWord,
        endWordExclusive = endWordExclusive,
    )
}

/**
 * Pure-Kotlin coordinator that ties [ReadingCreditTracker] to the visible, settled foreground
 * passage when a UI host is attached, while preserving immediate timing for ViewModel-only tests.
 */
internal class ReaderPassageTimerCoordinator(
    private val creditTracker: ReadingCreditTracker,
    private val requireHost: Boolean = true,
) : ReaderTimerHost {
    private var nextPassageId: Long = 1L
    private var nextHostToken: Long = 1L

    private var activeHostToken: Long? = null
    private var hostManaged: Boolean = requireHost
    private var hostVisible: Boolean = false
    private var manualPaused: Boolean = false

    private var activePassageId: Long? = null
    private var settledPassageId: Long? = null
    private var pendingVisit: PendingSlideVisit? = null

    @Volatile
    private var placeInView: Pair<Long, Int>? = null

    override fun placeInView(passageId: Long, word: Int) {
        if (passageId > 0L) placeInView = passageId to word
    }

    override fun placeInView(passageId: Long): Int? = placeInView?.takeIf { it.first == passageId }?.second

    val currentPassageId: Long
        get() = synchronized(creditTracker) { activePassageId ?: 0L }

    val isPendingSettlement: Boolean
        get() = synchronized(creditTracker) { pendingVisit != null }

    val isTimerRunning: Boolean
        get() = synchronized(creditTracker) {
            pendingVisit == null && activePassageId != null && shouldRunLocked()
        }

    override fun attachHost(): Long = synchronized(creditTracker) {
        val token = nextHostToken++
        activeHostToken = token
        hostManaged = true
        hostVisible = false
        syncPauseStateLocked()
        token
    }

    override fun detachHost(hostToken: Long) {
        synchronized(creditTracker) {
            if (activeHostToken != hostToken) return
            activeHostToken = null
            hostVisible = false
            syncPauseStateLocked()
        }
    }

    override fun setUiVisible(hostToken: Long, visible: Boolean) {
        synchronized(creditTracker) {
            if (activeHostToken != hostToken) return
            hostVisible = visible
            syncPauseStateLocked()
        }
    }

    override fun onPassageSettled(hostToken: Long, passageId: Long) {
        synchronized(creditTracker) {
            if (activeHostToken != hostToken) return
            val currentId = activePassageId ?: return
            if (passageId != currentId) return
            settledPassageId = passageId
            val pending = pendingVisit
            if (pending != null && pending.passageId == passageId) {
                promotePendingVisitLocked(pending)
            }
            syncPauseStateLocked()
        }
    }

    fun pauseManual() {
        synchronized(creditTracker) {
            manualPaused = true
            syncPauseStateLocked()
        }
    }

    fun resumeManual() {
        synchronized(creditTracker) {
            manualPaused = false
            syncPauseStateLocked()
        }
    }

    fun updateExposedFraction(fraction: Float) {
        synchronized(creditTracker) {
            val clamped = fraction.coerceIn(0f, 1f)
            val pending = pendingVisit
            if (pending != null) {
                if (!pending.scrollTracked) {
                    pending.scrollTracked = true
                    pending.exposedFraction = clamped
                } else if (clamped > pending.exposedFraction) {
                    pending.exposedFraction = clamped
                }
            } else {
                creditTracker.updateExposedFraction(clamped)
            }
        }
    }

    override fun updateExposedWordRanges(passageId: Long, ranges: List<WordRange>) {
        if (ranges.isEmpty()) return
        synchronized(creditTracker) {
            val currentId = activePassageId ?: return
            if (passageId > 0L && passageId != currentId) return
            val pending = pendingVisit
            if (pending != null) {
                if (passageId > 0L && pending.passageId != passageId) return
                val start = pending.slide.startWord ?: return
                val end = pending.slide.endWordExclusive ?: return
                val clamped = ReadingCreditTracker.clampAndMergeRanges(ranges, start, end)
                if (clamped.isEmpty()) return
                pending.exposedWordRanges = ReadingCreditTracker.mergeRanges(
                    (pending.exposedWordRanges ?: emptyList()) + clamped,
                )
                pending.scrollTracked = true
            } else {
                creditTracker.updateExposedWordRanges(ranges)
            }
        }
    }

    fun resetForNewSession() {
        synchronized(creditTracker) {
            pendingVisit = null
            activePassageId = null
            settledPassageId = null
            manualPaused = false
            hostManaged = requireHost || activeHostToken != null
            creditTracker.reset()
            syncPauseStateLocked()
        }
    }

    fun clearSession() {
        synchronized(creditTracker) {
            pendingVisit = null
            activePassageId = null
            settledPassageId = null
            syncPauseStateLocked()
        }
    }

    fun clearActiveVisit() {
        synchronized(creditTracker) {
            pendingVisit = null
            creditTracker.reset()
            syncPauseStateLocked()
        }
    }

    fun beginPassage(
        slide: TextSlide,
        isStructuralChapter: Boolean,
        alreadyCredited: List<WordRange>,
        initialElapsedMillis: Long = 0L,
        carriedFromResize: Boolean = false,
        trackCredit: Boolean = true,
    ): Long = synchronized(creditTracker) {
        val passageId = nextPassageId++
        activePassageId = passageId
        if (!trackCredit) {
            pendingVisit = null
            settledPassageId = if (hostManaged) null else passageId
            creditTracker.reset()
            syncPauseStateLocked()
            return@synchronized passageId
        }
        val visit = PendingSlideVisit(
            passageId = passageId,
            slide = slide,
            isStructuralChapter = isStructuralChapter,
            alreadyCredited = alreadyCredited,
            initialElapsedMillis = initialElapsedMillis,
            carriedFromResize = carriedFromResize,
        )
        if (hostManaged) {
            pendingVisit = visit
            settledPassageId = null
            syncPauseStateLocked()
        } else {
            settledPassageId = passageId
            promotePendingVisitLocked(visit)
            syncPauseStateLocked()
        }
        passageId
    }

    /**
     * Resolves the transition passed to [ReadingCreditTracker.settle]. When a passage was never
     * settled in the UI, clears the pending visit and reports [SlideTransition.JUMP] so the
     * interrupted passage earns zero credit and ends any prior grace window. A step without words,
     * such as a picture, has nothing to interrupt, so a quick tap past it keeps its direction.
     */
    fun consumeTransitionForSettle(transition: SlideTransition): SlideTransition = synchronized(creditTracker) {
        val pending = pendingVisit ?: return@synchronized transition
        pendingVisit = null
        settledPassageId = null
        if (pending.slide.startWord == null) transition else SlideTransition.JUMP
    }

    /**
     * If a resize arrives while a passage is still waiting to settle, preserves any carried time
     * from an earlier resize without settling the unseen passage.
     */
    fun consumePendingResizeCarry(): ResizeCarry? = synchronized(creditTracker) {
        val pending = pendingVisit ?: return@synchronized null
        pendingVisit = null
        settledPassageId = null
        val start = pending.slide.startWord
        val end = pending.slide.endWordExclusive
        val range = if (start != null && end != null && end > start) WordRange(start, end) else null
        ResizeCarry(
            settled = null,
            carriedMillis = pending.initialElapsedMillis.coerceAtLeast(0L),
            previousRange = range,
        )
    }

    /** The open visit as it stands. Null while the passage has not settled. */
    fun peekVisit(): SettledVisit? = synchronized(creditTracker) { if (pendingVisit != null) null else creditTracker.peek() }

    fun settleBeforeClose(dayEpochProvider: () -> Long): Pair<SettledVisit, Long> = synchronized(creditTracker) {
        pendingVisit = null
        activePassageId = null
        settledPassageId = null
        creditTracker.settle(SlideTransition.STAY) to dayEpochProvider()
    }

    private fun promotePendingVisitLocked(visit: PendingSlideVisit) {
        creditTracker.pause()
        creditTracker.startSlide(
            slide = visit.slide,
            isStructuralChapter = visit.isStructuralChapter,
            alreadyCredited = visit.alreadyCredited,
            initialElapsedMillis = visit.initialElapsedMillis,
            carriedFromResize = visit.carriedFromResize,
        )
        val pendingRanges = visit.exposedWordRanges
        if (pendingRanges != null && pendingRanges.isNotEmpty()) {
            creditTracker.updateExposedWordRanges(pendingRanges)
        } else if (visit.scrollTracked) {
            creditTracker.updateExposedFraction(visit.exposedFraction)
        }
        pendingVisit = null
    }

    private fun shouldRunLocked(): Boolean = if (hostManaged) {
        activeHostToken != null &&
            hostVisible &&
            !manualPaused &&
            settledPassageId != null &&
            settledPassageId == activePassageId
    } else {
        !manualPaused
    }

    private fun syncPauseStateLocked() {
        if (shouldRunLocked()) {
            creditTracker.resume()
        } else {
            creditTracker.pause()
        }
    }

    private class PendingSlideVisit(
        val passageId: Long,
        val slide: TextSlide,
        val isStructuralChapter: Boolean,
        val alreadyCredited: List<WordRange>,
        val initialElapsedMillis: Long,
        val carriedFromResize: Boolean,
        var scrollTracked: Boolean = false,
        var exposedFraction: Float = 1f,
        var exposedWordRanges: List<WordRange>? = null,
    )
}
