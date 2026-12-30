package dev.readonmob.reader.text

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.ReaderDatabase
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class PassageTurnTimerJvmTest {
    private val prefsName = "turn-timer-${UUID.randomUUID()}"
    private lateinit var application: Application
    private lateinit var database: ReaderDatabase
    private lateinit var dao: ReaderDao
    private lateinit var preferences: SharedPreferences
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Default)
        application = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(application, ReaderDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = database.readerDao()
        preferences = application.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        tempDir = Files.createTempDirectory("readonmob-turn-timer").toFile()
    }

    @After
    fun tearDown() {
        database.close()
        preferences.edit().clear().commit()
        tempDir.deleteRecursively()
        Dispatchers.resetMain()
    }

    @Test
    fun firstPassageWaitsForTheReaderAndTheOpeningCoverBeforeCountingTime() {
        var now = 1_000L
        val tracker = ReadingCreditTracker(initialWpm = 240.0, clock = { now })
        val coordinator = ReaderPassageTimerCoordinator(tracker)
        coordinator.resetForNewSession()
        val id = coordinator.beginPassage(textSlide(0, 40), false, emptyList())
        now += 10_000L
        val token = coordinator.attachHost()
        coordinator.pauseManual()
        coordinator.setUiVisible(token, true)
        coordinator.onPassageSettled(token, id)
        now += 500L
        coordinator.resumeManual()
        now += 6_000L
        val visit = tracker.settle(coordinator.consumeTransitionForSettle(SlideTransition.FORWARD))
        assertEquals(6_000L, visit.activeDeltaMillis)
        coordinator.detachHost(token)
        coordinator.resetForNewSession()
        coordinator.beginPassage(textSlide(0, 40), false, emptyList())
        now += 10_000L
        val (closed, _) = coordinator.settleBeforeClose { 0L }
        assertEquals(0L, closed.activeDeltaMillis)
        assertTrue(closed.creditedRanges.isEmpty())
    }

    @Test
    fun uiAttachedTurnDefersTimerUntilSettledAndIgnoresInterruptedAndStaleCallbacks() {
        var now = 1_000L
        val tracker = ReadingCreditTracker(initialWpm = 240.0, clock = { now })
        val coordinator = ReaderPassageTimerCoordinator(tracker)

        val token = coordinator.attachHost()
        coordinator.setUiVisible(token, visible = true)

        // Start passage 1 (heading slide with 0ms floor so any leaked time could qualify).
        val p1 = coordinator.beginPassage(
            slide = headingSlide(0, 2),
            isStructuralChapter = false,
            alreadyCredited = emptyList(),
        )
        assertTrue(coordinator.isPendingSettlement)
        assertFalse(coordinator.isTimerRunning)

        // Time passes while passage 1 is mid-turn (unsettled); must not accrue or qualify.
        now += 5_000L
        val transitionForInterrupted = coordinator.consumeTransitionForSettle(SlideTransition.FORWARD)
        assertEquals(SlideTransition.JUMP, transitionForInterrupted)
        val interrupted = tracker.settle(transitionForInterrupted)
        assertEquals(VisitOutcome.NONE, interrupted.outcome)
        assertTrue(interrupted.creditedRanges.isEmpty())
        assertEquals(0L, interrupted.activeDeltaMillis)

        // Passage 2 begins; stale settlement callback for passage 1 must be ignored.
        val p2 = coordinator.beginPassage(
            slide = textSlide(2, 42),
            isStructuralChapter = false,
            alreadyCredited = emptyList(),
        )
        assertNotEquals(p1, p2)
        coordinator.onPassageSettled(token, p1)
        assertTrue(coordinator.isPendingSettlement)
        assertFalse(coordinator.isTimerRunning)

        // Stale host token callback for p2 must also be ignored.
        coordinator.onPassageSettled(token + 99L, p2)
        assertTrue(coordinator.isPendingSettlement)

        // Time before p2 settles must not count.
        now += 10_000L
        coordinator.onPassageSettled(token, p2)
        assertFalse(coordinator.isPendingSettlement)
        assertTrue(coordinator.isTimerRunning)

        // Only 1s after settlement -> skipped (the 10s pre-settlement time was never counted).
        now += 1_000L
        val settled = tracker.settle(coordinator.consumeTransitionForSettle(SlideTransition.FORWARD))
        assertEquals(VisitOutcome.SKIPPED, settled.outcome)
        assertEquals(0L, settled.activeDeltaMillis)
        assertTrue(settled.creditedRanges.isEmpty())
    }

    @Test
    fun overlayAndBackgroundPauseHoldTimerAcrossSettlementUntilVisible() {
        var now = 1_000L
        val tracker = ReadingCreditTracker(initialWpm = 240.0, clock = { now })
        val coordinator = ReaderPassageTimerCoordinator(tracker)

        val token = coordinator.attachHost()
        coordinator.setUiVisible(token, visible = false) // Sheet or background covers reader.

        val p1 = coordinator.beginPassage(
            slide = textSlide(0, 40),
            isStructuralChapter = false,
            alreadyCredited = emptyList(),
        )
        // Settlement fires while overlay is open -> must stay paused with 0ms accrued.
        coordinator.onPassageSettled(token, p1)
        assertFalse(coordinator.isPendingSettlement)
        assertFalse(coordinator.isTimerRunning)

        now += 30_000L
        // Overlay closes -> timer begins counting from now.
        coordinator.setUiVisible(token, visible = true)
        assertTrue(coordinator.isTimerRunning)

        now += 3_000L
        // Background pause arrives -> elapsed 3s is frozen.
        coordinator.setUiVisible(token, visible = false)
        assertFalse(coordinator.isTimerRunning)

        now += 25_000L
        // Foreground returns -> resumes from 3s.
        coordinator.setUiVisible(token, visible = true)
        assertTrue(coordinator.isTimerRunning)

        now += 3_000L // Total visible settled foreground time = 6s (>= 5.5s threshold).
        val settled = tracker.settle(coordinator.consumeTransitionForSettle(SlideTransition.FORWARD))
        assertEquals(VisitOutcome.READ, settled.outcome)
        assertEquals(6_000L, settled.activeDeltaMillis)
        assertEquals(listOf(WordRange(0, 40)), settled.creditedRanges)
    }

    @Test
    fun rotationPreservesAccumulatedTimeAndIgnoresOldHostDetach() {
        var now = 1_000L
        val tracker = ReadingCreditTracker(initialWpm = 240.0, clock = { now })
        val coordinator = ReaderPassageTimerCoordinator(tracker)

        val token1 = coordinator.attachHost()
        coordinator.setUiVisible(token1, visible = true)
        val p1 = coordinator.beginPassage(
            slide = textSlide(0, 40),
            isStructuralChapter = false,
            alreadyCredited = emptyList(),
        )
        coordinator.onPassageSettled(token1, p1)
        now += 4_000L

        // Old screen detaches for rotation -> timer pauses without resetting accumulated 4s.
        coordinator.detachHost(token1)
        assertFalse(coordinator.isTimerRunning)
        now += 15_000L // Time while rotating must not accrue.

        // New screen attaches and reports same passage settled.
        val token2 = coordinator.attachHost()
        coordinator.setUiVisible(token2, visible = true)
        coordinator.onPassageSettled(token2, p1)
        assertTrue(coordinator.isTimerRunning)

        // Late dispose from old screen must not disturb active token2.
        coordinator.detachHost(token1)
        assertTrue(coordinator.isTimerRunning)

        now += 2_000L // Total visible time = 4s + 2s = 6s.
        val settled = tracker.settle(coordinator.consumeTransitionForSettle(SlideTransition.FORWARD))
        assertEquals(VisitOutcome.READ, settled.outcome)
        assertEquals(6_000L, settled.activeDeltaMillis)
    }

    @Test
    fun longPassageScrollExposureBeforeSettlementLimitsCreditedRangeUntilScrolled() {
        var now = 1_000L
        val tracker = ReadingCreditTracker(initialWpm = 240.0, clock = { now })
        val coordinator = ReaderPassageTimerCoordinator(tracker)

        val token = coordinator.attachHost()
        coordinator.setUiVisible(token, visible = true)

        val p1 = coordinator.beginPassage(
            slide = textSlide(0, 100),
            isStructuralChapter = false,
            alreadyCredited = emptyList(),
        )
        // Initial layout reports only top 50% of the long passage is visible BEFORE animation settles.
        coordinator.updateExposedFraction(0.5f)
        coordinator.onPassageSettled(token, p1)

        // Read for 10s without scrolling further -> only first 50 words should be credited.
        now += 10_000L
        val settled = tracker.settle(coordinator.consumeTransitionForSettle(SlideTransition.FORWARD))
        assertEquals(VisitOutcome.READ, settled.outcome)
        assertEquals(listOf(WordRange(0, 50)), settled.creditedRanges)
    }

    @Test
    fun viewModelTracksPassageIdsInterruptionsAndCreditUnderAttachedHost() = runBlocking {
        val zone = ZoneId.systemDefault()
        val day = LocalDate.of(2026, 7, 1)
        var now = day.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()

        val book = seedIndexedBook(sentenceCount = 12, wordsPerSentence = 20) // 240 words
        preferences.edit().putInt("word_limit", 40).commit()

        val vm = newViewModel(clock = { now }, zoneId = { zone })
        vm.open(book.id)
        val initial = vm.awaitReady()
        assertTrue(initial.passageId > 0L)
        val host = requireNotNull(initial.timerHost)
        val token = host.attachHost()
        host.setUiVisible(token, visible = true)
        host.onPassageSettled(token, initial.passageId)

        // Read slide 0 [0, 40) for 10s, then turn forward to slide 1 [40, 80).
        now += 10_000L
        vm.next()
        val slide1 = vm.awaitReady { it.current.startWord == 40 }
        assertTrue(slide1.passageId > initial.passageId)
        val runId = dao.readingRuns(book.id).single().id
        assertEquals(40, dao.creditedWordCount(runId))

        // Interrupt slide 1 mid-turn (NEVER calling onPassageSettled for slide 1), even after 10s -> 0 credit for slide 1.
        now += 10_000L
        vm.next()
        val slide2 = vm.awaitReady { it.current.startWord == 80 }
        assertTrue(slide2.passageId > slide1.passageId)
        assertEquals(40, dao.creditedWordCount(runId))
        assertEquals(10_000L, dao.readingRun(runId)?.activeMillis)

        // Settle slide 2 and turn backward to slide 1.
        host.onPassageSettled(token, slide2.passageId)
        now += 10_000L
        vm.previous()
        val backToSlide1 = vm.awaitReady { it.current.startWord == 40 }
        assertTrue(backToSlide1.passageId > slide2.passageId)
        assertEquals(80, dao.creditedWordCount(runId)) // [0,40) + [80,120)
        assertEquals(20_000L, dao.readingRun(runId)?.activeMillis)

        // Settle backToSlide1; non-length settings change must keep same passageId.
        host.onPassageSettled(token, backToSlide1.passageId)
        now += 3_000L
        host.setUiVisible(token, visible = false)
        now += 20_000L // Settings sheet open.
        vm.applySettings(backToSlide1.settings.copy(fontSize = 24))
        val restyled = vm.awaitReady { it.settings.fontSize == 24 }
        assertEquals(backToSlide1.passageId, restyled.passageId)
        host.setUiVisible(token, visible = true)

        // Spend 3s more (total 6s on slide 1) and resize wordLimit to 20 -> carries or settles accurately.
        now += 3_000L
        vm.applySettings(restyled.settings.copy(wordLimit = 20))
        val resized = vm.awaitReady { it.settings.wordLimit == 20 }
        assertTrue(resized.passageId > restyled.passageId)
        assertEquals(120, dao.creditedWordCount(runId)) // [0,40) + [40,80) + [80,120) settled!

        // After a preview jump, resumeHere keeps the same passageId.
        vm.jumpToWord(160)
        val preview = vm.awaitReady { it.isPreview && it.current.startWord == 160 }
        host.onPassageSettled(token, preview.passageId)

        vm.resumeHere()
        val adopted = vm.awaitReady { !it.isPreview }
        assertEquals(preview.passageId, adopted.passageId)

        // Session close settles settled visible time, while discarding any unsettled mid-turn slide.
        vm.next()
        val unsettledTail = vm.awaitReady { it.current.startWord == 180 }
        now += 15_000L // Unsettled!
        vm.close()
        assertEquals(120, dao.creditedWordCount(runId))
    }

    @Test
    fun rapidBackToBackTapsAdvanceOnePassagePerTapAndMatchReducedMotionCredit() = runBlocking {
        val zone = ZoneId.systemDefault()
        val day = LocalDate.of(2026, 7, 2)
        val book = seedIndexedBook(sentenceCount = 12, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 20).commit()

        // Animated run: 120ms turn delay before settlement, then 4s reading per settled slide.
        var animatedNow = day.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val animatedVm = newViewModel(clock = { animatedNow }, zoneId = { zone })
        animatedVm.open(book.id)
        var animatedState = animatedVm.awaitReady()
        val animatedHost = requireNotNull(animatedState.timerHost)
        val animatedToken = animatedHost.attachHost()
        animatedHost.setUiVisible(animatedToken, visible = true)
        animatedHost.onPassageSettled(animatedToken, animatedState.passageId)

        // Read 3 slides with 120ms animation settling delay before each 4s read.
        repeat(3) {
            animatedNow += 4_000L
            animatedVm.next()
            val prevId = animatedState.passageId
            animatedState = animatedVm.awaitReady { it.passageId != prevId }
            animatedNow += 120L // Animation time must not accrue!
            animatedHost.onPassageSettled(animatedToken, animatedState.passageId)
        }
        // Rapidly queue 5 taps without settling intermediate slides -> lands exactly 5 slides ahead.
        val startWordBeforeRapid = requireNotNull(animatedState.current.startWord)
        repeat(5) { animatedVm.next() }
        val afterRapid = animatedVm.awaitReady { it.current.startWord == startWordBeforeRapid + 100 }
        assertEquals(startWordBeforeRapid + 100, afterRapid.current.startWord)
        animatedVm.close()

        val animatedRun = dao.readingRuns(book.id).last()
        val animatedCredited = dao.creditedWordCount(animatedRun.id)
        val animatedActiveMs = animatedRun.activeMillis

        // A reread request would resume the unfinished run. Compare an identical fresh book.
        val reducedBook = seedIndexedBook(sentenceCount = 12, wordsPerSentence = 20)
        var reducedNow = day.atTime(11, 0).atZone(zone).toInstant().toEpochMilli()
        val reducedVm = newViewModel(clock = { reducedNow }, zoneId = { zone })
        reducedVm.open(reducedBook.id)
        var reducedState = reducedVm.awaitReady()
        val reducedHost = requireNotNull(reducedState.timerHost)
        val reducedToken = reducedHost.attachHost()
        reducedHost.setUiVisible(reducedToken, visible = true)
        reducedHost.onPassageSettled(reducedToken, reducedState.passageId)

        repeat(3) {
            reducedNow += 4_000L
            reducedVm.next()
            val prevId = reducedState.passageId
            reducedState = reducedVm.awaitReady { it.passageId != prevId }
            reducedHost.onPassageSettled(reducedToken, reducedState.passageId)
        }
        reducedVm.close()

        val reducedRun = dao.readingRuns(reducedBook.id).single()
        assertEquals(60, animatedCredited)
        assertEquals(12_000L, animatedActiveMs)
        assertNotEquals(animatedRun.id, reducedRun.id)
        assertEquals(animatedCredited, dao.creditedWordCount(reducedRun.id))
        assertEquals(animatedActiveMs, reducedRun.activeMillis)
    }

    @Test
    fun aNewLengthKeepsTheSentenceTheReaderScrolledTo() = runBlocking {
        val book = seedIndexedBook(sentenceCount = 12, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 100).commit()
        val vm = newViewModel(clock = { 1_000L }, zoneId = { ZoneId.systemDefault() })
        vm.open(book.id)
        val opened = vm.awaitReady()
        val host = requireNotNull(opened.timerHost)
        assertNull("Nothing has moved yet", host.placeInView(opened.passageId))
        assertEquals(0, vm.pageOf(20)?.current?.startWord)

        host.placeInView(opened.passageId, 70)
        assertEquals(60, vm.pageOf(20)?.current?.startWord)
        vm.applySettings(opened.settings.copy(fontSize = 30))
        assertEquals(0, vm.awaitReady { it.settings.fontSize == 30 }.current.startWord)
        vm.applySettings(opened.settings.copy(fontSize = 30, wordLimit = 20))
        val short = vm.awaitReady { it.settings.wordLimit == 20 }
        assertEquals(60 to 70, short.current.startWord to short.anchorWord)
        assertEquals("A new length does not save a place or credit", 0, short.savedWord)
        assertEquals(0, dao.creditedWordCount(dao.readingRuns(book.id).single().id))

        // The old passage's place says nothing about another passage.
        vm.next()
        val turned = vm.awaitReady { it.current.startWord == 80 }
        assertNull(host.placeInView(turned.passageId))
    }

    @Test
    fun aBookClosedAfterANewLengthOpensAtTheSentenceInView() = runBlocking {
        val book = seedIndexedBook(sentenceCount = 12, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 100).commit()
        val vm = newViewModel(clock = { 1_000L })
        vm.open(book.id)
        val opened = vm.awaitReady()
        requireNotNull(opened.timerHost).placeInView(opened.passageId, 70)
        vm.applySettings(opened.settings.copy(wordLimit = 20))
        vm.awaitReady { it.settings.wordLimit == 20 }

        vm.close()
        awaitResumeWord(book.id, 70)

        val again = newViewModel(clock = { 1_000L })
        again.open(book.id)
        val reopened = again.awaitReady()
        assertEquals(60 to 70, reopened.current.startWord to reopened.anchorWord)
        assertFalse(reopened.isPreview)
    }

    @Test
    fun keepReadingAfterStillInProgressKeepsThePlaceInView() = runBlocking {
        val book = seedIndexedBook(sentenceCount = 12, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 100).commit()
        val vm = newViewModel(clock = { 1_000L })
        vm.open(book.id)
        val opened = vm.awaitReady()
        requireNotNull(opened.timerHost).placeInView(opened.passageId, 70)
        vm.markAsFinished()
        vm.awaitReady { it.completionFeedback == CompletionFeedback.NotYet }
        vm.dismissCompletionFeedback()
        vm.awaitReady { it.completionFeedback == null }

        vm.close()
        awaitResumeWord(book.id, 70)
    }

    @Test
    fun aChapterThatBeginsWithoutWordsSavesItsStart() = runBlocking {
        val book = seedBookWithAWordlessChapterStart()
        preferences.edit().putInt("word_limit", 20).commit()
        val vm = newViewModel(clock = { 1_000L })
        vm.open(book.id)
        vm.awaitReady()

        vm.next()
        val divider = vm.awaitReady { it.chapterIndex == 1 }
        assertNull(divider.current.startWord)
        assertEquals(20, dao.readingRuns(book.id).single().resumeWord)
    }

    @Test
    fun resizeCarryPreservesUnsettledPartialTimeAcrossAttachedUiSettlement() = runBlocking {
        val zone = ZoneId.systemDefault()
        val day = LocalDate.of(2026, 7, 3)
        var now = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

        val book = seedIndexedBook(sentenceCount = 6, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()

        val vm = newViewModel(clock = { now }, zoneId = { zone })
        vm.open(book.id)
        val s0 = vm.awaitReady()
        val host = requireNotNull(s0.timerHost)
        val token = host.attachHost()
        host.setUiVisible(token, visible = true)
        host.onPassageSettled(token, s0.passageId)
        val runId = dao.readingRuns(book.id).single().id

        // Spend 3.5s on [0, 40) (below 5.5s threshold), open settings (paused), shrink to 20 words.
        now += 3_500L
        host.setUiVisible(token, visible = false)
        now += 15_000L // Settings open; must not count.
        vm.applySettings(s0.settings.copy(wordLimit = 20))
        val shrunk = vm.awaitReady { it.settings.wordLimit == 20 }
        assertEquals(0, shrunk.current.startWord)
        assertEquals(20, shrunk.current.endWordExclusive)

        // Settlement arrives while settings are closing; resume once visible.
        host.onPassageSettled(token, shrunk.passageId)
        host.setUiVisible(token, visible = true)

        // Only 1s more (3.5s carried + 1s = 4.5s >= 2.75s threshold for 20 words) earns credit.
        now += 1_000L
        vm.next()
        vm.awaitReady { it.current.startWord == 20 }
        assertEquals(20, dao.creditedWordCount(runId))
        assertEquals(4_500L, dao.readingRun(runId)?.activeMillis)
        vm.close()
    }

    @Test
    fun detachedViewModelModeStartsImmediatelyAndDoubleResizePreservesCarriedTime() {
        var now = 1_000L
        val tracker = ReadingCreditTracker(initialWpm = 240.0, clock = { now })
        val coordinator = ReaderPassageTimerCoordinator(tracker, requireHost = false)

        // Detached mode (no UI host attached): starts running immediately and honors manual pause/resume.
        coordinator.beginPassage(textSlide(0, 40), isStructuralChapter = false, alreadyCredited = emptyList())
        assertFalse(coordinator.isPendingSettlement)
        assertTrue(coordinator.isTimerRunning)
        now += 3_000L
        coordinator.pauseManual()
        assertFalse(coordinator.isTimerRunning)
        now += 10_000L
        coordinator.resumeManual()
        assertTrue(coordinator.isTimerRunning)
        now += 3_000L
        val detachedSettled = tracker.settle(coordinator.consumeTransitionForSettle(SlideTransition.FORWARD))
        assertEquals(VisitOutcome.READ, detachedSettled.outcome)
        assertEquals(6_000L, detachedSettled.activeDeltaMillis)

        // Attached mode: resizing again before a carried passage settles retains carriedMillis cleanly.
        val token = coordinator.attachHost()
        coordinator.setUiVisible(token, visible = true)
        coordinator.beginPassage(
            slide = textSlide(40, 80),
            isStructuralChapter = false,
            alreadyCredited = emptyList(),
            initialElapsedMillis = 3_500L,
            carriedFromResize = true,
        )
        val pendingCarry = coordinator.consumePendingResizeCarry()
        assertEquals(3_500L, pendingCarry?.carriedMillis)
        assertEquals(WordRange(40, 80), pendingCarry?.previousRange)
        assertNull(coordinator.consumePendingResizeCarry())

        // Fallback transition key stays stable across non-turn metadata updates when passageId == 0.
        assertEquals(
            resolvePassageTransitionKey(0L, "b1", 0, 0, 10),
            resolvePassageTransitionKey(0L, "b1", 0, 0, 10),
        )
        assertNotEquals(
            resolvePassageTransitionKey(0L, "b1", 0, 0, 10),
            resolvePassageTransitionKey(0L, "b1", 0, 10, 20),
        )
        assertEquals(7L, resolvePassageTransitionKey(7L, "b1", 0, 0, 10))
    }

    @Test
    fun aTurnStillTurnsWhenThePlaceCannotBeSaved() = runBlocking {
        val book = seedIndexedBook(sentenceCount = 12, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 20).commit()
        val vm = newViewModel(clock = { 1_000L })
        vm.open(book.id)
        vm.awaitReady()

        refuseWritesOf("resumeWord")
        vm.next()
        val turned = vm.awaitPast { it.current.startWord == 20 }
        assertEquals(20, turned.current.startWord)
        assertEquals(0, turned.savedWord)

        database.openHelper.writableDatabase.execSQL("DROP TRIGGER full_storage")
        vm.next()
        assertEquals(40, vm.awaitPast { it.current.startWord == 40 }.savedWord)
        assertEquals(40, dao.readingRuns(book.id).single().resumeWord)
    }

    @Test
    fun thePageStaysWhenThePlaceInViewCannotBeSaved() = runBlocking {
        // One thread keeps the actions in the order they were asked for.
        Dispatchers.setMain(Dispatchers.Default.limitedParallelism(1))
        val book = seedIndexedBook(sentenceCount = 12, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 100).commit()
        val vm = newViewModel(clock = { 1_000L })
        vm.open(book.id)
        val opened = vm.awaitReady()
        requireNotNull(opened.timerHost).placeInView(opened.passageId, 70)
        refuseWritesOf("resumeWord")

        for (save in listOf(vm::savePositionNow, vm::keepPlaceInView)) {
            val seen = vm.statesDuring(save)
            assertTrue("$seen", seen.all { it is TextReaderState.Ready })
        }
    }

    @Test
    fun aPreviewStaysAPreviewWhenItsPlaceCannotBeSaved() = runBlocking {
        Dispatchers.setMain(Dispatchers.Default.limitedParallelism(1))
        val book = seedIndexedBook(sentenceCount = 12, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()
        val vm = newViewModel(clock = { 1_000L })
        vm.open(book.id)
        vm.awaitReady()
        vm.jumpToWord(160)
        vm.awaitReady { it.isPreview }
        refuseWritesOf("resumeWord")

        val seen = vm.statesDuring(vm::resumeHere)
        assertTrue("$seen", seen.all { it is TextReaderState.Ready && it.isPreview })
    }

    @Test
    fun aBookThatCannotBeMarkedFinishedStaysOpenAndUnfinished() = runBlocking {
        var now = 1_000L
        val book = seedIndexedBook(sentenceCount = 2, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()
        val vm = newViewModel(clock = { now })
        vm.open(book.id)
        val opened = vm.awaitReady()
        refuseWritesOf("finishedAtMillis")

        now += 10_000L
        vm.markAsFinished()
        val after = vm.awaitPast { it.passageId != opened.passageId }
        assertFalse(after.isFinished)
        assertNull(after.completionFeedback)
        val run = dao.readingRuns(book.id).single()
        assertNull(run.finishedAtMillis)
        assertEquals(40, dao.creditedWordCount(run.id))
    }

    @Test
    fun aBookWithoutItsTextIsStillUnavailable() = runBlocking {
        val book = seedIndexedBook(sentenceCount = 2, wordsPerSentence = 20)
        File(tempDir, book.id).deleteRecursively()
        val vm = newViewModel(clock = { 1_000L })
        vm.open(book.id)
        withTimeout(5_000) { vm.state.first { it is TextReaderState.Unavailable } }
        Unit
    }

    /** The database refuses to change [column] of a reading run, as it does when the storage is full. */
    private fun refuseWritesOf(column: String) = database.openHelper.writableDatabase.execSQL(
        "CREATE TRIGGER full_storage BEFORE UPDATE OF $column ON reading_runs BEGIN SELECT RAISE(ABORT, 'full'); END",
    )

    /** The next page that matches. Fails at once when the book closes instead. */
    private suspend fun TextReaderViewModel.awaitPast(predicate: (TextReaderState.Ready) -> Boolean): TextReaderState.Ready {
        val found = withTimeout(5_000) {
            state.first { it is TextReaderState.Unavailable || it is TextReaderState.Ready && predicate(it) }
        }
        assertTrue("$found", found is TextReaderState.Ready)
        return found as TextReaderState.Ready
    }

    /** Every state while [action] runs. A change of the font after it shows that it is done. */
    private suspend fun TextReaderViewModel.statesDuring(action: () -> Unit): List<TextReaderState> = coroutineScope {
        val seen = CopyOnWriteArrayList<TextReaderState>()
        val watching = launch(Dispatchers.Unconfined) { state.collect { seen += it } }
        val settings = awaitReady().settings
        val size = if (settings.fontSize == 24) 26 else 24
        action()
        applySettings(settings.copy(fontSize = size))
        awaitReady { it.settings.fontSize == size }
        watching.cancel()
        seen.toList()
    }

    private fun textSlide(start: Int, end: Int) = TextSlide(
        paragraphs = listOf(TextParagraph("Passage words.")),
        startWord = start,
        endWordExclusive = end,
    )

    private fun headingSlide(start: Int, end: Int) = TextSlide(
        paragraphs = listOf(TextParagraph("Chapter One", headingLevel = 1)),
        startWord = start,
        endWordExclusive = end,
    )

    private suspend fun seedIndexedBook(sentenceCount: Int, wordsPerSentence: Int): BookEntity {
        val bookId = UUID.randomUUID().toString().replace("-", "").repeat(2)
        val totalWords = sentenceCount * wordsPerSentence
        val bookDir = File(tempDir, bookId).apply { check(mkdirs()) }

        val textBuilder = StringBuilder()
        val wordOffsets = JSONArray()
        val sentenceEnds = JSONArray()
        for (sentenceIndex in 0 until sentenceCount) {
            if (sentenceIndex > 0) textBuilder.append(' ')
            for (wordIndex in 0 until wordsPerSentence) {
                if (wordIndex > 0) textBuilder.append(' ')
                val start = textBuilder.length
                val token = if (wordIndex == 0) "Sentence${sentenceIndex + 1}" else "word${wordIndex + 1}"
                textBuilder.append(token)
                val end = textBuilder.length
                wordOffsets.put(JSONArray().put(start).put(end))
            }
            textBuilder.append('.')
            sentenceEnds.put(textBuilder.length)
        }

        val block = JSONObject()
            .put("kind", "paragraph")
            .put("text", textBuilder.toString())
            .put("wordStart", 0)
            .put("wordOffsets", wordOffsets)
            .put("sentenceEnds", sentenceEnds)
        File(bookDir, "section-0.json").writeText(JSONArray().put(block).toString())

        val section = JSONObject()
            .put("title", "Chapter 1")
            .put("wordStart", 0)
            .put("wordCount", totalWords)
            .put("blocks", "section-0.json")
        val index = JSONObject()
            .put("version", 1)
            .put("sections", JSONArray().put(section))
        File(bookDir, "index.json").writeText(index.toString())

        val book = BookEntity(
            id = bookId,
            title = "Turn Timer Fixture",
            author = "Fixture Author",
            wordCount = totalWords,
            importedAtMillis = 1_000L,
        )
        dao.addBook(book)
        return book
    }

    /** Chapter 1 has 20 words. Chapter 2 is "* * *", a page break, then three sentences of 20 words. */
    private suspend fun seedBookWithAWordlessChapterStart(): BookEntity {
        val bookId = UUID.randomUUID().toString().replace("-", "").repeat(2)
        val bookDir = File(tempDir, bookId).apply { check(mkdirs()) }

        fun paragraph(wordStart: Int, sentences: Int): JSONObject {
            val text = StringBuilder()
            val wordOffsets = JSONArray()
            val sentenceEnds = JSONArray()
            repeat(sentences) {
                repeat(20) { word ->
                    if (text.isNotEmpty()) text.append(' ')
                    val start = text.length
                    text.append(if (word == 0) "Sentence" else "word")
                    wordOffsets.put(JSONArray().put(start).put(text.length))
                }
                text.append('.')
                sentenceEnds.put(text.length)
            }
            return JSONObject()
                .put("kind", "paragraph")
                .put("text", text.toString())
                .put("wordStart", wordStart)
                .put("wordOffsets", wordOffsets)
                .put("sentenceEnds", sentenceEnds)
        }
        val divider = JSONObject()
            .put("kind", "paragraph")
            .put("text", "* * *")
            .put("wordStart", 20)
            .put("wordOffsets", JSONArray())
            .put("sentenceEnds", JSONArray())
        val pageBreak = JSONObject().put("kind", "pageBreak").put("label", JSONObject.NULL)
        File(bookDir, "section-0.json").writeText(JSONArray().put(paragraph(0, 1)).toString())
        File(bookDir, "section-1.json").writeText(JSONArray().put(divider).put(pageBreak).put(paragraph(20, 3)).toString())

        fun section(number: Int, wordStart: Int, wordCount: Int) = JSONObject()
            .put("title", "Chapter ${number + 1}")
            .put("wordStart", wordStart)
            .put("wordCount", wordCount)
            .put("blocks", "section-$number.json")
        val index = JSONObject()
            .put("version", 1)
            .put("sections", JSONArray().put(section(0, 0, 20)).put(section(1, 20, 60)))
        File(bookDir, "index.json").writeText(index.toString())

        val book = BookEntity(
            id = bookId,
            title = "Divider Fixture",
            author = "Fixture Author",
            wordCount = 80,
            importedAtMillis = 1_000L,
        )
        dao.addBook(book)
        return book
    }

    private fun newViewModel(
        clock: () -> Long,
        zoneId: () -> ZoneId = ZoneId::systemDefault,
    ): TextReaderViewModel = TextReaderViewModel.createForTest(
        application = application,
        savedState = SavedStateHandle(),
        dao = dao,
        indexDirectoryFor = { id -> File(tempDir, id) },
        preferences = preferences,
        clock = clock,
        zoneId = zoneId,
    )

    private suspend fun awaitResumeWord(bookId: String, word: Int) = withTimeout(5_000) {
        while (dao.readingRuns(bookId).single().resumeWord != word) delay(10)
    }

    private suspend fun TextReaderViewModel.awaitReady(
        predicate: (TextReaderState.Ready) -> Boolean = { true },
    ): TextReaderState.Ready = withTimeout(5_000) {
        state.first { current -> current is TextReaderState.Ready && predicate(current) } as TextReaderState.Ready
    }
}
