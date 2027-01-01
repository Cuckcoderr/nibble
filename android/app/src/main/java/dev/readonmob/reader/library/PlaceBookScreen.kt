package dev.readonmob.reader.library

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.readonmob.reader.FeelOnce
import dev.readonmob.reader.FullScreenDialog
import dev.readonmob.reader.GlassButton
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.OnChange
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.StandingBook
import dev.readonmob.reader.TextPromptDialog
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.coverLook
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.rememberReaderHaptics
import dev.readonmob.reader.text.besideSideBars
import java.io.File
import kotlinx.coroutines.launch

/** Space above the carried book, and below it. */
private const val ABOVE = 36f
private const val BELOW = 38f
private const val CARRIED_COVER = 132f
private const val CARRIED_HEIGHT = 198f
private const val CARRIED_LEFT = 204f

/** The approved picture is 844 tall. A shorter screen gets a smaller book, so the shelves keep their room. */
private const val CARRIED_SHARE = CARRIED_HEIGHT / 844f
private const val WIDEST_CARRIED = 150f
private const val SMALLER = 0.55f

/** How far the carried book stays above the finger. */
private const val LIFT = 26f
private const val LARGE_TEXT = 1.3f

/** Everything the placing screen does. */
internal class PlacingActions(
    val coverFile: (String) -> File,
    val onPlace: (PlaceTarget) -> Unit,
    val onUndo: () -> Unit,
    val onCreateShelf: (String) -> Unit,
    /** Later, Done and Back. */
    val onLeave: () -> Unit,
)

/** Shown once a book is finished: its last page first, and from there the shelves. */
@Composable
internal fun PlaceFinishedBook(library: LibraryViewModel, bookId: String, coverFile: (String) -> File, onLeave: () -> Unit) {
    val state by library.libraryState.collectAsStateWithLifecycle()
    val placing by library.placing.collectAsStateWithLifecycle()
    val tabs by produceState(emptyList<PaperTab>(), bookId) { value = library.paperTabs(bookId) }
    val actions = PlacingActions(
        coverFile = coverFile,
        onPlace = { library.placeBook(bookId, it) },
        onUndo = library::undoPlacing,
        onCreateShelf = library::createShelf,
        onLeave = { library.endPlacing(); onLeave() },
    )
    var choosing by rememberSaveable(bookId) { mutableStateOf(false) }
    val facts by produceState<FinishFacts?>(null, bookId) { value = library.finishFacts(bookId) }
    FullScreenDialog(actions.onLeave) {
        FeelOnce { done() }
        val ready = state as? LibraryUiState.Ready
        if (!choosing) {
            FinishPage(
                item = ready?.allBooks?.firstOrNull { it.book.id == bookId }, ratio = ready?.coverRatios?.get(bookId) ?: Hardcover.ORDINARY_RATIO,
                facts = facts, coverFile = coverFile, onShelf = { choosing = true }, onDone = actions.onLeave,
            )
        } else PlaceBookScreen(ready, bookId, tabs, placing.takeIf { it.placed == null || it.placed.bookId == bookId } ?: Placing(), actions)
    }
}

/** The same screen with one shelf, for a book that already stands on it. */
@Composable
internal fun MoveBookOnShelf(library: LibraryViewModel, shelfId: String, bookId: String, coverFile: (String) -> File, onLeave: () -> Unit) {
    val state by library.libraryState.collectAsStateWithLifecycle()
    val placing by library.placing.collectAsStateWithLifecycle()
    val shelf = (state as? LibraryUiState.Ready)?.let { ready -> ready.copy(shelves = ready.shelves.filter { it.shelf.id == shelfId }) }
    val actions = PlacingActions(
        coverFile = coverFile,
        onPlace = { library.placeBook(bookId, it, moving = true) },
        onUndo = library::undoPlacing,
        onCreateShelf = {},
        onLeave = { library.endPlacing(); onLeave() },
    )
    FullScreenDialog(actions.onLeave) {
        PlaceBookScreen(shelf, bookId, emptyList(), placing.takeIf { it.placed == null || it.placed.bookId == bookId } ?: Placing(), actions, moving = true)
    }
}

