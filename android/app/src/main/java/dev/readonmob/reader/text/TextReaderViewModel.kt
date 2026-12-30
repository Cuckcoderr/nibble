package dev.readonmob.reader.text

import android.app.Application
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.appearance.AppearancePreferences
import dev.readonmob.reader.appearance.AppearanceStyle
import dev.readonmob.reader.appearance.SettingsPage
import dev.readonmob.reader.appearance.resolveAppearanceStyle
import dev.readonmob.reader.appearance.toReaderSettings
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.ReadingRunEntity
import dev.readonmob.reader.epub.BookPictures
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class TextReaderViewModel private constructor(
    application: Application,
    private val savedState: SavedStateHandle,
    private val dao: ReaderDao,
    private val indexDirectoryFor: (String) -> File,
    private val preferences: SharedPreferences,
    private val onAppearanceChanged: (AppearanceStyle) -> Unit,
    private val clock: () -> Long,
    // Times a passage. A corrected phone clock does not move it.
    elapsed: () -> Long,
    private val zoneId: () -> ZoneId,
    requireHost: Boolean = true,
    noteRead: AtomicBoolean = noteReadInThisProcess,
) : AndroidViewModel(application) {
    constructor(application: Application, savedState: SavedStateHandle) : this(
        application = application,
        savedState = savedState,
        dao = (application as ReaderApplication).database.readerDao(),
        indexDirectoryFor = application.epubImporter::indexDirectory,
        preferences = application.readerPreferences,
        onAppearanceChanged = application::onAppearanceCommitted,
        clock = System::currentTimeMillis,
        elapsed = SystemClock::elapsedRealtime,
        zoneId = ZoneId::systemDefault,
    )

    private val mutableState = MutableStateFlow<TextReaderState>(TextReaderState.Closed)
    val state = mutableState.asStateFlow()

    private var settings = AppearancePreferences.read(preferences).toReaderSettings()

    private val creditTracker = ReadingCreditTracker(
        initialWpm = ReadingPace.saved(preferences),
        clock = elapsed,
    )
    private val timerCoordinator = ReaderPassageTimerCoordinator(creditTracker, requireHost)
    private val activityRecorder = ReadingActivityRecorder(dao, preferences, ReadingPace.KEY, clock, zoneId)
    private val openVisit = OpenVisitStore(preferences, noteRead)
    private val actionLock = Mutex()
    @Volatile
    private var sessionJob: Job? = null
    private var session: BookSession? = null
    private var cursor: Cursor? = null

    init {
        savedState.get<String>(OPEN_BOOK)?.let { id -> savedState.get<Int>(PREVIEW_WORD)?.let { openAtWord(id, it) } ?: open(id) }
    }

    fun open(bookId: String) {
        openSession(bookId, startNewRun = false, targetWord = null)
    }

    fun openAtWord(bookId: String, wordOffset: Int) {
        openSession(bookId, startNewRun = false, targetWord = wordOffset)
    }

    fun startReread(bookId: String) {
        openSession(bookId, startNewRun = true, targetWord = null)
    }

    fun startReread() {
        val currentBookId = session?.book?.id ?: return
        openSession(currentBookId, startNewRun = true, targetWord = null)
    }

    private fun openSession(bookId: String, startNewRun: Boolean, targetWord: Int?) {
        settleBeforeDiscard()
        sessionJob?.cancel()
        val job = Job(viewModelScope.coroutineContext.job)
        sessionJob = job
        savedState[OPEN_BOOK] = bookId
        savedState[PREVIEW_WORD] = targetWord
        mutableState.value = TextReaderState.Loading
        launchInSession(job) {
            settings = AppearancePreferences.read(preferences).toReaderSettings()
            creditTracker.reset(ReadingPace.saved(preferences))
            session = null
            cursor = null
            timerCoordinator.resetForNewSession()
            openVisit.addLostVisit(activityRecorder) { dao.readingRun(it)?.activeMillis }
            val book = dao.book(bookId) ?: throw IOException("Unknown library book")
            val index = TextBookIndex(indexDirectoryFor(bookId))
            val chapters = withContext(Dispatchers.IO) { index.chapters() }
            if (chapters.isEmpty()) throw IOException("The book has no text index")
            val existingRuns = dao.readingRuns(bookId)
            val (run, runNumber) = when (val selection = selectRunForSession(existingRuns, startNewRun)) {
                is RunSelection.CreateNew -> ReadingRunEntity(
                    id = UUID.randomUUID().toString(),
                    bookId = bookId,
                    startedAtMillis = maxOf(clock(), existingRuns.mapNotNull { it.finishedAtMillis }.maxOrNull()?.plus(1L) ?: Long.MIN_VALUE),
                ).also { dao.addRun(it) } to selection.runNumber
                is RunSelection.Reuse -> selection.run to selection.runNumber
            }
            val creditedWords = dao.creditedWordCount(run.id)
            val minWord = chapters.first().wordStart
            val maxWord = (book.wordCount - 1).coerceAtLeast(minWord)
            val savedAnchor = (run.resumeWord ?: minWord).coerceIn(minWord, maxWord)
            val jumpAnchor = targetWord?.coerceIn(minWord, maxWord)
            val opened = BookSession(
                book = book,
                index = index,
                chapters = chapters,
                runId = run.id,
                runNumber = runNumber,
                isFinished = run.finishedAtMillis != null,
                savedWord = savedAnchor,
                activeMillis = run.activeMillis,
                creditedWords = creditedWords,
                pictures = BookPictures(indexDirectoryFor(bookId)),
            )
            session = opened
            val start = if (jumpAnchor != null) {
                opened.jumpCursor(jumpAnchor, settings.wordLimit)
            } else {
                val saved = opened.cursorAt(savedAnchor, settings.wordLimit, isPreview = false)
                // A book not read yet opens on its first step, which may be a picture.
                if (run.resumeWord == null) opened.openingPicture(saved, settings.wordLimit) else saved
            }
            show(opened, start, startTimer = true)
        }
    }

    fun close() {
        settleBeforeDiscard()
        timerCoordinator.clearSession()
        sessionJob?.cancel()
        sessionJob = null
        session = null
        cursor = null
        // Not remove(). An empty handle is not saved, so the copy from before a turn would bring the book back.
        savedState.set<String>(OPEN_BOOK, null)
        savedState.set<Int>(PREVIEW_WORD, null)
        mutableState.value = TextReaderState.Closed
    }

    fun pauseTimer() = timerCoordinator.pauseManual()
    fun resumeTimer() = timerCoordinator.resumeManual()
    fun onScrollExposure(fraction: Float) = timerCoordinator.updateExposedFraction(fraction)

    fun savePositionNow() {
        update { book, position -> if (!book.isFinished && !position.isPreview) savePlace(book, placeInView(book, position) ?: position.anchorWord) }
    }

    /** The app left the screen and Android may close it. Notes the open visit, then saves the first word in view. */
    fun keepPlaceInView() = update { book, position ->
        val visit = timerCoordinator.peekVisit()?.takeIf { !book.isFinished }
        if (visit == null) openVisit.forget() else openVisit.keep(book.runId, book.activeMillis, activityRecorder.currentDayEpoch(), visit)
        if (position.isPreview) savedState[PREVIEW_WORD] = timerCoordinator.placeInView(timerCoordinator.currentPassageId) ?: position.anchorWord
        placeInView(book, position)?.let { savePlace(book, it) }
    }

    override fun onCleared() = openVisit.leaveNote()

    /** Null in a preview, in a finished book, and while the passage stands where it opened. */
    private fun placeInView(book: BookSession, position: Cursor?): Int? =
        timerCoordinator.placeInView(timerCoordinator.currentPassageId)?.takeIf { !book.isFinished && position?.isPreview == false }

    /** False when the write failed. The reader goes on, and the next turn saves the newer place. */
    private suspend fun savePlace(book: BookSession, word: Int): Boolean =
        stored("the place in the book") { dao.saveResume(book.runId, resumeWord = word) }.also { if (it) book.savedWord = word }

    /** A full storage must not close the book, so a failed write never reaches [launchInSession]. */
    private suspend fun stored(what: String, write: suspend () -> Unit): Boolean = try {
        write()
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Log.e("ReadOnMob", "Could not save $what", error)
        false
    }

    fun previous() = move(-1)

    fun next() = move(1)

    fun openChapter(chapterIndex: Int) {
        update { book, position ->
            val chapter = book.chapters.indexOfFirst { it.index == chapterIndex }
            if (chapter >= 0) jump(book, position) { book.chapterStart(chapter, it) }
        }
    }

    fun jumpToWord(wordOffset: Int) {
        update { book, position ->
            val minWord = book.chapters.first().wordStart
            val target = wordOffset.coerceIn(minWord, (book.book.wordCount - 1).coerceAtLeast(minWord))
            jump(book, position) { book.jumpCursor(target, it) }
        }
    }

    private suspend fun jump(book: BookSession, position: Cursor, target: suspend (wordLimit: Int) -> Cursor) {
        placeInView(book, position)?.let { savePlace(book, it) }
        settleCurrent(book, SlideTransition.JUMP)
        book.showYourPlaceCue = false
        show(book, target(settings.wordLimit), startTimer = true)
    }

    fun resumeHere() {
        update { book, position ->
            // Without the write this is not the saved place, so the page stays a preview.
            if (!position.isPreview || !savePlace(book, position.anchorWord)) return@update
            book.showYourPlaceCue = false
            show(book, position.copy(isPreview = false), startTimer = false)
        }
    }

    fun returnToSavedPlace() {
        update { book, position ->
            if (!position.isPreview) return@update
            settleCurrent(book, SlideTransition.JUMP)
            book.showYourPlaceCue = true
            show(book, book.cursorAt(book.savedWord, settings.wordLimit, isPreview = false), startTimer = true)
        }
    }

    fun markAsFinished() {
        update { book, position ->
            if (book.isFinished) return@update
            val inView = timerCoordinator.placeInView(timerCoordinator.currentPassageId)
            settleCurrent(book, SlideTransition.STAY)
            val enough = ReadingCreditTracker.meetsCompletionThreshold(book.creditedWords, book.book.wordCount)
            if (enough && stored("the finished book") { dao.markRunFinished(book.runId, finishedAtMillis = clock()) }) {
                book.isFinished = true
                book.completionFeedback = CompletionFeedback.Celebrated(
                    runNumber = book.runNumber,
                    activeMillis = book.activeMillis.takeIf { it > 0L },
                )
                show(book, position, startTimer = false)
            } else {
                // After a failed write too, the timer runs again, without saying that too little was read.
                if (!enough) book.completionFeedback = CompletionFeedback.NotYet
                show(book, position, startTimer = true, keepInView = inView)
            }
        }
    }

    fun dismissCompletionFeedback() {
        update { book, position ->
            if (book.completionFeedback == null) return@update
            book.completionFeedback = null
            show(book, position, startTimer = false)
        }
    }

    fun applySettings(value: ReaderSettings) {
        val updatedStyle = value.resolveAppearanceStyle(settings)
        val clamped = updatedStyle.toReaderSettings()
        update { book, position ->
            val lengthChanged = settings.wordLimit != clamped.wordLimit
            val inView = timerCoordinator.placeInView(timerCoordinator.currentPassageId)
            val picture = book.pages(position.chapter, settings.wordLimit).getOrNull(position.slide)?.picture
            val carry = if (lengthChanged) {
                openVisit.forget()
                timerCoordinator.consumePendingResizeCarry()
                    ?: withContext(NonCancellable) { activityRecorder.prepareResizeAndPersist(creditTracker, book.runId, book.isFinished, book::applyCommit) }
            } else {
                null
            }
            settings = clamped
            withContext(Dispatchers.IO) {
                AppearancePreferences.write(preferences, updatedStyle, synchronous = true)
            }
            onAppearanceChanged(updatedStyle)
            if (lengthChanged) {
                book.forgetPages()
                val slides = book.pages(position.chapter, settings.wordLimit)
                val place = inView ?: position.anchorWord
                val pictureSlide = if (picture == null) -1 else slides.indexOfFirst { it.picture == picture }
                val slide = if (pictureSlide >= 0) pictureSlide else slideAt(slides, place)
                val rebuilt = slides.getOrNull(slide)
                val carriedMillis = carry?.takeIf { c ->
                    val prev = c.previousRange ?: return@takeIf false
                    val s = rebuilt?.startWord ?: return@takeIf false
                    val e = rebuilt.endWordExclusive ?: return@takeIf false
                    c.carriedMillis > 0L && s < prev.endWordExclusive && prev.startWord < e
                }?.carriedMillis ?: 0L
                show(
                    book,
                    position.copy(slide = slide, anchorWord = if (pictureSlide >= 0) position.anchorWord else place),
                    startTimer = true,
                    initialElapsedMillis = carriedMillis,
                    carriedFromResize = carriedMillis > 0L,
                    keepInView = inView,
                )
            } else {
                show(book, position, startTimer = false)
            }
        }
    }

    /** The page at another passage length, from the sentence in view. It saves nothing and leaves reading time alone. */
    suspend fun pageOf(wordLimit: Int): SettingsPage? {
        val book = session ?: return null
        val chapter = book.chapters[cursor?.chapter ?: return null]
        val ready = state.value as? TextReaderState.Ready ?: return null
        val first = timerCoordinator.placeInView(ready.passageId) ?: ready.textPage.startWord ?: return null
        return withContext(Dispatchers.IO) {
            runCatching { book.index.slides(chapter, wordLimit, fromWord = first) }.getOrNull()
                ?.takeIf { it.isNotEmpty() }?.let { SettingsPage(it[0], it.getOrNull(1)) }
        }
    }

    private fun move(direction: Int) {
        update { book, position ->
            val turned = book.turned(position, direction, settings.wordLimit) ?: return@update
            val transition = if (direction > 0) SlideTransition.FORWARD else SlideTransition.JUMP
            // Once the visit is taken from the tracker, only this block can save it and the new place.
            val previewAfterMove = withContext(NonCancellable) {
                val qualifiedAndPersisted = settleCurrent(book, transition)
                val stillPreview = position.isPreview && !(qualifiedAndPersisted && !book.isFinished)
                book.showYourPlaceCue = false
                ReaderNavigationTipPreferences.markDismissed(preferences)
                if (!stillPreview) savePlace(book, turned.anchorWord)
                stillPreview
            }
            show(book, turned.copy(isPreview = previewAfterMove), startTimer = true)
        }
    }

    private suspend fun settleCurrent(book: BookSession, transition: SlideTransition): Boolean {
        openVisit.forget()
        val effectiveTransition = timerCoordinator.consumeTransitionForSettle(transition)
        return withContext(NonCancellable) {
            activityRecorder.settleAndPersist(creditTracker, book.runId, book.isFinished, effectiveTransition, book::applyCommit)
        }
    }

    private fun settleBeforeDiscard() {
        openVisit.forget()
        val activeBook = session ?: return
        // The lock lets the book open again only after its place and last visit are stored.
        val savedBefore = activeBook.savedWord
        val placeToSave = placeInView(activeBook, cursor)
        val (settled, dayEpoch) = timerCoordinator.settleBeforeClose { activityRecorder.currentDayEpoch() }
        val hasVisit = !activeBook.isFinished && (settled.creditedRanges.isNotEmpty() || settled.activeDeltaMillis > 0L)
        if (placeToSave == null && !hasVisit) return
        // Keep the final write attached to the reader so joining its scope also waits for the save.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                actionLock.withLock {
                    if (placeToSave != null && activeBook.savedWord == savedBefore) savePlace(activeBook, placeToSave)
                    if (hasVisit) {
                        activityRecorder.applySettled(null, activeBook.runId, activeBook.isFinished, settled, dayEpoch, onCommitted = activeBook::applyCommit)
                    }
                }
            }
        }
    }

    private suspend fun show(
        book: BookSession,
        position: Cursor,
        startTimer: Boolean,
        initialElapsedMillis: Long = 0L,
        carriedFromResize: Boolean = false,
        // The word in view, when the same text gets a new passage id.
        keepInView: Int? = null,
    ) {
        val pages = book.pages(position.chapter, settings.wordLimit)
        val currentSlide = pages.getOrNull(position.slide) ?: TextSlide.BLANK
        val creditedRanges = if (book.isFinished) {
            emptyList()
        } else {
            dao.wordCredit(book.runId).map { WordRange(it.startWord, it.endWordExclusive) }
        }
        currentCoroutineContext().ensureActive()
        cursor = position
        savedState[PREVIEW_WORD] = if (position.isPreview) position.anchorWord else null
        // A finished book drops its visit.
        if (book.isFinished) openVisit.forget()
        val passageId = if (startTimer) {
            val structuralChapter = ReadingCreditTracker.isStructuralChapter(book.chapters[position.chapter])
            timerCoordinator.beginPassage(
                slide = currentSlide,
                isStructuralChapter = structuralChapter,
                alreadyCredited = creditedRanges,
                initialElapsedMillis = initialElapsedMillis,
                carriedFromResize = carriedFromResize,
                trackCredit = !book.isFinished,
            )
        } else {
            if (book.isFinished) timerCoordinator.clearActiveVisit()
            timerCoordinator.currentPassageId
        }
        keepInView?.let { timerCoordinator.placeInView(passageId, it) }
        mutableState.value = book.readyState(
            position = position,
            pages = pages,
            settings = settings,
            wordsPerMinute = ReadingPace.saved(preferences),
            navigationTipDismissed = ReaderNavigationTipPreferences.isDismissed(preferences),
            passageId = passageId,
            timerHost = timerCoordinator,
        )
        sessionJob?.let { viewModelScope.launch(it) { book.preparePictures(position.chapter) } }
    }

    private fun update(action: suspend (BookSession, Cursor) -> Unit) {
        val job = sessionJob ?: return
        launchInSession(job) {
            val book = session ?: return@launchInSession
            val position = cursor ?: return@launchInSession
            action(book, position)
        }
    }

    private fun launchInSession(job: Job, action: suspend () -> Unit) {
        viewModelScope.launch(job) {
            actionLock.withLock {
                try {
                    action()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: FileNotFoundException) {
                    Log.w("ReadOnMob", "The local book index is unavailable")
                    mutableState.value = TextReaderState.Unavailable
                } catch (error: Exception) {
                    Log.e("ReadOnMob", "Could not open the indexed passage", error)
                    mutableState.value = TextReaderState.Unavailable
                }
            }
        }
    }

    internal companion object {
        private const val OPEN_BOOK = "open_book"
        private const val PREVIEW_WORD = "preview_word"

        fun createForTest(
            application: Application,
            savedState: SavedStateHandle,
            dao: ReaderDao,
            indexDirectoryFor: (String) -> File,
            preferences: SharedPreferences,
            onThemeChanged: (Boolean) -> Unit = {},
            clock: () -> Long = System::currentTimeMillis,
            elapsed: () -> Long = clock,
            zoneId: () -> ZoneId = ZoneId::systemDefault,
            // Each model of a test stands for its own process, unless the test shares this.
            noteRead: AtomicBoolean = AtomicBoolean(),
        ): TextReaderViewModel = TextReaderViewModel(
            application = application,
            savedState = savedState,
            dao = dao,
            indexDirectoryFor = indexDirectoryFor,
            preferences = preferences,
            onAppearanceChanged = { onThemeChanged(it.dark) },
            clock = clock,
            elapsed = elapsed,
            zoneId = zoneId,
            requireHost = false,
            noteRead = noteRead,
        )
    }
}
