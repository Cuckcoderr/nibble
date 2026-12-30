package dev.readonmob.reader.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.BinRows
import dev.readonmob.reader.BlankBook
import dev.readonmob.reader.CoverLook
import dev.readonmob.reader.EdgeAction
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.LocalClosingCover
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.StandingBook
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.data.JournalPlace
import dev.readonmob.reader.rememberBinRows

/** The approved picture places "Arrange" at top 60 dp with a 48 dp touch target starting at 48 dp. */
private val TOP_BAR_START = 48.dp
private val SHELF_TOP_GAP = 16.dp
private val SHELF_BOTTOM_CLEARANCE = 32.dp

/** Actions reported by the Journal Shelf and its Arrange overlay. */
internal data class JournalShelfActions(
    val onOpenBook: (String) -> Unit,
    val onDressBook: (String) -> Unit,
    /** Writes the first entry. Later entries start inside their journal. */
    val onWrite: () -> Unit,
    val onCreateBook: () -> Unit,
    val onResumeDraft: (JournalDraftCard) -> Unit = {},
    val onDeleteDraft: (JournalDraftCard) -> Unit = {},
    /** The new place of every book, after the reader moved or sized one. */
    val onPlaceBooks: (Map<String, JournalPlace>) -> Unit = {},
)

/**
 * Screen 1: A shelf of cloth journal books, one for each section, with its name on each.
 * Matches docs/design/identity/approved/08-journal-shelf.jpg.
 */
@Composable
internal fun JournalShelfScreen(
    books: List<JournalBookCard>,
    drafts: List<JournalDraftCard>,
    actions: JournalShelfActions,
    contentPadding: PaddingValues = PaddingValues(),
    listState: LazyListState = rememberLazyListState(),
    modifier: Modifier = Modifier,
    restoredDraftId: String? = null,
    onDraftShown: () -> Unit = {},
) {
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val rowPlacement = journalRowPlacement()
    // Most shelves have no draft, and then opening the tab does not prepare a bin.
    val bins = if (drafts.isEmpty()) null else rememberBinRows(listState)

    Box(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(contentPadding),
    ) {
        if (books.isEmpty()) {
            JournalEmptyShelf(
                drafts = drafts,
                onWriteFirst = actions.onWrite,
                onCreateBook = actions.onCreateBook,
                bins = bins,
                onResumeDraft = actions.onResumeDraft,
                onDeleteDraft = actions.onDeleteDraft,
                statusBar = statusBar,
                restoredDraftId = restoredDraftId,
                onDraftShown = onDraftShown,
            )
        } else {
            Column(Modifier.fillMaxSize()) {
                JournalShelfTopBar(
                    onAdd = actions.onCreateBook,
                    statusBar = statusBar,
                )
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val screenWidth = maxWidth.value
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().bringsJournalWhole(listState).journalListFade(listState),
                        contentPadding = PaddingValues(top = SHELF_TOP_GAP, bottom = SHELF_BOTTOM_CLEARANCE),
                        verticalArrangement = Arrangement.spacedBy(JournalBookRows.ROW_GAP.dp),
                    ) {
                        if (bins != null) {
                            items(drafts, key = { "draft-${it.id}" }, contentType = { "draft" }) { draft ->
                                JournalDraftRow(draft, draft.sectionName, bins, onDelete = { actions.onDeleteDraft(draft) }, onClick = { actions.onResumeDraft(draft) }, modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = rowPlacement))
                            }
                        }
                        item(key = "books", contentType = "books") {
                            JournalsByHand(books, screenWidth, actions.onPlaceBooks, { actions.onDressBook(it.sectionId) }) { book, fit, modifier ->
                                ShelfJournalBook(book, fit, { actions.onOpenBook(book.sectionId) }, { actions.onDressBook(book.sectionId) }, modifier)
                            }
                        }
                    }
                }
            }
        }
    }

}

/** A journal goes back to its place on this shelf. A place that is half outside comes in first, behind the closed cover. */
@Composable
private fun Modifier.bringsJournalWhole(list: LazyListState): Modifier {
    val closing = LocalClosingCover.current ?: return this
    val shelf = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val space = with(LocalDensity.current) { SHELF_TOP_GAP.toPx() }
    DisposableEffect(closing, list) {
        closing.bringWhole = { place ->
            shelf[0]?.takeIf { it.isAttached && place.isAttached }?.let {
                val top = it.localPositionOf(place, Offset.Zero).y - space
                val below = top + place.size.height + 2 * space - it.size.height
                list.scrollBy(if (top < 0f) top else below.coerceIn(0f, top))
            }
        }
        onDispose { closing.bringWhole = null }
    }
    return onPlaced { shelf[0] = it }
}

