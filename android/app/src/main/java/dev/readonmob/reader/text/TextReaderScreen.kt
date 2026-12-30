package dev.readonmob.reader.text

import android.content.ClipData
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.readonmob.reader.BookBack
import dev.readonmob.reader.LocalClosingCover
import dev.readonmob.reader.LocalCoverLooks
import dev.readonmob.reader.OnChange
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.StillInProgressDialog
import dev.readonmob.reader.SwipeViews
import dev.readonmob.reader.appearance.ReadingSettingsScreen
import dev.readonmob.reader.appearance.SettingsPage
import dev.readonmob.reader.appearance.toAppearanceStyle
import dev.readonmob.reader.dragToShut
import dev.readonmob.reader.appearance.toReaderSettings
import dev.readonmob.reader.data.BookmarkEntity
import dev.readonmob.reader.data.CategoryChange
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.notes.JournalSource
import dev.readonmob.reader.lookup.DictionaryCreditsText
import dev.readonmob.reader.lookup.DictionaryInstallResult
import dev.readonmob.reader.lookup.DictionaryLookupOutcome
import dev.readonmob.reader.lookup.DictionaryQueryOptions
import dev.readonmob.reader.notes.NoteListItem
import dev.readonmob.reader.notes.NotesViewModel
import dev.readonmob.reader.notes.QuoteCardComposerOverlay
import dev.readonmob.reader.notes.ReaderNoteRequest
import dev.readonmob.reader.notes.noteRequest
import dev.readonmob.reader.notes.rememberQuoteShareHostState
import dev.readonmob.reader.profile.VocabularySaveKey
import dev.readonmob.reader.profile.VocabularySaveResult
import dev.readonmob.reader.rememberReaderHaptics
import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** While one of these is open, TalkBack must not read the page behind it. The pages beside the slide see to that themselves. */
private val COVERS_PAGE = setOf(ReaderOverlay.SETTINGS, ReaderOverlay.PICTURE)

/** Keeps the length of the book for a quote card. Every saved place changes the covers, and only this part follows them. */
@Composable
private fun KeepBookWords(bookId: String, kept: MutableIntState) {
    val words = LocalCoverLooks.current[bookId]?.words ?: return
    SideEffect { kept.intValue = words }
}

