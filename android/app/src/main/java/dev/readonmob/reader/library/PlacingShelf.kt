package dev.readonmob.reader.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.StandingBook
import dev.readonmob.reader.coverLook
import dev.readonmob.reader.data.LibraryBookItem
import java.io.File
import kotlin.math.roundToInt

/** Books are a little smaller here than in the Library, so more shelves fit above the carried book. */
internal const val PLACING_SCALE = 100f / 122f

/** Where the first book stands. */
private const val FIRST = 62f
private const val ROW_START = 46f
internal const val PLACING_GAP = 30f
private const val LANDED_START = 54f
private const val LANDED_END = 70f

private const val BAR_HEIGHT = 62f
private const val HOT_BAR_HEIGHT = 120f
private const val TOUCH = 48f

/** How much of a row's right side the End place covers. */
internal const val END_COVERS = 62f
private const val END_HEIGHT = 100f

/** The middle of the gap in front of a book, measured from the start of the book's place in the row. */
internal fun gapMiddle(first: Boolean): Float = if (first) FIRST - ROW_START - 10.5f else PLACING_GAP / 2

/** One shelf with a gap before each book and an End place that stays put while the books scroll under it. */
@Composable
internal fun PlacingShelf(
    shelf: NamedShelf,
    books: List<LibraryBookItem>,
    row: BookRow,
    rowState: LazyListState,
    coverFile: (String) -> File,
    hotTarget: () -> PlaceTarget?,
    hiddenBelow: () -> Int,
    onPlace: (PlaceTarget) -> Unit,
) {
    val id = shelf.shelf.id
    val height = shelfHeight(books, row)
    Box(Modifier.fillMaxWidth().height(height.dp)) {
        SideName(shelf.shelf.name, hiddenBelow)
        if (books.isEmpty()) {
            Text(
                text = stringResource(R.string.library_shelf_empty),
                modifier = Modifier.align(Alignment.BottomStart).padding(start = FIRST.dp, end = 90.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp),
            )
        } else {
            LazyRow(
                // As wide as the shelf also with one or two books. PlacingDrag measures the gaps from its right side.
                modifier = Modifier.fillMaxWidth().padding(start = ROW_START.dp),
                state = rowState,
                contentPadding = PaddingValues(end = (END_COVERS + 24).dp),
            ) {
                itemsIndexed(books, key = { _, item -> item.book.id }, contentType = { _, _ -> "book" }) { i, item ->
                    val lead = if (i == 0) FIRST - ROW_START else PLACING_GAP
                    Box(Modifier.width((lead + row.books[i].span).dp).height(height.dp), contentAlignment = Alignment.BottomEnd) {
                        PlacingBook(item, row.books[i], coverFile)
                        Gap(
                            name = stringResource(R.string.place_gap_before, item.book.title, shelf.shelf.name),
                            target = PlaceTarget(id, item.book.id),
                            middle = gapMiddle(i == 0),
                            first = i == 0,
                            hotTarget = hotTarget,
                            onPlace = onPlace,
                        )
                    }
                }
            }
        }
        EndPlace(shelf.shelf.name, PlaceTarget(id, null), hotTarget, onPlace, Modifier.align(Alignment.BottomEnd))
    }
}

/** The same shelf once the book stands on it, scrolled to the book, which has a blue outline. */
@Composable
internal fun LandedShelf(shelf: NamedShelf, row: BookRow, placedAt: Int?, screenWidth: Float, coverFile: (String) -> File, hiddenBelow: () -> Int) {
    val height = shelfHeight(shelf.books, row)
    val outline = MaterialTheme.colorScheme.primary
    val density = LocalDensity.current.density
    // The row opens at the book, so it never shows another place first.
    val rowState = remember(placedAt, screenWidth) {
        val from = placedAt?.let {
            landedRow(row.books.map { book -> book.span }, it, BookRows.GAP, FIRST - LANDED_START, screenWidth - LANDED_START, LANDED_END)
        }
        LazyListState(from?.index ?: 0, ((from?.offset ?: 0f) * density).roundToInt())
    }
    Box(Modifier.fillMaxWidth().height(height.dp)) {
        SideName(shelf.shelf.name, hiddenBelow)
        LazyRow(
            modifier = Modifier.padding(start = LANDED_START.dp),
            state = rowState,
            contentPadding = PaddingValues(start = (FIRST - LANDED_START).dp, end = LANDED_END.dp),
            horizontalArrangement = Arrangement.spacedBy(BookRows.GAP.dp),
        ) {
            itemsIndexed(shelf.books, key = { _, item -> item.book.id }, contentType = { _, _ -> "book" }) { i, item ->
                Box(Modifier.height(height.dp), contentAlignment = Alignment.BottomStart) {
                    val placed = if (i != placedAt) Modifier else Modifier.drawBehind {
                        val out = 5.75.dp.toPx()
                        drawRoundRect(
                            color = outline,
                            topLeft = Offset(-out, -out),
                            size = Size(size.width + 2 * out, size.height + 2 * out),
                            cornerRadius = CornerRadius(7.75.dp.toPx()),
                            style = Stroke(2.5.dp.toPx()),
                        )
                    }
                    PlacingBook(item, row.books[i], coverFile, placed.semantics { contentDescription = item.book.title })
                }
            }
        }
    }
}