/** The shelves with a gap before each book. The reader taps a gap, or carries the book there. */
@Composable
internal fun PlaceBookScreen(
    library: LibraryUiState.Ready?,
    bookId: String,
    tabs: List<PaperTab>,
    placing: Placing,
    actions: PlacingActions,
    moving: Boolean = false,
) {
    val item = library?.allBooks?.firstOrNull { it.book.id == bookId }
    val landed = library?.landed(placing.placed)
    val haptics = rememberReaderHaptics()
    OnChange(landed != null) { if (it) haptics.done() }
    val density = LocalDensity.current
    val shelvesState = rememberLazyListState()
    val drag = remember(shelvesState, density.density) { PlacingDrag(shelvesState, density.density) }
    var naming by rememberSaveable { mutableStateOf(false) }
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // The phone's buttons at a side take their width from everything but the background and the corner.
        val bars = WindowInsets.navigationBars
        val direction = LocalLayoutDirection.current
        val sides = (bars.getLeft(density, direction) + bars.getRight(density, direction)) / density.density
        val screen = maxWidth.value - sides to maxHeight.value
        val short = screen.second < 500f
        val top = if (short) maxOf(8.dp, statusBar) else maxOf(48.dp, statusBar)
        Column(Modifier.fillMaxSize().besideSideBars()) {
            Box(Modifier.fillMaxWidth().padding(top = top).heightIn(min = 48.dp).padding(horizontal = 28.dp)) {
                val style = ReaderType.ui(16.sp, 24.sp, FontWeight.Medium).fullLines()
                Text(
                    text = stringResource(if (moving) R.string.arrange_move_title else R.string.place_finished_today),
                    modifier = Modifier.align(AbsoluteAlignment.CenterLeft).semantics { heading() },
                    color = MaterialTheme.colorScheme.onSurface,
                    style = style,
                )
                if (landed == null) {
                    WordButton(
                        stringResource(if (moving) R.string.reader_cancel else R.string.place_later), actions.onLeave, Modifier.align(AbsoluteAlignment.CenterRight),
                        MaterialTheme.colorScheme.onSurfaceVariant, style = style, contentAlignment = AbsoluteAlignment.CenterRight,
                    )
                }
            }
            Shelves(library, bookId, landed, screen.first, short, drag, actions, onNewShelf = if (moving) null else ({ naming = true }), Modifier.weight(1f))
            if (landed == null && item != null) {
                val message = when {
                    placing.missed -> R.string.place_missed
                    library.shelves.isEmpty() -> R.string.place_no_shelves
                    else -> R.string.place_hint
                }
                CarryPanel(item, library.coverRatios[bookId] ?: Hardcover.ORDINARY_RATIO, tabs, message, screen, short, drag, actions)
            } else if (landed != null) {
                LandedPanel(landed, item?.book?.title.orEmpty(), screen.second, short, actions)
            }
        }
        if (landed != null) {
            val left = LocalLeftHanded.current
            GlassButton(
                ReaderIcon.CHECK, stringResource(R.string.library_done), actions.onLeave,
                Modifier.align(if (left) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight),
                leftHanded = left,
            )
        }
    }
    ScrollWhileCarrying(drag)
    if (naming) {
        TextPromptDialog(
            title = stringResource(R.string.library_new_shelf),
            label = stringResource(R.string.library_shelf_name_hint),
            onDismiss = { naming = false },
            onSave = { naming = false; actions.onCreateShelf(it) },
            nameIsUsed = { name -> library?.shelves.orEmpty().any { it.shelf.name.equals(name, ignoreCase = true) } },
        )
    }
}