@Composable
internal fun TextReaderScreen(
    state: TextReaderState.Ready,
    onClose: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onChapter: (Int) -> Unit,
    onSettings: (ReaderSettings) -> Unit,
    onResumeHere: () -> Unit,
    onReturnToPlace: () -> Unit,
    onDismissCompletionFeedback: () -> Unit = {},
    onPauseTimer: () -> Unit = {},
    onResumeTimer: () -> Unit = {},
    onScrollExposure: (Float) -> Unit = {},
    bookmarks: List<BookmarkEntity> = emptyList(),
    passageNotes: List<NoteListItem> = emptyList(),
    onToggleBookmark: () -> Unit = {},
    onJumpToBookmark: (Int) -> Unit = {},
    onDeleteBookmark: (String) -> Unit = {},
    onRestoreBookmark: (BookmarkEntity) -> Unit = {},
    onReadSentence: suspend (Int) -> String? = { null },
    onPageOf: suspend (Int) -> SettingsPage? = { null },
    onComposeReflection: ((JournalSource) -> Unit)? = null,
    onSaveVocabulary: (String, String, String?, String) -> Unit = { _, _, _, _ -> },
    onAskAi: (String) -> Unit = {},
    onPassageSettled: (Long) -> Unit = {},
    onDismissNavigationTip: (() -> Unit)? = null,
    onLookupDetailed: suspend (String, DictionaryQueryOptions) -> DictionaryLookupOutcome = { word, _ -> DictionaryLookupOutcome(word, word, emptyList()) },
    onReadDictionaryCredits: (suspend (String) -> DictionaryCreditsText?)? = null,
    onRepairDictionary: (suspend () -> DictionaryInstallResult)? = null,
    savedVocabularyKeys: Set<VocabularySaveKey> = emptySet(),
    onSaveVocabularyConfirmed: (suspend (String, String, String?, String) -> VocabularySaveResult)? = null,
    onOpenVocabulary: (() -> Unit)? = null,
    onOpenDictionarySettings: (() -> Unit)? = null,
    readerNoteEditor: @Composable (ReaderNoteRequest, () -> Unit) -> Unit = { _, _ -> },
    onSaveVocabularyAtWord: ((word: String, language: String, pronunciation: String?, definition: String, startWord: Int?) -> Unit)? = null,
    onSaveVocabularyConfirmedAtWord: (suspend (String, String, String?, String, Int?) -> VocabularySaveResult)? = null,
    onOpenQuoteComposer: ((excerpt: String, bookTitle: String, bookAuthor: String?) -> Unit)? = null,
    /** The quote card named Beside the book shows it. */
    bookCoverFile: File? = null,
    bookSearchQuery: String? = null,
    highlightController: ReaderHighlightController? = null,
    onAddCategory: suspend (String) -> CategoryChange = { CategoryChange.Missing },
    onRenameCategory: suspend (String, String) -> CategoryChange = { _, _ -> CategoryChange.Missing },
    /** Every note of this book and maybe more. Only the open Passage notes asks. */
    bookNotes: () -> List<NoteListItem> = { passageNotes },
    /** What the panel of a slip works with. Without it a tap on a slip does nothing. */
    pageNotes: (() -> NotesViewModel)? = null,
    externalOverlayOpen: Boolean = false,
) {
    val overlay = rememberSaveable(saver = ReaderOverlayState.Saver) { ReaderOverlayState() }
    val chosen = rememberSaveable(saver = ChosenWords.saver(state.current)) { ChosenWords() }
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()

    val observedHighlightUi = highlightController?.state?.collectAsStateWithLifecycle()?.value
    val highlightUi = observedHighlightUi ?: ReaderHighlightUiState()
    val effectiveHighlights = highlightUi.highlights

    val currentChapter = state.chapters.firstOrNull { it.index == state.chapterIndex }
    val currentStartWord = state.current.startWord
    val currentEndWord = state.current.endWordExclusive
    val isBookmarked = currentStartWord != null && bookmarks.passageBookmark(currentStartWord, currentEndWord) != null
    var navigationTipDismissed by rememberSaveable(state.showNavigationTip) {
        mutableStateOf(!state.showNavigationTip)
    }
    val dismissNavigationTip = {
        if (!navigationTipDismissed) {
            navigationTipDismissed = true
            if (onDismissNavigationTip != null) onDismissNavigationTip()
            else ReaderNavigationTipPreferences.markDismissed(
                context.getSharedPreferences(ReaderApplication.READER_PREFERENCES_NAME, Context.MODE_PRIVATE),
            )
        }
    }
    val showNavigationTip = shouldShowNavigationTip(
        persistedDismissed = !state.showNavigationTip,
        localDismissed = navigationTipDismissed,
        isPreview = state.isPreview,
    )

    val quoteShare = rememberQuoteShareHostState(defaultDark = state.settings.dark)
    val quoteBookWords = remember { mutableIntStateOf(90_000) }
    KeepBookWords(state.bookId, quoteBookWords)
    // Only excerpt, title and author reach the composer; private note writing never does.
    fun openQuote(excerpt: String, bookTitle: String = state.bookTitle, bookAuthor: String? = state.bookAuthor) {
        val clean = excerpt.trim()
        if (clean.isEmpty()) return
        if (onOpenQuoteComposer != null) onOpenQuoteComposer(clean, bookTitle, bookAuthor)
        else quoteShare.open(clean, bookTitle, bookAuthor, state.bookId, bookCoverFile?.path, quoteBookWords.intValue)
    }

    fun copyPlainText(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, clean)))
        }
    }

    fun openHighlightNote(highlight: HighlightEntity, fallbackExcerpt: String) {
        val linkedNote = highlight.noteId?.let { id -> passageNotes.firstOrNull { it.note.id == id }?.note }
        overlay.write(highlight.noteRequest(linkedNote, fallbackExcerpt))
    }

    fun openLookupForSelection(text: String, exact: ExactTextSelection?) {
        overlay.lookUp(
            ReaderLookup(
                query = text,
                startWord = exact?.range?.wordRange?.startWord ?: currentStartWord,
                endWord = exact?.range?.wordRange?.endWordExclusive,
            ),
        )
    }

    fun writeOnPassage(excerpt: String) {
        val start = currentStartWord ?: 0
        overlay.write(ReaderNoteRequest(state.bookId, start, currentEndWord ?: start, excerpt))
    }

    fun writeOnWords(words: ExactTextSelection) = overlay.write(
        ReaderNoteRequest(
            bookId = state.bookId,
            startWord = words.range.wordRange.startWord,
            endWordExclusive = words.range.wordRange.endWordExclusive,
            initialExcerpt = words.text,
            marksWords = highlightController != null,
        ),
    )

    val overlayOpen = overlay.isOpen || showNavigationTip || quoteShare.isOpen || state.completionFeedback != null ||
        highlightUi.chosenMark != null || highlightUi.saveFailure != null
    val wordsOpen = chosen.text != null || highlightUi.chosenMark != null || highlightUi.saveFailure != null
    val closing = LocalClosingCover.current
    val timerOverlayOpen = overlayOpen || wordsOpen || highlightUi.pendingOverlap != null || externalOverlayOpen
    BookBack(closing, enabled = !overlayOpen, onBack = onClose)
    var bookmarksFirst by rememberSaveable { mutableStateOf(false) }
    // While two fingers change the text, only the page has the new size. It is stored when they leave.
    var pinched by remember(state.settings) { mutableStateOf<Int?>(null) }
    val page = pinched?.let { state.copy(settings = state.settings.copy(fontSize = it)) } ?: state
    val haptics = rememberReaderHaptics()
    // A turn of the page also changes this. Only the reader's own tap is felt.
    val bookmarkAsked = remember { booleanArrayOf(false) }
    LaunchedEffect(currentStartWord) { bookmarkAsked[0] = false }
    OnChange(isBookmarked) { on ->
        if (bookmarkAsked[0]) if (on) haptics.done() else haptics.turned(false)
        bookmarkAsked[0] = false
    }
    OnChange(highlightUi.undoBanner) { if (it?.category != null && !it.isUndoing && it.errorMessageRes == null) haptics.done() }
    OnChange(highlightUi.saveFailure != null) { if (it) haptics.notPossible() }

    var panelHeight by remember { mutableIntStateOf(0) }
    val lift = rememberPageLift(wordsOpen, chosen.settled || highlightUi.chosenMark != null, chosen.bounds, panelHeight)
    LaunchedEffect(state.current) { highlightController?.showPassage(state.current) }
    SideEffect { chosen.markId = highlightUi.chosenMarkId }
    // The mark counts as returning until the page shows it open, so its panel keeps its step meanwhile.
    LaunchedEffect(highlightUi.highlights, highlightUi.chosenMarkId) {
        val mark = chosen.returningMark ?: return@LaunchedEffect
        if (highlightUi.highlights.isEmpty()) return@LaunchedEffect
        if (highlightUi.chosenMarkId == mark || highlightUi.highlights.none { it.id == mark }) chosen.returningMark = null
        else highlightController?.chooseMark(mark)
    }
    val pictures = rememberPagePictures(state)
    var labelEdges by remember { mutableStateOf(88.dp to 88.dp) }
    var previewBarHeight by remember { mutableIntStateOf(0) }
    // The room without words above the slide, for its bookmark.
    val roomAbove = remember { mutableIntStateOf(0) }
    // A turn changes these three. Read only at a tap, they leave the bars above and below the page as they are.
    val latestStartWord by rememberUpdatedState(currentStartWord)
    val latestOnClose by rememberUpdatedState(onClose)
    val latestOnToggleBookmark by rememberUpdatedState(onToggleBookmark)
    val hasWords = currentStartWord != null
    val goTo = { page: BookPage ->
        when (page) {
            BookPage.SLIDE -> overlay.close()
            BookPage.CHAPTERS -> { bookmarksFirst = false; overlay.show(ReaderOverlay.CHAPTERS) }
            BookPage.NOTES -> overlay.show(ReaderOverlay.NOTES)
            BookPage.LOOKUP -> overlay.lookUp(ReaderLookup(startWord = latestStartWord))
        }
    }
    val wordBar = @Composable { page: BookPage ->
        ReaderWordBar(
            hasWords = hasWords,
            onChapters = { goTo(if (page == BookPage.CHAPTERS) BookPage.SLIDE else BookPage.CHAPTERS) },
            // On the slide it opens the wheel for all words of the slide. From another page it leads to the notes of the slide.
            onNotes = { if (page == BookPage.SLIDE) chosen.chooseAll() else goTo(if (page == BookPage.NOTES) BookPage.SLIDE else BookPage.NOTES) },
            onLookup = { goTo(BookPage.LOOKUP) },
            open = page,
            onLabelEdges = if (page == BookPage.SLIDE) { left, right -> labelEdges = left to right } else null,
        )
    }
    val pageTop = @Composable { page: BookPage ->
        PageTopBar(
            bookTitle = state.bookTitle,
            chapter = currentChapter,
            chapterIndex = state.chapterIndex,
            isBookmarked = isBookmarked,
            bookmarkEnabled = hasWords,
            onClose = { if (page == BookPage.SLIDE) latestOnClose() else overlay.close() },
            onToggleBookmark = { bookmarkAsked[0] = true; latestOnToggleBookmark() },
            onBookmarks = { bookmarksFirst = true; overlay.show(ReaderOverlay.CHAPTERS) },
            onSettings = { overlay.show(ReaderOverlay.SETTINGS) },
            free = { if (page == BookPage.SLIDE) roomAbove.intValue - lift() else 0 },
            closeLabel = if (page == BookPage.SLIDE) R.string.reader_library else R.string.reader_close,
        )
    }
    val openPage = overlay.open.page
    // Only the slide and the pages of the bar change by a swipe. Chosen words, a panel or a preview come first.
    val swipes = !wordsOpen && !state.isPreview && !showNavigationTip && !quoteShare.isOpen && (openPage != BookPage.SLIDE || !overlay.isOpen)
    if (closing != null) {
        SideEffect { closing.enabled = swipes && openPage == BookPage.SLIDE && pinched == null }
        DisposableEffect(closing) { onDispose { closing.leave() } }
    }
    PageTipHost(showNavigationTip, state.settings.leftHanded, dismissNavigationTip) {
        SwipeViews(openPage, { page, step -> if (swipes) page.next(step) else null }, goTo, stays = BookPage.SLIDE) { shownPage, isOpen -> when (shownPage) {
        BookPage.SLIDE -> WordsPanelHost(
            chosen = chosen,
            highlights = highlightUi,
            controller = highlightController,
            look = state.settings.theme,
            leftHanded = state.settings.leftHanded,
            actions = WordsActions(
                onNote = { words, mark, text ->
                    if (mark != null) openHighlightNote(mark, text) else if (words != null) writeOnWords(words) else writeOnPassage(text)
                },
                onLookup = { text, words -> openLookupForSelection(text, words) },
                onCopy = ::copyPlainText,
                onQuotePicture = { openQuote(it) },
                onSelectAll = chosen::chooseAll,
                onAddCategory = onAddCategory,
                onRenameCategory = onRenameCategory,
            ),
            onPanelHeight = { panelHeight = it },
        ) { Box(if (closing == null) Modifier else Modifier.dragToShut(closing)) { Scaffold(
            modifier = if (overlay.open in COVERS_PAGE || quoteShare.isOpen) Modifier.clearAndSetSemantics {} else Modifier,
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                pageTop(BookPage.SLIDE)
            },
            bottomBar = {
                Box(Modifier.fillMaxWidth().then(if (wordsOpen) Modifier.clearAndSetSemantics {} else Modifier)) {
                    if (state.isPreview) {
                        PreviewReturnPanel(
                            savedChapter = savedChapterName(state),
                            leftHanded = state.settings.leftHanded,
                            onReturn = onReturnToPlace,
                            onReadFromHere = onResumeHere,
                            modifier = Modifier.onSizeChanged { previewBarHeight = it.height },
                        )
                    } else {
                        wordBar(BookPage.SLIDE)
                    }
                }
            },
        ) { insets ->
            ReaderPassageMotionHost(
                state = page, overlayOpen = timerOverlayOpen,
                onPauseTimer = onPauseTimer, onResumeTimer = onResumeTimer,
                onPassageSettled = onPassageSettled,
                modifier = Modifier.padding(insets).fillMaxSize().clipToBounds().offset { IntOffset(0, -lift()) },
            ) {
                FocusedPassages(
                    state = page, bookSearchQuery = bookSearchQuery.takeIf { state.isPreview },
                    lift = lift,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    onScrollExposure = onScrollExposure,
                    onRoomAbove = { roomAbove.intValue = it },
                    onAttachNote = { selected ->
                        if (overlay.noteRequest == null) writeOnPassage(selected)
                    },
                    onAttachNoteSelection = { writeOnWords(it) },
                    onLookupSelection = { selected -> openLookupForSelection(selected, null) },
                    onLookupSelectionDetailed = { text, exact, _ -> openLookupForSelection(text, exact) },
                    highlights = effectiveHighlights,
                    animatedHighlightIds = highlightUi.recentlyAppliedIds,
                    inkAnimationToken = highlightUi.inkAnimationToken,
                    clearSelectionToken = highlightUi.clearSelectionToken + chosen.clearToken,
                    onSelectionTextChanged = { chosen.text = it; chosen.returning = null },
                    onSelectionRangeChanged = { chosen.exact = it },
                    onSelectionBoundsChanged = { chosen.bounds = it },
                    selectAllToken = chosen.allToken,
                    keepSelection = chosen.keep,
                    onSelectionSettled = { if (it || !chosen.keep) chosen.settled = it },
                    onHighlightTap = highlightController?.let { controller -> controller::tapMark },
                    chosenMark = highlightUi.chosenMark,
                    onLeaveMark = { highlightController?.leaveMark() },
                    startWith = chosen.returning,
                    modifier = Modifier.fillMaxSize(),
                    pictures = pictures,
                    onZoomPicture = { overlay.show(ReaderOverlay.PICTURE) },
                    onPinch = { pinched = it; haptics.slide() },
                    onPinchEnd = {
                        val size = pinched
                        if (size == null || size == state.settings.fontSize) pinched = null else onSettings(state.settings.copy(fontSize = size))
                    },
                )
            }
        }
            if (!wordsOpen && isOpen && highlightController != null) {
                val leftHanded = state.settings.leftHanded
                val previewHeight = if (state.isPreview) with(LocalDensity.current) { previewBarHeight.toDp() } else null
                MarkUndoBar(
                    banner = highlightUi.undoBanner,
                    leftHanded = leftHanded,
                    thumbLabelEdge = if (leftHanded) labelEdges.first else labelEdges.second,
                    previewHeight = previewHeight,
                    onUndo = highlightController::undo,
                    onGone = highlightController::dismissUndo,
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .then(if (previewHeight == null) Modifier.navigationBarsPadding() else Modifier),
                )
            }
        } }
        BookPage.CHAPTERS -> ChaptersScreen(
            state = state,
            bookmarks = bookmarks,
            sentenceAt = onReadSentence,
            onClose = overlay::close,
            onChapter = { overlay.close(); onChapter(it) },
            onBookmark = { overlay.close(); onJumpToBookmark(it) },
            onDeleteBookmark = onDeleteBookmark,
            onRestoreBookmark = onRestoreBookmark,
            onBackToPlace = { overlay.close(); if (state.isPreview) onReturnToPlace() },
            bookmarksFirst = bookmarksFirst,
            bar = { wordBar(BookPage.CHAPTERS) },
        )
        BookPage.NOTES -> PassageNotesPage(
            state = state,
            passageNotes = passageNotes,
            bookNotes = bookNotes,
            highlights = highlightUi,
            notes = pageNotes,
            actions = PassageNotesActions(
                onClose = overlay::close,
                onEdit = { overlay.write(it) },
                onPicture = { book, words ->
                    overlay.close()
                    openQuote(words, book.title, book.author)
                },
                onJournal = { source ->
                    overlay.close()
                    onComposeReflection?.invoke(source)
                },
                onInspect = highlightController?.let { controller -> { id: String -> overlay.close(); controller.chooseMark(id) } },
            ),
            top = { pageTop(BookPage.NOTES) },
            bar = { wordBar(BookPage.NOTES) },
        )
        BookPage.LOOKUP -> ReaderLookupHost(
            request = if (isOpen) overlay.lookup else ReaderLookup(startWord = currentStartWord), state = state, savedVocabularyKeys = savedVocabularyKeys,
            title = currentChapter?.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.reader_chapter_number, state.chapterIndex + 1),
            onLookupDetailed = onLookupDetailed,
            onReadDictionaryCredits = onReadDictionaryCredits, onRepairDictionary = onRepairDictionary,
            onSaveVocabulary = onSaveVocabulary, onSaveVocabularyConfirmed = onSaveVocabularyConfirmed,
            onSaveVocabularyAtWord = onSaveVocabularyAtWord, onSaveVocabularyConfirmedAtWord = onSaveVocabularyConfirmedAtWord,
            onOpenVocabulary = onOpenVocabulary, onOpenDictionarySettings = onOpenDictionarySettings,
            onAskAi = onAskAi, onDismiss = overlay::close, rises = isOpen,
        )
        } }
        if (overlay.open == ReaderOverlay.PICTURE) {
            val picture = state.current.picture
            if (picture == null) {
                // Android closed the app over a picture, and the book opened on a passage.
                LaunchedEffect(Unit) { overlay.close() }
            } else {
                PictureZoomScreen(picture, pictures.drawn[picture], state.bookFile, overlay::close)
            }
        }
        if (overlay.open == ReaderOverlay.SETTINGS) {
            ReadingSettingsScreen(
                initial = state.settings.toAppearanceStyle(),
                page = remember {
                    val next = state.next.takeIf { state.current.picture == null }
                    SettingsPage(state.textPage, next, state.timerHost?.placeInView(state.passageId))
                },
                onClose = overlay::close,
                onApply = { overlay.close(); onSettings(it.toReaderSettings()) },
                pageOf = onPageOf,
            )
        }
    }

    overlay.noteRequest?.let { request ->
        readerNoteEditor(request, overlay::close)
    }
    if (state.completionFeedback == CompletionFeedback.NotYet) StillInProgressDialog(state.bookTitle, onDismissCompletionFeedback)
    QuoteCardComposerOverlay(hostState = quoteShare)
}
