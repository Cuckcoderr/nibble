package dev.readonmob.reader.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.ActionTextButton
import dev.readonmob.reader.HairlineDivider
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.profile.fact

private val NAME_WIDTH = 54.dp
private val BLUE_NAME_WIDTH = 66.dp
private val BlueShape = RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 4.dp)
private val NAME_CLEAR = 6.dp
private val FIRST_BOOK = 58.dp

/** Above the first shelf's name when names stand above their books. */
private val NAMES_TOP = 14.dp

/** Where the words of a name start inside its taller button. */
private val NameTop = HorizontalAlignmentLine { one, other -> minOf(one, other) }

/** The height of a shelf with no books, which is the height of the smallest book. */
internal const val EMPTY_HEIGHT = 117f

/**
 * One sideways row for each shelf. Shelf names run up the left and open the shelf's panel with [onShelf]. While books are picked, a tap on a
 * name moves them there. When large text would cut one of
 * them there, all of them stand above their books.
 */
@Composable
internal fun LibraryTab(
    ready: LibraryUiState.Ready,
    listState: LazyListState,
    actions: ShelfActions,
    moving: BookMoving,
    onNewShelf: () -> Unit,
    onShowList: () -> Unit,
    onAllShelves: () -> Unit,
    onShelf: (String) -> Unit,
    bottom: Dp = 0.dp,
) {
    val finished = stringResource(R.string.library_unshelved_finished)
    val rows = remember(ready.shelves, ready.unshelvedFinished, ready.coverRatios, finished) {
        fun row(key: String, name: String, books: List<LibraryBookItem>, shelf: NamedShelf?): ShelfRow {
            val row = BookRows.shelf(books.map { it.shape(ready.coverRatios) })
            return ShelfRow(key, name, books.zip(row.books, ::ShelvedBook), if (books.isEmpty()) EMPTY_HEIGHT else row.height, shelf)
        }
        ready.shelves.map { row(it.shelf.id, it.shelf.name, it.books, it) } +
            listOfNotNull(ready.unshelvedFinished.takeIf { it.isNotEmpty() }?.let { row("finished", finished, it, null) })
    }
    val copies = remember(ready.allBooks) { copyNumbers(ready.allBooks) }
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val nameStyle = shelfNameStyle()
    val namesAbove = remember(rows, density) {
        density.fontScale > 1f && rows.any {
            measurer.measure(it.name, nameStyle, softWrap = false, density = density).size.width > with(density) { it.height.dp.roundToPx() }
        }
    }
    val picking = moving.picking
    val nameWidth = if (picking) BLUE_NAME_WIDTH else NAME_WIDTH
    val first = if (namesAbove) BookRows.EDGE.dp else FIRST_BOOK - NAME_WIDTH
    SideEffect {
        moving.rows = rows
        moving.list = listState
        moving.emptyRowStart = (first + if (namesAbove) 0.dp else NAME_WIDTH).value
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().onPlaced { moving.listPlace = it }.movesBooks(moving, actions.onAbout, onAllShelves),
        contentPadding = PaddingValues(top = if (namesAbove) NAMES_TOP else BOOKS_TOP, bottom = BOOKS_BOTTOM + bottom + if (picking) PICKING_ROOM else 0.dp),
        verticalArrangement = Arrangement.spacedBy(BookRows.ROW_GAP.dp),
    ) {
        items(rows, key = { it.key }, contentType = { "shelf" }) { shelf ->
            val height = shelf.height.dp
            val rowState = rememberLazyListState()
            SideEffect { if (moving.rowStates[shelf.key] !== rowState) moving.rowStates[shelf.key] = rowState }
            // The carried book is in the reader's hand, so the others close up behind it.
            val gone = moving.leftOut(shelf.key)
            val spare by remember(moving, shelf.key) { derivedStateOf { moving.roomAtEnd(shelf.key) } }
            val books = if (gone == null) shelf.books else shelf.books.filter { it.id != gone }
            val moveHere = shelf.shelf?.shelf?.takeIf { picking }?.let { to -> { moving.movePicked(MoveTo.Shelf(to.id, to.name)) } }
            // The row of finished books on no shelf has no actions of its own.
            val open = shelf.shelf?.shelf?.id?.let { id -> { onShelf(id) } }
            // The books keep their place in the tree, so a shelf keeps its sideways position when the names move.
            Column {
                if (shelf.shelf == null) FinishedName(shelf.name, line = rows.size > 1)
                else if (namesAbove) {
                    val gap = if (shelf === rows.first()) NAMES_TOP else BookRows.ROW_GAP.dp
                    NameAbove(shelf.name, nameStyle, open, gap, moveHere)
                }
                Row(Modifier.fillMaxWidth().height(height)) {
                    if (!namesAbove && shelf.shelf != null) {
                        if (moveHere != null) BlueName(shelf.name, moveHere)
                        else ShelfName(shelf.name, open, Modifier.width(nameWidth), hiddenBelow = { listState.hiddenBelow(shelf.key) })
                    }
                    if (shelf.books.isEmpty()) {
                        Message(stringResource(R.string.library_shelf_empty), Modifier.align(Alignment.Bottom).padding(start = first, end = 28.dp))
                    } else {
                        LazyRow(
                            // Up to the side of the page also with few books, because [BookMoving] counts from there.
                            modifier = Modifier.fillMaxWidth(),
                            state = rowState,
                            contentPadding = PaddingValues(start = if (shelf.shelf == null) BookRows.EDGE.dp else first, end = (BookRows.EDGE + spare).dp),
                            horizontalArrangement = Arrangement.spacedBy(BookRows.GAP.dp),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            items(books, key = { it.id }, contentType = { "book" }) { book ->
                                Box(Modifier.height(height).makesRoom(moving, shelf.key, book.id), contentAlignment = Alignment.BottomStart) {
                                    val place = remember(shelf, book) { BookOnShelf(shelf.key, shelf.shelf?.shelf?.id, book) }
                                    ShelfBook(book.item, book.fit, copies[book.id], actions, moving, place)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (ready.shelves.isEmpty()) {
            item(key = "new-shelf") {
                NoShelves(rows.isEmpty(), onNewShelf, stringResource(R.string.books_show_list), onShowList)
            }
        }
    }
}

/** The finished books on no shelf are no shelf of the reader. A line parts them from the shelves, and their name lies above them. */
@Composable
private fun FinishedName(name: String, line: Boolean) {
    Column(Modifier.padding(start = BookRows.EDGE.dp)) {
        if (line) HairlineDivider(Modifier.padding(top = 10.dp, bottom = 20.dp))
        Row(Modifier.padding(end = BookRows.EDGE.dp, bottom = 12.dp).semantics(mergeDescendants = true) { heading() }) {
            Text(name, Modifier.alignByBaseline(), MaterialTheme.colorScheme.onSurfaceVariant, style = shelfNameStyle())
            Text(stringResource(R.string.library_on_no_shelf), Modifier.padding(start = 10.dp).alignByBaseline(), MaterialTheme.colorScheme.fact, style = ReaderType.ui(16.sp, 22.sp))
        }
    }
}

/** The covers and the plain list both show this while Library is empty, so no button moves when the view changes. */
@Composable
internal fun NoShelves(nothingFinished: Boolean, onNewShelf: () -> Unit, viewLabel: String, onChangeView: () -> Unit, side: Dp = 28.dp) {
    Column(Modifier.padding(horizontal = side)) {
        if (nothingFinished) Message(stringResource(R.string.books_library_empty), Modifier.padding(bottom = 8.dp))
        ActionTextButton(stringResource(R.string.library_new_shelf), onNewShelf, plus = true)
        ActionTextButton(viewLabel, onChangeView)
    }
}

@Composable
private fun Message(text: String, modifier: Modifier) {
    Text(text, modifier, MaterialTheme.colorScheme.onSurfaceVariant, style = ReaderType.ui(fontSize = 17.sp, lineHeight = 26.sp))
}

/** How much of a shelf is below the end of the list, in pixels. */
internal fun LazyListState.hiddenBelow(key: String): Int {
    val last = layoutInfo.visibleItemsInfo.lastOrNull()?.takeIf { it.key == key } ?: return 0
    return (last.offset + last.size - layoutInfo.viewportEndOffset).coerceAtLeast(0)
}

/**
 * Reads from the baseline upward. A name longer than its shelf is cut at the top, and TalkBack still reads all of it.
 * It moves up while the bottom of the shelf is out of sight, as long as the shelf has room for it, and keeps [NAME_CLEAR] from
 * the edge.
 */
@Composable
private fun ShelfName(name: String, onOpen: (() -> Unit)?, modifier: Modifier, hiddenBelow: () -> Int) {
    Box(
        modifier
            .fillMaxHeight()
            .then(if (onOpen == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.books_shelf_actions), onClick = onOpen))
            .semantics { heading() },
        contentAlignment = Alignment.BottomStart,
    ) {
        UpwardName(name, hiddenBelow)
    }
}

/** The name as a button in blue. It moves the picked books to its shelf. */
@Composable
private fun BlueName(name: String, onMove: () -> Unit) {
    Box(Modifier.width(BLUE_NAME_WIDTH).fillMaxHeight(), contentAlignment = AbsoluteAlignment.BottomLeft) {
        Box(
            Modifier
                .absolutePadding(left = 12.dp)
                .width(48.dp)
                .background(MaterialTheme.colorScheme.primary, BlueShape)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.moving_move_here), onClick = onMove)
                .heightIn(min = 64.dp)
                .padding(vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            UpwardName(name, hiddenBelow = { 0 }, color = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

/**
 * The same button, from left to right with 8 dp to its books. Its touch area is at least 48 dp high and reaches up into
 * [gap], so a short name takes no more room than its words.
 */
@Composable
private fun NameAbove(name: String, style: TextStyle, onOpen: (() -> Unit)?, gap: Dp, onMove: (() -> Unit)?) {
    val tap = onMove ?: onOpen
    Box(
        Modifier
            .padding(start = BookRows.EDGE.dp, end = BookRows.EDGE.dp, bottom = 8.dp)
            .layout { measurable, constraints ->
                val button = measurable.measure(constraints)
                val up = minOf(button[NameTop], gap.roundToPx())
                layout(button.width, button.height - up) { button.place(0, -up) }
            }
            .then(if (onMove != null) Modifier.background(MaterialTheme.colorScheme.primary, BlueShape) else Modifier)
            .then(
                if (tap == null) Modifier
                else Modifier.clickable(role = Role.Button, onClickLabel = stringResource(if (onMove != null) R.string.moving_move_here else R.string.books_shelf_actions), onClick = tap),
            )
            .semantics { heading() }
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .then(if (onMove != null) Modifier.padding(horizontal = 16.dp) else Modifier),
        contentAlignment = if (onMove != null) Alignment.CenterStart else Alignment.BottomStart,
    ) {
        Text(
            text = name,
            modifier = Modifier.layout { measurable, constraints ->
                val words = measurable.measure(constraints)
                layout(words.width, words.height, mapOf(NameTop to 0)) { words.place(0, 0) }
            },
            style = style,
            color = if (onMove != null) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun shelfNameStyle() = ReaderType.ui(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)

@Composable
internal fun UpwardName(name: String, hiddenBelow: () -> Int, over: Dp = 0.dp, color: Color = MaterialTheme.colorScheme.onSurface) {
    val scale = LocalDensity.current.fontScale
    // At normal text this sits at x = 11..33 inside a 44 dp band. Larger text uses the spare margin first so it never clips.
    val top = (11f - (scale - 1f).coerceAtLeast(0f) * 11f).coerceAtLeast(0f).dp
    Text(
        text = name,
        modifier = Modifier.readUpward(hiddenBelow, over).heightIn(min = 44.dp).padding(top = top),
        style = shelfNameStyle(),
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * Turns a line of text a quarter to the left. Its start is at the bottom, and it takes up the turned space. A long name may
 * stand [over] the top of its shelf by that much.
 */
private fun Modifier.readUpward(raisedBy: () -> Int, over: Dp) = layout { measurable, constraints ->
    val line = measurable.measure(Constraints(maxWidth = constraints.maxHeight + over.roundToPx(), maxHeight = constraints.maxWidth))
    val spare = (constraints.maxHeight - line.width).coerceAtLeast(0)
    val height = minOf(line.width, constraints.maxHeight)
    layout(line.height, height) {
        line.placeWithLayer((line.height - line.width) / 2, height - (line.width + line.height) / 2) {
            rotationZ = -90f
            // Read while drawing, so scrolling never measures the shelf again.
            translationY = -raisedBy().let { if (it <= spare) minOf(it + minOf(it, NAME_CLEAR.roundToPx()), spare) else 0 }.toFloat()
        }
    }
}
