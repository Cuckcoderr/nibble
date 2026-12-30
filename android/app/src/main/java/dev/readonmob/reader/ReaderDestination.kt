package dev.readonmob.reader

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.readonmob.reader.appearance.ReadingFonts
import dev.readonmob.reader.data.BookCategoryStore
import dev.readonmob.reader.library.LibraryViewModel
import dev.readonmob.reader.library.PlaceFinishedBook
import dev.readonmob.reader.lookup.AskAiApps
import dev.readonmob.reader.lookup.LocalAskAi
import dev.readonmob.reader.notes.AnnotationsViewModel
import dev.readonmob.reader.notes.JournalUiState
import dev.readonmob.reader.notes.KeptWords
import dev.readonmob.reader.notes.NoteStore
import dev.readonmob.reader.notes.NotesUiState
import dev.readonmob.reader.notes.NotesViewModel
import dev.readonmob.reader.notes.ReaderNoteEditor
import dev.readonmob.reader.notes.ReaderNoteRequest
import dev.readonmob.reader.profile.ProfileViewModel
import dev.readonmob.reader.profile.VocabularySaveKey
import dev.readonmob.reader.text.CompletionFeedback
import dev.readonmob.reader.text.NotePassage
import dev.readonmob.reader.text.OpenBookMarks
import dev.readonmob.reader.text.ReaderHighlightController
import dev.readonmob.reader.text.SavedPlaceResolver
import dev.readonmob.reader.text.TextBookIndex
import dev.readonmob.reader.text.TextReaderScreen
import dev.readonmob.reader.text.TextReaderState
import dev.readonmob.reader.text.TextReaderViewModel
import dev.readonmob.reader.text.bookmarkSentence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ReaderDestination(
    current: TextReaderState.Ready,
    bookSearchQuery: String?,
    readerApp: ReaderApplication,
    textReader: TextReaderViewModel,
    library: LibraryViewModel,
    annotations: AnnotationsViewModel,
    diary: dev.readonmob.reader.notes.JournalViewModel,
    notesState: NotesUiState,
    journalState: JournalUiState,
    profile: ProfileViewModel,
    savedVocabularyKeys: Set<VocabularySaveKey>,
    onClose: () -> Unit,
    onPauseTimer: () -> Unit,
    onResumeTimer: () -> Unit,
    onOpenVocabulary: () -> Unit,
    onOpenDictionarySettings: () -> Unit,
    onAskAi: (String) -> Unit,
    askAiApps: AskAiApps,
    externalOverlayOpen: Boolean = false,
) {
    val dao = readerApp.database.readerDao()
    val dictionary = readerApp.offlineDictionary
    val bookmarks by remember(current.bookId) { dao.observeBookmarks(current.bookId) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val latestChapters by rememberUpdatedState(current.chapters)
    val activity = LocalActivity.current as ComponentActivity
    val marks = remember(activity) { ViewModelProvider(activity)[OpenBookMarks::class.java] }
    val highlightController = remember(current.bookId) { marks.of(current.bookId) }
    // Its own, so a panel or an Undo of the open book never shows up in the Notes tab. Made when Passage notes first opens.
    val pageNotes = remember(activity) { lazy { ViewModelProvider(activity)["page-notes", NotesViewModel::class.java] } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { textReader.keepPlaceInView() }
    DisposableEffect(highlightController) {
        onDispose {
            if (activity.isChangingConfigurations) {
                highlightController.keepForTurn()
            } else {
                marks.letGo(highlightController)
                if (pageNotes.isInitialized()) pageNotes.value.run { panel = null; asked = null; dismissNotice() }
            }
        }
    }

    val slideStart = current.current.startWord
    val passageNotes = notesState.notes.filter {
        it.note.bookId == current.bookId && current.current.containsNote(it.note.startWord, it.note.endWordExclusive)
    }
    val bookmarkLabel = current.current.paragraphs.firstOrNull()?.text?.take(48)
        ?: current.chapters.firstOrNull { it.index == current.chapterIndex }?.title

    CompositionLocalProvider(
        LocalAskAi provides askAiApps,
        LocalBookFamily provides ReadingFonts.fontFamily(current.settings.font),
    ) {
        TextReaderScreen(
            state = current, onClose = onClose, onPrevious = textReader::previous,
            bookSearchQuery = bookSearchQuery,
            onNext = textReader::next, onChapter = textReader::openChapter,
            onSettings = textReader::applySettings, onPageOf = textReader::pageOf, onResumeHere = textReader::resumeHere,
            onReturnToPlace = textReader::returnToSavedPlace,
            onDismissCompletionFeedback = textReader::dismissCompletionFeedback,
            onPauseTimer = onPauseTimer, onResumeTimer = onResumeTimer,
            onScrollExposure = textReader::onScrollExposure, bookmarks = bookmarks,
            passageNotes = passageNotes,
            onToggleBookmark = { slideStart?.let { annotations.toggleBookmark(current.bookId, it, current.current.endWordExclusive, bookmarkLabel) } },
            onJumpToBookmark = textReader::jumpToWord, onDeleteBookmark = annotations::deleteBookmark,
            onRestoreBookmark = annotations::restoreBookmark,
            onReadSentence = { word ->
                withContext(Dispatchers.IO) {
                    runCatching { bookmarkSentence(TextBookIndex(readerApp.epubImporter.indexDirectory(current.bookId)), latestChapters, word) }.getOrNull()
                }
            },
            bookNotes = { notesState.notes }, pageNotes = { pageNotes.value },
            onComposeReflection = diary::send,
            onLookupDetailed = dictionary::lookupDetailed,
            onReadDictionaryCredits = dictionary::readEditionCredits,
            onRepairDictionary = dictionary::repairBuiltInEdition,
            savedVocabularyKeys = savedVocabularyKeys,
            onOpenVocabulary = onOpenVocabulary,
            onOpenDictionarySettings = onOpenDictionarySettings,
            onSaveVocabulary = { word, lang, ipa, def ->
                profile.saveVocabulary(word, lang, ipa, def, current.bookId, slideStart)
            },
            onSaveVocabularyAtWord = { word, lang, ipa, def, startWord ->
                profile.saveVocabulary(word, lang, ipa, def, current.bookId, startWord)
            },
            onSaveVocabularyConfirmed = { word, lang, ipa, def ->
                profile.saveVocabularyConfirmed(word, lang, ipa, def, current.bookId, slideStart)
            },
            onSaveVocabularyConfirmedAtWord = { word, lang, ipa, def, startWord ->
                profile.saveVocabularyConfirmed(word, lang, ipa, def, current.bookId, startWord)
            },
            onAskAi = onAskAi,
            readerNoteEditor = { request, dismiss ->
                PageNoteEditor(request, current, annotations, highlightController, readerApp.bookCategoryStore, dismiss)
            },
            bookCoverFile = readerApp.epubImporter.coverFile(current.bookId),
            highlightController = highlightController,
            onAddCategory = { readerApp.bookCategoryStore.add(current.bookId, it) },
            onRenameCategory = { id, name -> readerApp.bookCategoryStore.rename(current.bookId, id, name) },
            externalOverlayOpen = externalOverlayOpen,
        )
        if (current.completionFeedback is CompletionFeedback.Celebrated) {
            PlaceFinishedBook(library, current.bookId, readerApp.epubImporter::coverFile, onLeave = textReader::dismissCompletionFeedback)
        }
    }
}

/** The note panel over the open page. */
@Composable
private fun PageNoteEditor(
    request: ReaderNoteRequest,
    current: TextReaderState.Ready,
    annotations: AnnotationsViewModel,
    highlights: ReaderHighlightController,
    categories: BookCategoryStore,
    onDismiss: () -> Unit,
) {
    val marks by highlights.state.collectAsStateWithLifecycle()
    // A note that comes back after Android closed the app may belong to words in another chapter than the page.
    val chapter = SavedPlaceResolver.chapterForWord(current.chapters, request.startWord)
    val index = chapter?.index ?: current.chapterIndex
    ReaderNoteEditor(
        request = request,
        annotations = annotations,
        store = remember(highlights, current.chapters) { NoteStore(annotations, categories, highlights, current.chapters) },
        categories = marks.categories,
        title = chapter?.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.reader_chapter_number, index + 1),
        dark = current.settings.theme.isDark,
        leftHanded = current.settings.leftHanded,
        onDismiss = onDismiss,
    ) { color, modifier ->
        if (index == current.chapterIndex) NotePassage(current.current, request, color, marks.highlights, current.settings, modifier)
        else KeptWords(request.initialExcerpt, color, current.settings.theme.isDark, modifier)
    }
}