@Composable
private fun Shelves(
    library: LibraryUiState.Ready?,
    bookId: String,
    landed: LandedPlace?,
    screenWidth: Float,
    short: Boolean,
    drag: PlacingDrag,
    actions: PlacingActions,
    onNewShelf: (() -> Unit)?,
    modifier: Modifier,
) {
    val landedAt = landed?.let { place -> library?.shelves?.indexOfFirst { it.shelf.id == place.shelf.shelf.id } }
    // Turning the phone can leave the shelf with the new book out of sight.
    LaunchedEffect(landedAt, screenWidth) {
        if (landedAt != null) drag.shelves.bringIntoSight(landedAt)
    }
    LazyColumn(
        state = drag.shelves,
        modifier = modifier.fillMaxWidth().onPlaced {
            val corner = it.positionInRoot()
            drag.listLeft = corner.x
            drag.listTop = corner.y
        },
        contentPadding = PaddingValues(top = if (short) 4.dp else 16.dp, bottom = if (short) 8.dp else 22.dp),
        verticalArrangement = Arrangement.spacedBy(BookRows.ROW_GAP.dp),
    ) {
        if (library == null) return@LazyColumn
        items(library.shelves, key = { it.shelf.id }, contentType = { "shelf" }) { shelf ->
            val hiddenBelow = { drag.shelves.hiddenBelow(shelf.shelf.id) }
            // The carried book is in the reader's hand, so it leaves no copy on the shelf.
            val books = remember(shelf.books, landed == null) { if (landed == null) shelf.books.filter { it.book.id != bookId } else shelf.books }
            val row = remember(books, library.coverRatios) { BookRows.shelf(books.map { it.shape(library.coverRatios) }, PLACING_SCALE) }
            if (landed == null) {
                PlacingShelf(shelf, books, row, drag.row(shelf.shelf.id), actions.coverFile, { drag.target }, hiddenBelow, actions.onPlace)
            } else {
                LandedShelf(shelf, row, landed.at.takeIf { landed.shelf.shelf.id == shelf.shelf.id }, screenWidth, actions.coverFile, hiddenBelow)
            }
        }
        if (landed == null && onNewShelf != null) {
            item("new-shelf") {
                WordButton(
                    stringResource(R.string.place_new_shelf), onNewShelf, Modifier.padding(horizontal = 28.dp),
                    MaterialTheme.colorScheme.primary, style = ReaderType.ui(19.sp, 26.sp, FontWeight.Medium),
                )
            }
        }
    }
}

/** Keeps the carried book clear of the phone's own buttons. */
@Composable
private fun below() = maxOf(BELOW.dp, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 8.dp)

private suspend fun LazyListState.bringIntoSight(index: Int) {
    val shown = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    val inSight = shown != null && shown.offset >= 0 && shown.offset + shown.size <= layoutInfo.viewportEndOffset
    if (!inSight) animateScrollToItem(index)
}

/** The book in the reader's hand, and what to do with it. */
@Composable
private fun CarryPanel(
    item: LibraryBookItem,
    ratio: Float,
    tabs: List<PaperTab>,
    message: Int,
    screen: Pair<Float, Float>,
    short: Boolean,
    drag: PlacingDrag,
    actions: PlacingActions,
) {
    val book = item.book
    val leftHanded = LocalLeftHanded.current
    val said = stringResource(message)
    val text: @Composable (Modifier) -> Unit = { modifier ->
        Text(
            text = said,
            modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.onSurface,
            style = ReaderType.ui(17.sp, 25.sp, FontWeight.Medium).fullLines(),
        )
    }
    if (short) {
        val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val fit = remember(book.wordCount, ratio) {
            val cover = minOf(CARRIED_COVER, 80f / Hardcover.ORDINARY_RATIO)
            val whole = Hardcover.standing(cover, book.wordCount, ratio)
            if (whole.span <= WIDEST_CARRIED) whole else Hardcover.standing(cover * WIDEST_CARRIED / whole.span, book.wordCount, ratio)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 28.dp, end = 28.dp, top = 8.dp, bottom = maxOf(10.dp, nav + 4.dp)),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leftHanded) {
                CarriedBook(item, fit, tabs, drag, actions, Modifier)
                text(Modifier.weight(1f))
            } else {
                text(Modifier.weight(1f))
                CarriedBook(item, fit, tabs, drag, actions, Modifier)
            }
        }
        return
    }
    val fit = remember(book.wordCount, ratio, screen.second) {
        val cover = minOf(CARRIED_COVER, CARRIED_COVER * CARRIED_SHARE * screen.second / CARRIED_HEIGHT)
        val whole = Hardcover.standing(cover, book.wordCount, ratio)
        if (whole.span <= WIDEST_CARRIED) whole else Hardcover.standing(cover * WIDEST_CARRIED / whole.span, book.wordCount, ratio)
    }
    val left = minOf(CARRIED_LEFT, screen.first - 20 - fit.span - PAPER_TAB_OUT)
    val stacked = LocalDensity.current.fontScale > LARGE_TEXT
    Column(Modifier.fillMaxWidth()) {
        if (stacked) text(Modifier.padding(start = 28.dp, end = 28.dp, top = 12.dp))
        Box(Modifier.fillMaxWidth().height((ABOVE + fit.height).dp + below())) {
            if (!stacked) {
                val width = (left - 28 - 16).coerceAtMost(158f)
                val x = if (leftHanded) screen.first - 28 - width else 28f
                // The picture sets the first line 58 below the top of an ordinary book.
                Box(Modifier.absoluteOffset(x.dp, 0.dp).widthIn(max = width.dp).height((ABOVE + fit.height * 0.546f).dp), AbsoluteAlignment.BottomLeft) {
                    text(Modifier)
                }
            }
            val bookX = if (leftHanded) screen.first - left - fit.span else left
            CarriedBook(item, fit, tabs, drag, actions, Modifier.absoluteOffset(bookX.dp, ABOVE.dp))
        }
    }
}

