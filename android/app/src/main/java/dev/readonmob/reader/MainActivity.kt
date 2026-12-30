package dev.readonmob.reader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.readonmob.reader.backup.SettingsScreen
import dev.readonmob.reader.backup.rememberBackupSession
import dev.readonmob.reader.epub.EpubImportViewModel
import dev.readonmob.reader.library.BookDetailsDestination
import dev.readonmob.reader.library.BookMovingPanels
import dev.readonmob.reader.library.LibraryScreen
import dev.readonmob.reader.library.LibraryUiState
import dev.readonmob.reader.library.LibraryViewModel
import dev.readonmob.reader.library.MoveBookOnShelf
import dev.readonmob.reader.library.ShelfPanel
import dev.readonmob.reader.library.bottomBarColor
import dev.readonmob.reader.library.rememberBookMoving
import dev.readonmob.reader.library.rememberShelfDialogs
import dev.readonmob.reader.lookup.AskAiApps
import dev.readonmob.reader.lookup.AskAiQuestionDialog
import dev.readonmob.reader.lookup.SearchDictionaryLookupOverlay
import dev.readonmob.reader.lookup.rememberAiTargets
import dev.readonmob.reader.lookup.rememberAskAiQuestion
import dev.readonmob.reader.lookup.rememberDictionarySettingsState
import dev.readonmob.reader.notes.AnnotationsViewModel
import dev.readonmob.reader.notes.BookArt
import dev.readonmob.reader.notes.ChooseJournalPanel
import dev.readonmob.reader.notes.JournalOverlays
import dev.readonmob.reader.notes.JournalScreen
import dev.readonmob.reader.notes.JournalViewModel
import dev.readonmob.reader.notes.NotesDestination
import dev.readonmob.reader.notes.NotesPanels
import dev.readonmob.reader.notes.NotesViewModel
import dev.readonmob.reader.notes.SearchDestination
import dev.readonmob.reader.notes.SearchExits
import dev.readonmob.reader.notes.SearchViewModel
import dev.readonmob.reader.profile.ProfileDestination
import dev.readonmob.reader.profile.ProfileViewModel
import dev.readonmob.reader.text.TextReaderState
import dev.readonmob.reader.text.TextReaderViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_ReadOnMob)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val readerApp = application as ReaderApplication
        val vmProvider = ViewModelProvider(this)
        val importer = vmProvider[EpubImportViewModel::class.java]
        val library = vmProvider[LibraryViewModel::class.java]
        val annotations = vmProvider[AnnotationsViewModel::class.java]
        // Made when Notes or Search first opens, so they take no time from the start of the app.
        val notes by lazy { vmProvider[NotesViewModel::class.java] }
        val search by lazy { vmProvider[SearchViewModel::class.java] }
        val diary = vmProvider[JournalViewModel::class.java]
        val profile = vmProvider[ProfileViewModel::class.java]
        val textReader = vmProvider[TextReaderViewModel::class.java]
        val dictionary = readerApp.offlineDictionary
        val askAi = readerApp.askAiHandoff

        setContent {
            val libraryState by library.libraryState.collectAsStateWithLifecycle()
            val expandedBookId by library.expandedBookId.collectAsStateWithLifecycle()
            val expandedSnippet by library.expandedSnippet.collectAsStateWithLifecycle()
            val chapterPlace by library.chapterPlace.collectAsStateWithLifecycle()
            val detailsState by library.bookDetails.collectAsStateWithLifecycle()
            val notesState by annotations.notesState.collectAsStateWithLifecycle()
            val journalState by annotations.journalState.collectAsStateWithLifecycle()
            val profileState by profile.profileState.collectAsStateWithLifecycle()
            val importState by importer.state.collectAsStateWithLifecycle()
            val textState by textReader.state.collectAsStateWithLifecycle()
            val appearance by readerApp.appearance.collectAsStateWithLifecycle()
            val darkTheme = appearance.dark

            var navState by rememberSaveable(stateSaver = NavigationStateSaver) { mutableStateOf(NavigationState()) }
            var openingBook by rememberSaveable(stateSaver = OpeningBookCoverSaver) { mutableStateOf<OpeningBookCover?>(null) }
            var openRequestToken by rememberSaveable { mutableIntStateOf(0) }
            var settledOpenToken by rememberSaveable { mutableIntStateOf(0) }
            // A book that the reader left for another tab without closing it. Books opens it again.
            var leftOpen by rememberSaveable { mutableStateOf<String?>(null) }
            var openDispatchPending by remember { mutableStateOf(false) }
            val libraryGridView by readerApp.libraryGridView.collectAsStateWithLifecycle()
            var showSettings by rememberSaveable { mutableStateOf(false) }
            val dictSettings = rememberDictionarySettingsState(this@MainActivity, readerApp.dictionarySettings, showSettings)
            var searchLookupQuery by rememberSaveable { mutableStateOf<String?>(null) }
            val aiQuestion = rememberAskAiQuestion(askAi)
            val backupSession = rememberBackupSession(this@MainActivity, readerApp.backupSession)

            val bookCover = rememberClosingCover(sideways = true)

            fun launchAskAi(selectedText: String, saveReaderPosition: Boolean) {
                if (saveReaderPosition) textReader.savePositionNow()
                aiQuestion.ask(selectedText)
            }

            val savedAiTarget = aiQuestion.savedTarget
            val askAiApps = remember(aiQuestion, savedAiTarget) { AskAiApps(savedAiTarget, askAi::availableTargets, aiQuestion::save) }
            fun targetStillAvailableForTopReturn(): Boolean {
                val top = navState.returnStack.lastOrNull() ?: return true
                if (top.origin != AppDestination.SEARCH) return true
                return when (top.selectedResultKind) {
                    SearchResultKind.NOTE -> {
                        val id = top.selectedResultId?.removePrefix("note:")
                        id == null || !notesState.isLoaded || notesState.notes.any { it.note.id == id }
                    }
                    SearchResultKind.JOURNAL -> {
                        val id = top.selectedResultId?.removePrefix("journal:")
                        id == null || !journalState.isLoaded ||
                            journalState.sections.any { group -> group.entries.any { it.entry.id == id } }
                    }
                    SearchResultKind.BOOK -> textState != TextReaderState.Unavailable
                    null -> true
                }
            }

            fun applyBackResult(result: BackNavigationResult) {
                navState = result.state
                val restoredQuery = result.restoreSearchQuery
                if (restoredQuery != null) {
                    if (search.query.value != restoredQuery) search.type(restoredQuery) else if (result.shouldRefreshSearch) search.refresh()
                }
            }

            fun beginBookOpen(
                bookId: String,
                fallbackTitle: String? = null,
                fallbackAuthor: String? = null,
                updateNav: () -> Unit,
                openAction: () -> Unit,
            ) {
                if (!BookOpenTransitionRules.canBeginOpen(textReader.state.value, openDispatchPending)) return
                openDispatchPending = true
                leftOpen = null
                openingBook = resolveOpeningBookCover(bookId, libraryState, detailsState, fallbackTitle, fallbackAuthor)
                openRequestToken += 1
                bookCover.openOver(bookId)
                updateNav()
                openAction()
            }

            fun closeReaderAndReturn() {
                val currentReaderState = textReader.state.value
                if (currentReaderState is TextReaderState.Closed) return
                val available = currentReaderState != TextReaderState.Unavailable && targetStillAvailableForTopReturn()
                openDispatchPending = false
                openingBook = null
                settledOpenToken = openRequestToken
                textReader.close()
                applyBackResult(navState.returnFromReader(targetStillAvailable = available))
            }

            fun openLeftBook() {
                val id = leftOpen ?: return
                if (navState.destination != AppDestination.LIBRARY || detailsState != null) return
                beginBookOpen(id, updateNav = { navState = navState.openSourceFromCurrentDestination() }) { textReader.open(id) }
            }

            fun handleReturnBack() {
                applyBackResult(navState.navigateBack(targetStillAvailable = targetStillAvailableForTopReturn()))
            }

            LaunchedEffect(textState) {
                if (textState !is TextReaderState.Closed) {
                    openDispatchPending = false
                }
                (textState as? TextReaderState.Ready)?.let { library.bookOpened(it.bookId) }
            }

            LaunchedEffect(showSettings) {
                if (showSettings) aiQuestion.readSaved()
            }

            ReaderSystemBars(appearance.theme)
            val profilePages = dev.readonmob.reader.profile.rememberProfilePages()
            fun openSavedWords() {
                navState = navState.selectTab(AppDestination.PROFILE)
                profilePages.show(dev.readonmob.reader.profile.ProfilePages.WORDS)
            }
            val keptPages = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
            val detailsKey = detailsState?.let { "details-${it.item.book.id}" }
            var keptDetailsKey by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(detailsKey) {
                val previous = keptDetailsKey
                if (previous != null && previous != detailsKey) keptPages.removeState(previous)
                keptDetailsKey = detailsKey
            }
            dev.readonmob.reader.profile.ProgressClock(profile)
            val coverLooks = remember(libraryState) { libraryState.coverLooks() }
            val coverRatios = (libraryState as? LibraryUiState.Ready)?.coverRatios.orEmpty()
            val besideBooks = navState.destination == AppDestination.NOTES || navState.destination == AppDestination.SEARCH
            val bookArt = remember(coverRatios) { BookArt(readerApp.epubImporter::coverFile, coverRatios) }
            // A saved place changes the lists of Library and Profile. With these, the open page has nothing new and stays as it is.
            val closeReader by rememberUpdatedState(::closeReaderAndReturn)
            val showSavedWords by rememberUpdatedState(::openSavedWords)
            val askAiFromPage by rememberUpdatedState { words: String -> launchAskAi(words, saveReaderPosition = true) }
            val savedWordKeys = remember(profileState.savedVocabularyKeys) { profileState.savedVocabularyKeys }
            ReaderAppTheme(readerColorScheme(appearance.theme), coverLooks, appearance.leftHanded) {
                JournalOverlays(diary, journalState, notesState, notes, bookArt) {}
                BookOpenTransitionHost(
                    textState = textState,
                    openingBook = openingBook,
                    openRequestToken = openRequestToken,
                    settledOpenToken = settledOpenToken,
                    onOpenSettled = { settledOpenToken = it },
                    coverFileFor = readerApp.epubImporter::coverFile,
                    onCloseReader = ::closeReaderAndReturn,
                    onPauseTimer = textReader::pauseTimer,
                    onResumeTimer = textReader::resumeTimer,
                    closing = bookCover,
                    onReplaceBook = { file ->
                        closeReaderAndReturn()
                        library.closeDetails()
                        navState = navState.selectTab(AppDestination.LIBRARY)
                        importer.importBook(file)
                    },
                    closedContent = {
                        val details = detailsState
                        if (showSettings) {
                            SettingsScreen(
                                dictionaryPacks = dictSettings.packs,
                                savedAiTarget = savedAiTarget,
                                availableAiTargets = rememberAiTargets(askAi),
                                backupStatus = backupSession.message,
                                onDismissBackupMessage = backupSession::dismissMessage,
                                pendingPreview = backupSession.pendingPreview,
                                busy = backupSession.busy,
                                onBack = { backupSession.discardPreview(); showSettings = false; openLeftBook() },
                                appearance = appearance,
                                onApplyAppearance = readerApp::applyAppearance,
                                onImportDictionary = dictSettings::prepareImport,
                                dictionaryImporting = dictSettings.importing,
                                dictionaryStatus = dictSettings.statusMessage,
                                onCancelDictionaryImport = dictSettings::cancelImport,
                                onRemoveDictionaryPack = dictSettings::requestRemovePack,
                                onReadDictionaryCredits = dictionary::readEditionCredits,
                                onRepairBuiltInDictionary = dictSettings::repairBuiltIn,
                                pendingDictionaryImportPreview = dictSettings.pendingImportPreview,
                                onConfirmDictionaryImport = dictSettings::confirmPendingImport,
                                onDismissDictionaryImportPreview = dictSettings::dismissImportPreview,
                                pendingDictionaryRemovePack = dictSettings.pendingRemovePack,
                                onConfirmDictionaryRemove = dictSettings::confirmPendingRemove,
                                onDismissDictionaryRemove = dictSettings::dismissRemoveConfirm,
                                onSaveAiTarget = aiQuestion::save,
                                onClearAiTarget = aiQuestion::forgetSaved,
                                onExportBackup = backupSession::export,
                                onSelectRestoreFile = backupSession::selectRestoreFile,
                                onConfirmRestore = backupSession::confirmRestore,
                                onCancelRestore = backupSession::discardPreview,
                                onSelectTab = { target ->
                                    backupSession.discardPreview()
                                    showSettings = false
                                    library.closeDetails()
                                    val outcome = selectAppTab(navState, target)
                                    if (outcome.shouldCollapseLibraryPreview) library.collapseExpandedBook()
                                    if (outcome.stateChanged) navState = outcome.nextState
                                    openLeftBook()
                                },
                                backupLibraryStats = backupSession.stats,
                                backupStatusIsError = backupSession.statusIsError,
                                restoreComparison = backupSession.pendingComparison,
                                onOpenBackupRoute = backupSession::refreshStats,
                            )
                        } else if (details != null) {
                            keptPages.SaveableStateProvider("details-${details.item.book.id}") {
                                BookDetailsDestination(
                                    details, library, readerApp.epubImporter,
                                    onOpen = { id -> beginBookOpen(id, updateNav = { navState = navState.openSourceFromCurrentDestination() }) { textReader.open(id) } },
                                    onOpenWord = { id, word ->
                                        beginBookOpen(id, updateNav = { navState = navState.openSourceFromCurrentDestination() }) { textReader.openAtWord(id, word) }
                                    },
                                    onReread = { id -> beginBookOpen(id, updateNav = { navState = navState.openSourceFromCurrentDestination() }) { textReader.startReread(id) } },
                                )
                            }
                        } else {
                            val navTabs = remember { AppDestination.entries.map { it.navTab() } }
                            val selectTab = { target: AppDestination ->
                                val outcome = selectAppTab(navState, target)
                                if (outcome.shouldCollapseLibraryPreview) library.collapseExpandedBook()
                                if (outcome.stateChanged) navState = outcome.nextState
                                openLeftBook()
                            }
                            val returnToSearchLabel = if (navState.activeReturnOrigin == AppDestination.SEARCH) getString(R.string.nav_search) else null
                            val moving = rememberBookMoving(library.mover)
                            val shelfDialogs = rememberShelfDialogs()
                            Scaffold(
                                modifier = if (searchLookupQuery != null || diary.sending != null || shelfDialogs.panel != null || (besideBooks && notes.covered)) Modifier.clearAndSetSemantics {} else Modifier,
                                containerColor = MaterialTheme.colorScheme.background,
                                bottomBar = {
                                    if (navState.destination != AppDestination.PROFILE || !profilePages.coversTheBar) ReaderBottomNav(
                                        tabs = navTabs,
                                        selected = navState.destination,
                                        onSelect = selectTab,
                                        background = bottomBarColor(navState.destination, importState),
                                    )
                                },
                            ) { padding ->
                                AppDestinationTransition(
                                    targetState = navState.destination,
                                    // A page that stands on Profile is left by Back or by the bar.
                                    beside = { tab, step -> tab.beside(step).takeIf { tab != AppDestination.PROFILE || profilePages.top == null } },
                                    onSwipe = selectTab,
                                ) { destination, isActive ->
                                    when (destination) {
                                        AppDestination.LIBRARY -> keptPages.SaveableStateProvider("books") { LibraryScreen(
                                            state = libraryState, importState = importState,
                                            coverFile = readerApp.epubImporter::coverFile,
                                            onImport = { if (isActive) importer.importBook(it) },
                                            onCancelImport = { if (isActive) importer.cancel() },
                                            onDismissImport = { if (isActive) importer.dismiss() },
                                            onOpenBook = { bookId ->
                                                if (isActive) beginBookOpen(bookId, updateNav = { navState = navState.openSourceFromCurrentDestination() }) { textReader.open(bookId) }
                                            },
                                            onOpenDetails = { if (isActive) library.openDetails(it) },
                                            onRereadBook = { bookId ->
                                                if (isActive) beginBookOpen(bookId, updateNav = { navState = navState.openSourceFromCurrentDestination() }) { textReader.startReread(bookId) }
                                            },
                                            onCreateShelf = library::createShelf, onRenameShelf = library::renameShelf,
                                            onDeleteShelf = library::deleteShelf, onMoveShelf = library::moveShelf,
                                            onSetBookShelves = library::setBookShelves,
                                            onMoveBookOnShelf = library::moveBookOnShelf, outerPadding = padding,
                                            expandedBookId = expandedBookId, expandedSnippet = expandedSnippet,
                                            onToggleExpandBook = { if (isActive) library.toggleExpandedBook(it) },
                                            gridView = libraryGridView,
                                            onGridViewChange = { if (isActive) readerApp.setLibraryGridView(it) },
                                            chapterPlace = chapterPlace, onPlaceShelf = library::placeShelf, moving = moving, shelfDialogs = shelfDialogs,
                                            moveBook = { shelf, book, leave -> MoveBookOnShelf(library, shelf, book, readerApp.epubImporter::coverFile, leave) },
                                        ) }
                                        AppDestination.NOTES -> NotesDestination(
                                            notes = notes, art = bookArt, contentPadding = padding, navigation = navState, active = isActive,
                                            onOpenPassage = { bookId, word ->
                                                if (isActive) beginBookOpen(bookId, updateNav = { navState = navState.openSourceFromCurrentDestination() }) { textReader.openAtWord(bookId, word) }
                                            },
                                            onFilterChange = { if (isActive) navState = navState.updateNotesFilters(it) },
                                            onAnchorChange = { if (isActive) navState = navState.updateNotesAnchor(it) },
                                            onDismissFocus = { if (isActive) navState = navState.dismissFocusedItem() },
                                            returnBackLabel = if (isActive) returnToSearchLabel else null,
                                            onReturnBack = if (isActive && returnToSearchLabel != null) ({ handleReturnBack() }) else null,
                                        )
                                        AppDestination.JOURNAL -> JournalScreen(
                                            state = journalState, contentPadding = padding,
                                            diary = diary,
                                            onOpenSource = { bookId, word ->
                                                if (isActive) beginBookOpen(bookId, updateNav = { navState = navState.openSourceFromCurrentDestination() }) { textReader.openAtWord(bookId, word) }
                                            },
                                            coverFile = readerApp.epubImporter::coverFile,
                                            indexDirectory = readerApp.epubImporter::indexDirectory,
                                            listAnchor = navState.journalAnchor,
                                            onListAnchorChange = { if (isActive) navState = navState.updateJournalAnchor(it) },
                                            focusedEntryId = navState.focusedJournalEntryId,
                                            focusToken = navState.focusToken,
                                            onDismissFocus = { if (isActive) navState = navState.dismissFocusedItem() },
                                            returnBackLabel = if (isActive) returnToSearchLabel else null,
                                            onReturnBack = if (isActive && returnToSearchLabel != null) ({ handleReturnBack() }) else null,
                                        )
                                        AppDestination.SEARCH -> {
                                            fun openWord(id: String, kind: SearchResultKind, bookId: String, title: String, word: Int) {
                                                if (isActive) beginBookOpen(bookId, fallbackTitle = title, updateNav = { navState = navState.openBookFromSearch(id, search.query.value, kind) }) { textReader.openAtWord(bookId, word) }
                                            }
                                            SearchDestination(
                                                search = search, notes = notes, art = bookArt, contentPadding = padding, navigation = navState, active = isActive,
                                                exits = SearchExits(
                                                    passage = { id, bookId, title, word -> openWord(id, SearchResultKind.BOOK, bookId, title, word) },
                                                    note = { id, bookId, title, word -> openWord(id, SearchResultKind.NOTE, bookId, title, word) },
                                                    page = { id, entryId -> if (isActive) navState = navState.openJournalFromSearch(id, entryId, search.query.value) },
                                                    define = { if (isActive) searchLookupQuery = it },
                                                ),
                                                onType = { navState = navState.onSearchQueryEdited() },
                                                onAnchorChange = { if (isActive) navState = navState.updateSearchAnchor(it) },
                                                onDismissMissing = { navState = navState.dismissMissingSearchResult() },
                                            )
                                        }
                                        AppDestination.PROFILE -> keptPages.SaveableStateProvider("profile") {
                                            ProfileDestination(
                                                profile = profile, state = profileState, contentPadding = padding, active = isActive,
                                                pages = profilePages,
                                                onLibrary = { navState = navState.selectTab(AppDestination.LIBRARY) },
                                                onOpenSettings = { showSettings = true },
                                                books = dev.readonmob.reader.profile.ProfileBooks(
                                                    onOpen = { id -> if (isActive) beginBookOpen(id, updateNav = { navState = navState.openSourceFromCurrentDestination() }) { textReader.open(id) } },
                                                    onReread = { id -> if (isActive) beginBookOpen(id, updateNav = { navState = navState.openSourceFromCurrentDestination() }) { textReader.startReread(id) } },
                                                    onAbout = { if (isActive) library.openDetails(it) },
                                                ),
                                                onOpenPassage = { bookId, word ->
                                                    beginBookOpen(bookId, updateNav = { navState = navState.openSourceFromCurrentDestination() }) { textReader.openAtWord(bookId, word) }
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                            if (navState.destination == AppDestination.LIBRARY) {
                                BookMovingPanels(moving, readerApp.epubImporter::coverFile)
                                ShelfPanel(shelfDialogs, libraryState as? LibraryUiState.Ready, readerApp.epubImporter::coverFile, library::moveShelf)
                            }
                            if (besideBooks) {
                                NotesPanels(
                                    notes, annotations, diary, bookArt, darkTheme, readerApp.bookCategoryStore,
                                    onFilter = { navState = navState.updateNotesFilters(it) },
                                    onShowInNotes = { note ->
                                        navState = navState.openNoteFromSearch("note:${note.id}", note.id, search.query.value, notes.shows(note.id, navState.notesFilters))
                                    },
                                    onOpenPage = { result ->
                                        val bookId = result.page.entry.bookId
                                        val word = result.page.entry.startWord
                                        if (bookId != null && word != null) {
                                            beginBookOpen(bookId, updateNav = { navState = navState.openBookFromSearch(result.id, search.query.value, SearchResultKind.JOURNAL) }) { textReader.openAtWord(bookId, word) }
                                        }
                                    },
                                    search = search,
                                )
                            }
                        }
                    },
                    readyContent = { current, gatedPauseTimer, gatedResumeTimer ->
                        ReaderDestination(
                            current = current, readerApp = readerApp, textReader = textReader,
                            bookSearchQuery = navState.returnStack.lastOrNull()
                                ?.takeIf { it.selectedResultKind == SearchResultKind.BOOK }?.searchQuery,
                            library = library, annotations = annotations,
                            diary = diary,
                            notesState = notesState, journalState = journalState, profile = profile,
                            savedVocabularyKeys = savedWordKeys,
                            onClose = { closeReader() },
                            onPauseTimer = gatedPauseTimer, onResumeTimer = gatedResumeTimer,
                            onOpenVocabulary = {
                                closeReader()
                                leftOpen = current.bookId
                                // A book opened from its page would show that page again, over Saved words.
                                library.closeDetails()
                                showSavedWords()
                            },
                            onOpenDictionarySettings = {
                                closeReader()
                                leftOpen = current.bookId
                                showSettings = true
                            },
                            onAskAi = { askAiFromPage(it) }, askAiApps = askAiApps,
                            externalOverlayOpen = diary.editor != null || diary.sending != null || diary.dressing != null || aiQuestion.text != null,
                        )
                    },
                )
                // After the pages, because what comes later lies on top.
                ChooseJournalPanel(diary, journalState.sections)
                SearchDictionaryLookupOverlay(
                    query = searchLookupQuery,
                    dictionary = dictionary,
                    savedVocabularyKeys = profileState.savedVocabularyKeys,
                    onSaveVocabulary = { word, lang, ipa, def -> profile.saveVocabulary(word, lang, ipa, def, null, null) },
                    onSaveVocabularyConfirmed = { word, lang, ipa, def -> profile.saveVocabularyConfirmed(word, lang, ipa, def, null, null) },
                    onOpenVocabulary = ::openSavedWords,
                    onManageDictionaries = { showSettings = true },
                    onAskAi = { launchAskAi(it, saveReaderPosition = false) }, askAiApps = askAiApps, leftHanded = appearance.leftHanded,
                    onDismiss = { searchLookupQuery = null },
                )
                AskAiQuestionDialog(aiQuestion)
            }
        }
    }
}