/** The plus is on the reader's chosen side. */
@Composable
private fun JournalShelfTopBar(onAdd: () -> Unit, statusBar: Dp) {
    val topPad = (TOP_BAR_START - statusBar).coerceAtLeast(0.dp)
    val leftHanded = LocalLeftHanded.current
    Box(
        Modifier
            .fillMaxWidth()
            .padding(top = topPad, start = 28.dp, end = 28.dp)
            .heightIn(min = 48.dp),
    ) {
        ReaderIconButton(
            icon = ReaderIcon.ADD,
            contentDescription = stringResource(R.string.journal_add),
            onClick = onAdd,
            modifier = Modifier.align(if (leftHanded) Alignment.CenterStart else Alignment.CenterEnd)
                .offset(x = if (leftHanded) (-14).dp else 14.dp),
            tint = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun ShelfJournalBook(
    book: JournalBookCard,
    fit: Hardcover.Fit,
    onOpen: () -> Unit,
    onDress: () -> Unit,
    modifier: Modifier,
) {
    val face = remember(book.cloth) { JournalBookAppearance.coverFace(book.cloth) }
    val look = remember(book.entryCount, book.totalWords, book.thicknessWords) {
        CoverLook(JournalBookRows.equivalentWords(book), 1f)
    }
    val touches = remember { MutableInteractionSource() }
    val countLabel = pluralStringResource(R.plurals.diary_count, book.entryCount, book.entryCount)
    val openLabel = stringResource(R.string.journal_open_book, book.name)
    val dressLabel = stringResource(R.string.journal_dress_cover)

    StandingBook(
        coverFile = null,
        bookId = "journal-${book.sectionId}",
        title = book.name,
        author = null,
        look = look,
        fit = fit,
        interactionSource = touches,
        journal = true,
        journalFace = face,
        modifier = modifier
            .clickable(interactionSource = touches, indication = null, role = Role.Button, onClickLabel = openLabel, onClick = onOpen)
            .semantics {
                onLongClick(dressLabel) { onDress(); true }
                contentDescription = book.name
                stateDescription = countLabel
                customActions = listOf(CustomAccessibilityAction(dressLabel) { onDress(); true })
            },
    )
}

@Composable
private fun JournalEmptyShelf(
    drafts: List<JournalDraftCard>,
    onWriteFirst: () -> Unit,
    onCreateBook: () -> Unit,
    bins: BinRows?,
    onResumeDraft: (JournalDraftCard) -> Unit,
    onDeleteDraft: (JournalDraftCard) -> Unit,
    statusBar: Dp,
    restoredDraftId: String?,
    onDraftShown: () -> Unit,
) {
    val leftHanded = LocalLeftHanded.current
    val writeLabel = stringResource(R.string.diary_first)
    val topPad = (TOP_BAR_START - statusBar).coerceAtLeast(0.dp)
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = topPad + 42.dp, bottom = 32.dp),
    ) {
        BlankBook(
            coverWidth = 196.dp,
            modifier = Modifier
                .padding(start = 28.dp)
                .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onWriteFirst)
                .semantics { contentDescription = writeLabel },
            plus = true,
        )
        Text(
            text = stringResource(R.string.journal_first_title),
            modifier = Modifier.padding(start = 28.dp, end = 28.dp, top = 34.dp).semantics { heading() },
            style = ReaderType.title(fontSize = 28.sp, lineHeight = 35.sp).copy(letterSpacing = (-0.5).sp).fullLines(),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.journal_first_body),
            modifier = Modifier
                .padding(start = 28.dp, end = 28.dp, top = 8.dp)
                .widthIn(max = 308.dp * LocalDensity.current.fontScale),
            style = ReaderType.ui(fontSize = 17.sp, lineHeight = 26.sp).fullLines(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        EdgeAction(
            label = writeLabel,
            onClick = onWriteFirst,
            modifier = Modifier
                .padding(top = 32.dp)
                .align(if (leftHanded) AbsoluteAlignment.Left else AbsoluteAlignment.Right)
                .widthIn(min = 206.dp),
            leftHanded = leftHanded,
        )
        WordButton(
            label = stringResource(R.string.journal_empty_new_book),
            onClick = onCreateBook,
            modifier = Modifier.padding(start = 28.dp, end = 28.dp, top = 12.dp),
            color = MaterialTheme.colorScheme.primary,
            style = ReaderType.title(fontSize = 17.sp, lineHeight = 24.sp),
        )
        // Below the two ways to start, so that many drafts cannot push them behind the bottom bar.
        if (bins != null) {
            Spacer(Modifier.height(14.dp))
            drafts.forEach { draft ->
                val requester = if (draft.id == restoredDraftId) remember { BringIntoViewRequester() } else null
                if (requester != null) {
                    LaunchedEffect(requester) {
                        requester.bringIntoView()
                        onDraftShown()
                    }
                }
                JournalDraftRow(
                    draft, draft.sectionName, bins,
                    onDelete = { onDeleteDraft(draft) },
                    onClick = { onResumeDraft(draft) },
                    modifier = if (requester != null) Modifier.bringIntoViewRequester(requester) else Modifier,
                )
            }
        }
    }
}
