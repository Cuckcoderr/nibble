package dev.readonmob.reader.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.BookCover
import dev.readonmob.reader.FullScreenDialog
import dev.readonmob.reader.rememberMotionSpec
import dev.readonmob.reader.rememberReducedMotion
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import java.io.File

@Composable
internal fun ArrangeShelfOverlay(
    namedShelf: NamedShelf,
    coverFile: (String) -> File,
    onMoveBook: (bookId: String, direction: Int) -> Unit,
    onDismiss: () -> Unit,
    // A test draws the page without a window of its own.
    window: @Composable (@Composable () -> Unit) -> Unit = { FullScreenDialog(onDismiss, content = it) },
    onMoveToGap: ((bookId: String) -> Unit)? = null,
) {
    val leftHanded = LocalLeftHanded.current
    val placement = rememberMotionSpec<androidx.compose.ui.unit.IntOffset>(150)
    val reducedMotion = rememberReducedMotion()
    val resources = LocalResources.current
    val unknownAuthorLabel = stringResource(R.string.library_shelf_book_unknown_author)
    val listState = rememberLazyListState()
    var pendingMove by remember(namedShelf.shelf.id) { mutableStateOf<PendingShelfMove?>(null) }
    var moveSequence by rememberSaveable(namedShelf.shelf.id) { mutableIntStateOf(0) }
    var confirmedBookLabel by rememberSaveable(namedShelf.shelf.id) { mutableStateOf<String?>(null) }
    var confirmedPositionText by rememberSaveable(namedShelf.shelf.id) { mutableStateOf<String?>(null) }

    val descriptors = remember(namedShelf.books) {
        namedShelf.books.map { item ->
            ShelfBookDescriptor(
                id = item.book.id,
                title = item.book.title,
                author = item.book.author,
                importedAtMillis = item.book.importedAtMillis,
            )
        }
    }
    val labelsByBookId = remember(descriptors, resources, unknownAuthorLabel) {
        ShelfBookDisambiguator.distinguish(
            books = descriptors,
            unknownAuthorLabel = unknownAuthorLabel,
            editionLabel = { edition -> resources.getString(R.string.library_shelf_book_edition, edition) },
        )
    }

    fun requestBookMove(bookId: String, direction: Int) {
        val visibleRange = visibleBookIndexRange(listState, descriptors.size)
        val pending = ShelfReorderState.requestMove(
            books = descriptors,
            bookId = bookId,
            direction = direction,
            firstVisibleIndex = listState.firstVisibleItemIndex,
            firstVisibleOffset = listState.firstVisibleItemScrollOffset,
            visibleIndices = visibleRange,
        ) ?: return
        pendingMove = pending
        onMoveBook(bookId, pending.direction)
    }

    LaunchedEffect(descriptors, pendingMove) {
        val pending = pendingMove ?: return@LaunchedEffect
        when (val result = ShelfReorderState.reconcileMove(pending, descriptors, labelsByBookId, moveSequence + 1)) {
            ShelfMoveReconciliation.StillPending -> Unit
            ShelfMoveReconciliation.Dropped -> pendingMove = null
            is ShelfMoveReconciliation.Confirmed -> {
                pendingMove = null
                moveSequence = result.move.sequence
                confirmedBookLabel = result.move.bookLabel
                confirmedPositionText = result.move.positionText
                result.scrollAdjustment?.let { adjustment ->
                    listState.scrollToItem(
                        index = adjustment.targetFirstVisibleIndex,
                        scrollOffset = adjustment.targetFirstVisibleOffset,
                    )
                }
            }
        }
    }

    window {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                ShelfExitButton(ReaderIcon.PREVIOUS, stringResource(R.string.book_page_back), onDismiss)
            },
        ) { insets ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(insets)
                    // The line above holds the sides already, so the list below adds only the room at the bottom.
                    .consumeWindowInsets(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal)),
            ) {
                ArrangeShelfHeader(
                    shelfName = namedShelf.shelf.name,
                    bookCount = namedShelf.books.size,
                    confirmedBookLabel = confirmedBookLabel,
                    confirmedPositionText = confirmedPositionText,
                )

                if (namedShelf.books.isEmpty()) {
                    Text(
                        text = stringResource(R.string.library_shelf_empty),
                        modifier = Modifier
                            .padding(horizontal = ReaderTokens.Spacing.pageEdge, vertical = 20.dp)
                            .navigationBarsPadding(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .navigationBarsPadding(),
                        contentPadding = PaddingValues(horizontal = ReaderTokens.Spacing.pageEdge, vertical = 4.dp),
                    ) {
                        itemsIndexed(namedShelf.books, key = { _, item -> item.book.id }) { index, item ->
                            val book = item.book
                            val label = labelsByBookId[book.id] ?: DistinguishedBookLabel(
                                accessibleLabel = book.title,
                                editionDetail = null,
                                expandTitleLines = false,
                            )
                            val total = namedShelf.books.size
                            val position = index + 1
                            val positionSpoken = ShelfPositionFormatter.formatPositionOfTotal(position, total)
                            val positionCompact = ShelfPositionFormatter.formatCompactPosition(position, total)
                            val availability = ShelfReorderState.moveAvailability(index, total)
                            val moveUpLabel = stringResource(R.string.library_move_book_up, label.accessibleLabel)
                            val moveDownLabel = stringResource(R.string.library_move_book_down, label.accessibleLabel)
                            val moveLabel = stringResource(R.string.arrange_move_book)
                            val rowActions = buildList {
                                if (availability.canMoveUp) {
                                    add(CustomAccessibilityAction(moveUpLabel) { requestBookMove(book.id, -1); true })
                                }
                                if (availability.canMoveDown) {
                                    add(CustomAccessibilityAction(moveDownLabel) { requestBookMove(book.id, 1); true })
                                }
                            }

                            val arrows: @Composable () -> Unit = {
                                Column {
                                    ReaderIconButton(ReaderIcon.UP, moveUpLabel, { requestBookMove(book.id, -1) }, enabled = availability.canMoveUp)
                                    ReaderIconButton(ReaderIcon.DOWN, moveDownLabel, { requestBookMove(book.id, 1) }, enabled = availability.canMoveDown)
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(if (reducedMotion) Modifier else Modifier.animateItem(fadeInSpec = null, placementSpec = placement, fadeOutSpec = null))
                                    .then(if (onMoveToGap == null) Modifier else Modifier.clickable(onClickLabel = moveLabel) { onMoveToGap(book.id) })
                                    .padding(vertical = 20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                if (leftHanded) arrows()
                                BookCover(
                                    coverFile = coverFile(book.id),
                                    title = book.title,
                                    author = book.author,
                                    width = 68.dp,
                                )
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .semantics(mergeDescendants = true) {
                                            if (rowActions.isNotEmpty()) {
                                                customActions = rowActions
                                            }
                                        },
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = positionCompact,
                                        modifier = Modifier.semantics { contentDescription = positionSpoken },
                                        style = ReaderType.ui(
                                            fontSize = 13.sp,
                                            lineHeight = 19.sp,
                                            fontWeight = FontWeight.Medium,
                                            fontFeatureSettings = "tnum",
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = book.title,
                                        style = ReaderType.title(
                                            fontSize = 19.sp,
                                            lineHeight = 25.sp,
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = if (label.expandTitleLines) 4 else 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    book.author?.takeIf { it.isNotBlank() }?.let { author ->
                                        Text(
                                            text = author,
                                            style = ReaderType.ui(fontSize = 14.sp, lineHeight = 20.sp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    label.editionDetail?.let { detail ->
                                        Text(
                                            text = detail,
                                            style = ReaderType.ui(fontSize = 13.sp, lineHeight = 19.sp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (!leftHanded) arrows()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArrangeShelfHeader(
    shelfName: String,
    bookCount: Int,
    confirmedBookLabel: String?,
    confirmedPositionText: String?,
) {
    val announcement = if (confirmedBookLabel != null && confirmedPositionText != null) {
        stringResource(R.string.library_shelf_moved_announcement, confirmedBookLabel, confirmedPositionText)
    } else {
        null
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ReaderTokens.Spacing.pageEdge, vertical = 12.dp),
    ) {
        Text(
            text = shelfName,
            modifier = Modifier.semantics { heading() },
            style = ReaderType.title(fontSize = 28.sp, lineHeight = 34.sp),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        val statusModifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 24.dp)
            .clearAndSetSemantics {
                if (announcement != null) {
                    liveRegion = LiveRegionMode.Polite
                    contentDescription = announcement
                }
            }
        Text(
            text = stringResource(
                if (bookCount == 1) R.string.library_shelf_arrange_single_hint else R.string.library_arrange_hint,
            ),
            modifier = statusModifier,
            style = ReaderType.ui(
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Normal,
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun visibleBookIndexRange(listState: LazyListState, bookCount: Int): IntRange {
    if (bookCount <= 0) return IntRange.EMPTY
    val layoutInfo = listState.layoutInfo
    val visibleBookItems = layoutInfo.visibleItemsInfo.filter { it.index in 0 until bookCount }
    if (visibleBookItems.isEmpty()) return IntRange.EMPTY
    val viewportStart = layoutInfo.viewportStartOffset
    val viewportEnd = layoutInfo.viewportEndOffset
    val fullyVisible = visibleBookItems.filter { item ->
        item.offset >= viewportStart && (item.offset + item.size) <= viewportEnd
    }
    val chosen = if (fullyVisible.isNotEmpty()) fullyVisible else visibleBookItems
    return chosen.first().index..chosen.last().index
}
