package dev.readonmob.reader.notes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.readonmob.reader.BookCoverRequest
import dev.readonmob.reader.ClosingCover
import dev.readonmob.reader.CoverLook
import dev.readonmob.reader.ListScrollAnchor
import dev.readonmob.reader.LocalClosingCover
import dev.readonmob.reader.PrepareCover
import dev.readonmob.reader.R
import dev.readonmob.reader.GLASS_SIZE
import dev.readonmob.reader.GLASS_ON_BAR
import dev.readonmob.reader.ReturnOriginBar
import dev.readonmob.reader.StatusNoticeBanner
import dev.readonmob.reader.blockInteractionAndSemantics
import dev.readonmob.reader.data.JournalLooks
import dev.readonmob.reader.data.WritingDraftPayload
import dev.readonmob.reader.dragDownToClose
import dev.readonmob.reader.rememberAnchoredLazyListState
import dev.readonmob.reader.rememberClosingCover
import dev.readonmob.reader.rememberPanelDrag
import dev.readonmob.reader.text.besideSideBars
import java.io.File
import kotlinx.coroutines.delay

@Composable
internal fun JournalScreen(
    state: JournalUiState,
    contentPadding: PaddingValues,
    diary: JournalViewModel,
    onDeleteEntry: (String) -> Unit = diary::deleteEntry,
    onOpenSource: (String, Int) -> Unit,
    @Suppress("UNUSED_PARAMETER") coverFile: (String) -> File = { File("") },
    @Suppress("UNUSED_PARAMETER") indexDirectory: (String) -> File = { File("") },
    listAnchor: ListScrollAnchor = ListScrollAnchor(),
    onListAnchorChange: (ListScrollAnchor) -> Unit = {},
    focusedEntryId: String? = null,
    focusToken: Int = 0,
    onDismissFocus: () -> Unit = {},
    returnBackLabel: String? = null,
    onReturnBack: (() -> Unit)? = null,
) {
    if (!state.isLoaded || !diary.coverLoaded) {
        val showSpinner by produceState(false) {
            delay(500)
            value = true
        }
        if (showSpinner) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val drafts by diary.drafts.collectAsStateWithLifecycle()
    val location = diary.location
    val focused = focusedEntryId?.let { id ->
        state.sections.find { group -> group.entries.any { it.entry.id == id } }
    }
    val missing = focusedEntryId != null && focused == null && diary.deletedFocus != (focusedEntryId to focusToken)

    LaunchedEffect(focusedEntryId, focusToken, missing) {
        if (focusedEntryId != null && (diary.lastFocus != (focusedEntryId to focusToken) || missing)) {
            diary.lastFocus = focusedEntryId to focusToken
            diary.navigate(
                if (focused != null) JournalLocation(focused.section.id, focusedEntryId, open = true)
                else JournalLocation(section = null, entry = null, open = false),
            )
        }
    }

    val books = remember(state.sections, diary.bookLooks) {
        buildJournalBookCards(state.sections, diary.bookLooks)
    }
    val draftCards = remember(drafts, books) {
        drafts.mapNotNull { record ->
            val payload = record.payload as? WritingDraftPayload.JournalDraft ?: return@mapNotNull null
            val name = books.firstOrNull { it.sectionId == payload.sectionId }?.name.orEmpty()
            JournalDraftCard(
                id = record.id,
                sectionId = payload.sectionId,
                sectionName = name,
                preview = payload.reflection.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty(),
                updatedAtMillis = record.updatedAtMillis,
            )
        }
    }
    val defaultSectionTitle = stringResource(R.string.journal_title)
    val displayDrafts = remember(draftCards, defaultSectionTitle) {
        draftCards.map { if (it.sectionName.isBlank()) it.copy(sectionName = defaultSectionTitle) else it }
    }

    val deleteDraft = { draft: JournalDraftCard -> drafts.firstOrNull { it.id == draft.id }?.let(diary::deleteDraft); Unit }

    // The entry that Search opened is gone then, but not missing.
    val deleteEntry = { id: String ->
        if (id == focusedEntryId) diary.deletedFocus = id to focusToken
        onDeleteEntry(id)
    }

    val openBook = books.firstOrNull { it.sectionId == location.section }
    val openEntryIndex = openBook?.entries?.indexOfFirst { it.id == location.entry } ?: -1
    val readingEntry = openBook != null && location.entry != null && openEntryIndex >= 0
    val closing = rememberClosingCover()
    val journalPage = { sectionId: String -> diary.navigate(JournalLocation(section = sectionId, entry = null, open = true)) }
    // An entry goes down with the finger. The page of its journal stands behind it from the moment it moves.
    val entryDrag = key(readingEntry) { rememberPanelDrag(onClose = { openBook?.let { journalPage(it.sectionId) } }, leaves = true, isOpen = { diary.location.entry != null }) }
    val entryMoves by remember(entryDrag) { derivedStateOf { entryDrag.offset() > 0f } }

    Column(Modifier.fillMaxSize()) {
        if (!readingEntry && onReturnBack != null && returnBackLabel != null) {
            ReturnOriginBar(
                backLabel = returnBackLabel,
                onBack = onReturnBack,
                modifier = Modifier.besideSideBars().padding(start = 24.dp, end = 24.dp, top = contentPadding.calculateTopPadding() + 4.dp),
            )
        }
        val notice = @Composable { place: Modifier ->
            if (missing || diary.problem != null) StatusNoticeBanner(
                message = stringResource(
                    when {
                        missing -> R.string.journal_missing_focused_entry
                        diary.problem == JournalProblem.NOT_SAVED -> R.string.diary_failed
                        else -> R.string.diary_section_error
                    },
                ),
                actionLabel = stringResource(R.string.import_dismiss),
                onAction = {
                    diary.problem = null
                    if (missing) onDismissFocus()
                },
                // It stands outside the page that takes the tab's room, so it keeps clear of a bar at the side itself.
                modifier = place.besideSideBars(),
            )
        }
        notice(Modifier.padding(start = 24.dp, end = 24.dp, top = contentPadding.calculateTopPadding() + 8.dp))

        val room = contentPadding
        Box(Modifier.weight(1f)) {
            // Between the shelf and an open journal both stand here, and only their covers and their strength change.
            if (openBook == null || closing.flying != null) key("shelf") {
                CompositionLocalProvider(LocalClosingCover provides closing) {
                    Box(Modifier.standsWhile(openBook == null) { if (closing.flying == null) 1f else (closing.flown - 0.35f) / 0.5f }) {
                    val shelfListState = rememberAnchoredLazyListState(listAnchor, books.isNotEmpty(), onListAnchorChange)
                    val reopenedDraft = diary.restoredDraftId
                    LaunchedEffect(reopenedDraft, displayDrafts, books.isNotEmpty()) {
                        val index = displayDrafts.indexOfFirst { it.id == reopenedDraft }
                        if (books.isNotEmpty() && index >= 0) {
                            shelfListState.showItem("draft-$reopenedDraft", index)
                            diary.restoredDraftId = null
                        }
                    }
                    JournalShelfScreen(
                        books = books,
                        drafts = displayDrafts,
                        contentPadding = room,
                        listState = shelfListState,
                        restoredDraftId = reopenedDraft,
                        onDraftShown = { diary.restoredDraftId = null },
                        actions = JournalShelfActions(
                            onOpenBook = { sectionId -> closing.open(journalCoverId(sectionId)) { journalPage(sectionId) } },
                            onDressBook = diary::dressCover,
                            onPlaceBooks = diary::place,
                            onWrite = {
                                val first = books.firstOrNull()
                                if (first == null) diary.newBook(defaultSectionTitle, thenWrite = true) else diary.start(first.sectionId)
                            },
                            onDeleteDraft = deleteDraft,
                            onCreateBook = { diary.newBook(defaultSectionTitle, thenWrite = false) },
                            onResumeDraft = { draft ->
                                drafts.firstOrNull { it.id == draft.id }?.let { diary.resume(it, state.sections) }
                            },
                        ),
                    )
                    }
                }
            }
            val page = openBook ?: books.firstOrNull { journalCoverId(it.sectionId) == closing.flying }
            if (page != null && (!readingEntry || entryMoves)) key(page.sectionId) {
                val isCurrent = openBook != null && !readingEntry
                Box(Modifier.standsWhile(isCurrent) { if (closing.flying == null) 1f else 1f - closing.flown / 0.35f }) {
                    val coverId = journalCoverId(page.sectionId)
                    val colors = MaterialTheme.colorScheme
                    val pixels = LocalDensity.current.density
                    val pageWidth = LocalWindowInfo.current.containerSize.width
                    SideEffect {
                        closing.id = coverId
                        closing.enabled = isCurrent
                        closing.onShut = { if (onReturnBack != null) onReturnBack() else diary.navigate(JournalLocation(section = null, entry = null, open = false)) }
                    }
                    PrepareCover(closing, remember(page.name, page.cloth, page.entryCount, pageWidth, pixels, colors) {
                        page.coverRequest((pageWidth / 2).coerceIn(1, 700), pixels, colors.background.luminance() < 0.5f)
                    })
                    val listState = diary.listPlace(page.sectionId)
                    val sectionDrafts = displayDrafts.filter { it.sectionId == page.sectionId }
                    val newEntry = diary.newEntry
                    val restoredDraft = diary.restoredDraftId
                    LaunchedEffect(newEntry, page.entries, restoredDraft, sectionDrafts, isCurrent) {
                        val entryIndex = page.entries.indexOfFirst { it.id == newEntry }
                        val draftIndex = sectionDrafts.indexOfFirst { it.id == restoredDraft }
                        if (isCurrent && newEntry != null && entryIndex >= 0) {
                            listState.showItem(newEntry, 1 + sectionDrafts.size + entryIndex)
                            diary.newEntry = null
                        }
                        if (isCurrent && draftIndex >= 0) {
                            listState.showItem("draft-$restoredDraft", 1 + draftIndex)
                            diary.restoredDraftId = null
                        }
                    }
                    JournalInsideCoverScreen(
                        book = page,
                        drafts = sectionDrafts,
                        contentPadding = room,
                        listState = listState,
                        closing = closing,
                        isCurrent = isCurrent,
                        actions = JournalInsideCoverActions(
                            onShut = closing::shut,
                            onDressCover = { diary.dressCover(page.sectionId) },
                            onOpenEntry = { entryId ->
                                diary.navigate(JournalLocation(section = page.sectionId, entry = entryId, open = true))
                            },
                            onWrite = { diary.start(page.sectionId) },
                            onDeleteEntry = deleteEntry,
                            onDeleteDraft = deleteDraft,
                            onResumeDraft = { draft ->
                                drafts.firstOrNull { it.id == draft.id }?.let { diary.resume(it, state.sections) }
                            },
                        ),
                    )
                }
            }
            if (openBook != null && readingEntry) {
                    val entryBackLabel = if (onReturnBack != null && returnBackLabel != null) returnBackLabel else openBook.name
                    Box(Modifier.dragDownToClose(entryDrag)) { JournalEntryReaderScreen(
                        book = openBook,
                        currentIndex = openEntryIndex,
                        backLabel = entryBackLabel,
                        focusedEntryId = focusedEntryId,
                        startScroll = location.scroll,
                        onScrolled = { id, place -> if (diary.location.entry == id) diary.navigate(diary.location.copy(scroll = place)) },
                        contentPadding = room,
                        actions = JournalEntryReaderActions(
                            onBack = {
                                if (onReturnBack != null) onReturnBack()
                                else journalPage(openBook.sectionId)
                            },
                            onSelectEntry = { nextIndex ->
                                openBook.entries.getOrNull(nextIndex)?.let { next ->
                                    diary.navigate(JournalLocation(section = openBook.sectionId, entry = next.id, open = true))
                                }
                            },
                            onEdit = { entry ->
                                val existingDraft = drafts.firstOrNull { it.targetId == entry.id }
                                val raw = state.sections
                                    .firstOrNull { it.section.id == entry.sectionId }
                                    ?.entries?.firstOrNull { it.entry.id == entry.id }?.entry
                                if (existingDraft != null) diary.resume(existingDraft, state.sections)
                                else if (raw != null) diary.start(raw.sectionId, raw)
                            },
                            onDelete = { entry ->
                                val remaining = openBook.entries.filterNot { it.id == entry.id }
                                val fallback = remaining.getOrNull(openEntryIndex.coerceAtMost(remaining.lastIndex))
                                deleteEntry(entry.id)
                                diary.navigate(JournalLocation(section = openBook.sectionId, entry = fallback?.id, open = true))
                            },
                            onOpenSource = onOpenSource,
                        ),
                    ) }
            }
            FlyingCover(closing)
            val lift = if (openBook != null && !readingEntry) (GLASS_SIZE + GLASS_ON_BAR).dp else 0.dp
            Box(Modifier.align(Alignment.BottomCenter).besideSideBars()
                .padding(bottom = contentPadding.calculateBottomPadding() + lift)) {
                NotesNoticeBar(diary.notice, diary::undo, diary::dismissNotice)
            }
        }
    }
}

/** Another page stands before or behind this one for a moment. Only the open one takes touches and is read aloud. */
private fun Modifier.standsWhile(isOpen: Boolean, strength: () -> Float): Modifier = fillMaxSize()
    .graphicsLayer { alpha = strength().coerceIn(0f, 1f) }
    .then(if (isOpen) Modifier else Modifier.blockInteractionAndSemantics())

/** The closed journal between its open page and its place on the shelf. */
@Composable
private fun FlyingCover(closing: ClosingCover) {
    val room = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Spacer(
        Modifier.fillMaxSize().onGloballyPositioned { room[0] = it }.drawBehind {
            if (closing.flying == null) return@drawBehind
            val from = closing.rightHalf(room[0]) ?: return@drawBehind
            with(closing) { drawFlight(room[0], from, fill = true) }
        },
    )
}

private fun journalCoverId(sectionId: String) = "journal-$sectionId"

/** The same drawing as on the shelf, large enough for the open page. */
private fun JournalBookCard.coverRequest(width: Int, density: Float, dark: Boolean) = BookCoverRequest(
    null, journalCoverId(sectionId), name, null, width, width * 3 / 2,
    CoverLook(JournalBookRows.equivalentWords(this), 1f).drawn, dark, density,
    onShelf = true, journal = true, journalFace = JournalBookAppearance.coverFace(cloth),
)


/** Brings the entry with [key] into view. A list that shows it already stays where it is. */
private suspend fun LazyListState.showItem(key: String, index: Int) {
    // The list takes the new entry in its next frame.
    withFrameNanos { }
    val bottom = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
    if (layoutInfo.visibleItemsInfo.none { it.key == key && it.offset >= 0 && it.offset + it.size <= bottom }) {
        scrollToItem(index)
    }
}

internal fun buildJournalBookCards(
    sections: List<JournalSectionGroup>,
    looks: Map<String, dev.readonmob.reader.data.JournalLook>,
): List<JournalBookCard> {
    val chosenLooks = ArrayList<dev.readonmob.reader.data.JournalLook>(sections.size)
    return sections.map { group ->
        val look = looks[group.section.id] ?: JournalLooks.start(group.section.id, chosenLooks)
        chosenLooks += look
        val entries = group.entries.map { item ->
            JournalEntryCard(
                id = item.entry.id,
                sectionId = item.entry.sectionId,
                reflection = item.entry.reflection,
                createdAtMillis = item.entry.createdAtMillis,
                updatedAtMillis = item.entry.updatedAtMillis,
                noteId = item.entry.noteId,
                bookId = item.entry.bookId,
                bookTitle = item.bookTitle,
                bookAuthor = item.bookAuthor,
                startWord = item.entry.startWord,
                excerpt = item.entry.excerpt,
                linkedNoteBody = item.linkedNoteBody,
                isOrphanedLink = item.isOrphanedLink,
                marker = item.marker,
            )
        }
        JournalBookCard(
            sectionId = group.section.id,
            name = group.section.title,
            cloth = look.cloth,
            entries = entries,
            place = look.place,
        )
    }
}