private fun shelfHeight(books: List<LibraryBookItem>, row: BookRow): Float =
    if (books.isEmpty()) maxOf(EMPTY_HEIGHT * PLACING_SCALE, END_HEIGHT) else maxOf(row.height, END_HEIGHT)

@Composable
private fun SideName(name: String, hiddenBelow: () -> Int) {
    Box(Modifier.width(52.dp).fillMaxHeight().semantics { heading() }, contentAlignment = Alignment.BottomStart) {
        UpwardName(name, hiddenBelow, over = 22.dp)
    }
}

@Composable
private fun PlacingBook(item: LibraryBookItem, fit: Hardcover.Fit, coverFile: (String) -> File, modifier: Modifier = Modifier) {
    val book = item.book
    StandingBook(remember(book.id) { coverFile(book.id) }, book.id, book.title, book.author, remember(item) { item.coverLook() }, fit, modifier)
}

/** A thin blue bar with a finger's width around it. It grows while a finger or the carried book is on it. */
@Composable
private fun Gap(name: String, target: PlaceTarget, middle: Float, first: Boolean, hotTarget: () -> PlaceTarget?, onPlace: (PlaceTarget) -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val carried by remember(target) { derivedStateOf { hotTarget() == target } }
    val blue = MaterialTheme.colorScheme.primary
    // The first gap stands at the edge of the row, so its room for a finger lies to the right.
    val before = if (first) middle else TOUCH / 2
    Box(Modifier.fillMaxWidth().fillMaxHeight()) {
        Box(
            Modifier
                .offset(x = (middle - before).dp)
                .width(TOUCH.dp)
                .fillMaxHeight()
                .clickable(interactionSource = touch, indication = null, role = Role.Button) { onPlace(target) }
                .semantics { contentDescription = name }
                .drawBehind {
                    val hot = pressed || carried
                    val bar = Size((if (hot) 6 else 3).dp.toPx(), minOf(size.height, (if (hot) HOT_BAR_HEIGHT else BAR_HEIGHT).dp.toPx()))
                    drawRoundRect(
                        color = blue,
                        topLeft = Offset(before.dp.toPx() - bar.width / 2, size.height - bar.height),
                        size = bar,
                        cornerRadius = CornerRadius(3.dp.toPx()),
                        alpha = if (hot) 1f else 0.45f,
                    )
                },
        )
    }
}

@Composable
private fun EndPlace(shelfName: String, target: PlaceTarget, hotTarget: () -> PlaceTarget?, onPlace: (PlaceTarget) -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val carried by remember(target) { derivedStateOf { hotTarget() == target } }
    val hot = pressed || carried
    val name = stringResource(R.string.place_end_of, shelfName)
    val content = if (hot) colors.onPrimary else colors.onTertiaryContainer
    Box(modifier.width(74.dp).fillMaxHeight()) {
        // Books fade out before they reach the End place.
        Box(
            Modifier.fillMaxWidth().fillMaxHeight().drawBehind {
                val over = 6.dp.toPx()
                val fade = Brush.horizontalGradient(0f to colors.background.copy(alpha = 0f), 0.24f to colors.background)
                drawRect(fade, Offset(0f, -over), Size(size.width, size.height + 2 * over))
            },
        )
        Column(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp)
                .width(50.dp)
                .height(END_HEIGHT.dp)
                .background(if (hot) colors.primary else colors.tertiaryContainer, EndShape)
                .clickable(interactionSource = touch, indication = null, role = Role.Button) { onPlace(target) }
                .semantics(mergeDescendants = true) { contentDescription = name }
                .padding(end = 3.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // The place keeps its size, so its word does too. TalkBack reads the full name.
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            Text("+", color = content, style = ReaderType.ui((24 / scale).sp, (26 / scale).sp).fullLines())
            Text(
                text = stringResource(R.string.place_end),
                color = content,
                maxLines = 1,
                softWrap = false,
                style = ReaderType.ui((15 / scale).sp, (20 / scale).sp, FontWeight.Medium).fullLines(),
            )
        }
    }
}

private val EndShape = RoundedCornerShape(topStart = 4.dp, topEnd = 25.dp, bottomEnd = 25.dp, bottomStart = 4.dp)