@Composable
private fun CarriedBook(item: LibraryBookItem, fit: Hardcover.Fit, tabs: List<PaperTab>, drag: PlacingDrag, actions: PlacingActions, modifier: Modifier) {
    val book = item.book
    val scope = rememberCoroutineScope()
    val lifted = remember { Animatable(0f) }
    val haptics = rememberReaderHaptics()
    // Each gap that the carried book comes to.
    LaunchedEffect(drag, haptics) { snapshotFlow { drag.target }.collect { if (it != null) haptics.tick() } }
    // The last place of the finger stays while the book goes back.
    var held by remember { mutableStateOf(Offset.Zero) }
    var corner by remember { mutableStateOf(Offset.Zero) }
    // The gesture goes on when the library changes under it, so it asks for the newest action.
    val place by rememberUpdatedState(actions.onPlace)
    fun letGo(keep: Boolean) {
        val target = drag.target
        drag.finger = null
        if (keep && target != null) place(target)
        scope.launch { lifted.animateTo(0f, tween(220)) }
    }
    StandingBook(
        coverFile = remember(book.id) { actions.coverFile(book.id) },
        bookId = book.id,
        title = book.title,
        author = book.author,
        look = remember(item) { item.coverLook() },
        fit = fit,
        modifier = modifier
            .onPlaced { corner = it.positionInRoot() }
            .semantics { contentDescription = book.title }
            .pointerInput(drag) {
                detectDragGestures(
                    onDragStart = { at ->
                        held = corner + at
                        drag.finger = held
                        haptics.pickedUp()
                        scope.launch { lifted.animateTo(1f, tween(160)) }
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        held = corner + change.position
                        drag.finger = held
                    },
                    onDragEnd = { letGo(keep = true) },
                    onDragCancel = { letGo(keep = false) },
                )
            }
            // Read while drawing, so carrying the book never lays the screen out again.
            .graphicsLayer {
                val foot = corner + Offset(size.width / 2, size.height)
                val move = lerp(Offset.Zero, held - Offset(0f, LIFT.dp.toPx()) - foot, lifted.value)
                translationX = move.x
                translationY = move.y
                transformOrigin = TransformOrigin(0.5f, 1f)
                scaleX = lerp(1f, SMALLER, lifted.value)
                scaleY = scaleX
            }
            .dropShadow(RoundedCornerShape(3.dp), Shadow(27.dp, Color.Black, offset = DpOffset(0.dp, 14.dp), alpha = 0.3f))
            .paperTabs(tabs, fit),
    )
}

@Composable
private fun LandedPanel(landed: LandedPlace, title: String, screenHeight: Float, short: Boolean, actions: PlacingActions) {
    val leftHanded = LocalLeftHanded.current
    val shelf = landed.shelf.shelf.name
    val place = when {
        landed.total == 1 -> stringResource(R.string.place_landed_first, shelf)
        landed.at == landed.total - 1 -> stringResource(R.string.place_landed_end, shelf)
        landed.at == 0 -> stringResource(R.string.place_landed_start, shelf)
        else -> stringResource(R.string.place_landed_after, landed.previous?.book?.title.orEmpty(), shelf)
    }
    val said = stringResource(
        R.string.place_landed_spoken, title, place.replace('\n', ' '), ShelfPositionFormatter.formatPositionOfTotal(landed.at + 1, landed.total),
    )
    // As tall as the panel before it, so the shelves stay where they are.
    val height = if (short) 108.dp else (ABOVE + minOf(CARRIED_HEIGHT, CARRIED_SHARE * screenHeight)).dp + below()
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = height)
            .absolutePadding(
                left = if (leftHanded) 130.dp else 28.dp,
                right = if (leftHanded) 28.dp else 130.dp,
                top = if (short) 12.dp else 42.dp,
            ),
    ) {
        Text(
            text = place,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite; contentDescription = said },
            color = MaterialTheme.colorScheme.onSurface,
            style = ReaderType.title(22.sp, 29.sp).copy(letterSpacing = (-0.3).sp).fullLines(),
        )
        WordButton(stringResource(R.string.place_undo), actions.onUndo, Modifier.padding(top = 4.dp), MaterialTheme.colorScheme.primary)
    }
}
