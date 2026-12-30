package dev.readonmob.reader.library

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.ReaderHaptics
import dev.readonmob.reader.ReaderMotion
import dev.readonmob.reader.data.BookMove
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.data.placed
import dev.readonmob.reader.rememberMotionSpec
import dev.readonmob.reader.rememberReaderHaptics
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val EDGE_ZONE = 56f
private const val SIDE_ZONE = 28f

/** The fastest scroll while a book is held at an edge, in dp a second. */
private const val EDGE_SCROLL = 620f

/** The library normally shows a stored move at once. This is only for a move that could not be stored. */
private const val STORED_BY = 600L

/** A book of a shelf with its size. */
internal class ShelvedBook(val item: LibraryBookItem, val fit: Hardcover.Fit) {
    val id: String get() = item.book.id
}

/** One row of Library. [shelf] is null for the finished books that stand on no shelf. */
internal class ShelfRow(val key: String, val name: String, val books: List<ShelvedBook>, val height: Float, val shelf: NamedShelf?)

/** A book on one shelf. The same book can stand on others. */
internal data class BookOnShelf(val row: String, val shelfId: String?, val book: ShelvedBook) {
    val key: Pair<String, String> get() = row to book.id
    val move: BookMove get() = BookMove(book.id, shelfId)
}

/** The buttons a book can be dropped on. */
internal enum class DropButton { PICK_MORE, NEW_SHELF, TAKE_OFF }

/** The gap in front of the book [before] in one row, or at its end. */
internal data class RowGap(val row: String, val before: String?)

/** A book in sight, as far as the choice of a gap needs it. */
internal data class BookSpan(val id: String, val left: Float, val width: Float)

/**
 * The gap for a book whose left side is at [left]: the place where it would move the least. So the room is always under the book in
 * the hand. [ids] are all books of the row, [seen] are those in sight, and [between] is the space from one book to the next. The
 * [carried] book itself is never a place.
 */
internal fun gapAt(left: Float, seen: List<BookSpan>, ids: List<String>, carried: String, between: Float): String? {
    val others = seen.filter { it.id != carried }
    val last = others.lastOrNull() ?: return null
    val nearest = others.minBy { abs(left - it.left) }
    if (abs(left - nearest.left) <= abs(left - (last.left + last.width + between))) return nearest.id
    return ids.drop(ids.indexOf(last.id) + 1).firstOrNull { it != carried }
}

/** Everything about books that leave their place in Library: the one in the hand, and those that were picked. */
@Stable
internal class BookMoving(
    val mover: BookMover?,
    private val haptics: ReaderHaptics,
    private val scope: CoroutineScope,
    private val density: Float,
    private val settle: suspend (Animatable<Float, *>) -> Unit,
) {
    /** What LibraryTab shows now. It sets these. */
    var rows by mutableStateOf(emptyList<ShelfRow>())
    var list by mutableStateOf<LazyListState?>(null)
    val rowStates = mutableStateMapOf<String, LazyListState>()

    var listPlace: LayoutCoordinates? = null

    /** The top left of the list and of the page that the carried book is drawn on, in the window. */
    var listAt by mutableStateOf(Offset.Zero)
        private set
    var pageAt by mutableStateOf(Offset.Zero)
    val buttons = mutableStateMapOf<DropButton, Rect>()

    var carried by mutableStateOf<BookOnShelf?>(null)
        private set
    private var finger by mutableStateOf(Offset.Zero)
    private var grip = Offset.Zero
    private var landingAt by mutableStateOf<RowGap?>(null)
    private val landing = Animatable(0f)
    private var armed = false

    val carrying: Boolean by derivedStateOf { carried != null }

    /** True from the drop until the shelf shows the book. */
    val isLanding: Boolean get() = landingAt != null

    val picked = mutableStateListOf<BookOnShelf>()
    var picking by mutableStateOf(false)
        private set

    /** Books that wait for the name of their new shelf. */
    var naming by mutableStateOf<List<BookMove>?>(null)
        private set

    val button: DropButton? by derivedStateOf {
        if (carried == null || isLanding) null else buttons.entries.firstOrNull { it.value.contains(finger + listAt) }?.key
    }

    val gap: RowGap? by derivedStateOf {
        landingAt ?: carried?.let { if (button != null) null else gapUnder(finger, it) }
    }

    // ---- where things are ----

    private fun row(key: String) = rows.firstOrNull { it.key == key }

    /** The top and bottom of a row, from the top of the list. */
    private fun band(key: String): ClosedFloatingPointRange<Float>? {
        val info = list?.layoutInfo ?: return null
        val item = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return null
        val top = (item.offset - info.viewportStartOffset).toFloat()
        return top..top + item.size
    }

    private fun rowUnder(y: Float): ShelfRow? {
        val slack = BookRows.ROW_GAP / 2 * density
        return rows.firstOrNull { row -> band(row.key)?.let { y >= it.start - slack && y < it.endInclusive + slack } == true }
    }

    /** Where the books of a row stand, from the left of the list. */
    private fun spans(key: String): List<BookSpan> {
        val books = rowStates[key]?.layoutInfo ?: return emptyList()
        val start = rowLeft(key) - books.viewportStartOffset
        return books.visibleItemsInfo.mapNotNull { item -> (item.key as? String)?.let { BookSpan(it, start + item.offset, item.size.toFloat()) } }
    }

    private fun rowLeft(key: String): Float =
        (list?.layoutInfo?.viewportSize?.width ?: 0).toFloat() - (rowStates[key]?.layoutInfo?.viewportSize?.width ?: 0)

    fun bookAt(at: Offset): BookOnShelf? {
        val row = rowUnder(at.y) ?: return null
        val bottom = band(row.key)?.endInclusive ?: return null
        val span = spans(row.key).firstOrNull { at.x >= it.left && at.x < it.left + it.width } ?: return null
        val book = row.books.firstOrNull { it.id == span.id } ?: return null
        return BookOnShelf(row.key, row.shelf?.shelf?.id, book).takeIf { at.y <= bottom && at.y >= bottom - book.fit.height * density }
    }

    /** The finished books on no shelf only change places with each other. The button takes a book off its shelf. */
    private fun gapUnder(at: Offset, book: BookOnShelf): RowGap? {
        val height = list?.layoutInfo?.viewportSize?.height ?: return null
        if (at.y < 0 || at.y > height) return null
        val row = rowUnder(at.y)?.takeIf { it.shelf != null || it.key == book.row } ?: return null
        return RowGap(row.key, gapAt(at.x - grip.x, spans(row.key), row.books.map { it.id }, book.book.id, BookRows.GAP * density))
    }

    /** The room that opens for the carried book, from the top left of the list. Null while its row is out of sight. */
    fun gapRoom(): Rect? {
        val at = gap ?: return null
        val fit = carried?.book?.fit ?: return null
        val bottom = band(at.row)?.endInclusive ?: return null
        val books = spans(at.row).filter { it.id != carried?.book?.id }
        val left = books.firstOrNull { it.id == at.before }?.left
            ?: books.lastOrNull()?.let { it.left + it.width + BookRows.GAP * density } ?: (emptyRowStart * density)
        return Rect(Offset(left, bottom - fit.height * density), Size(fit.span * density, fit.height * density))
    }

    /** Where the first book stands on a shelf without any, from the left of the list in dp. */
    var emptyRowStart = 0f

    /** How far a book moves aside for the carried one, in pixels. */
    fun shift(row: String, bookId: String): Float {
        val at = gap?.takeIf { it.row == row && it.before != null } ?: return 0f
        val span = carried?.book?.fit?.span ?: return 0f
        val books = row(row)?.books ?: return 0f
        val before = books.indexOfFirst { it.id == at.before }
        val mine = books.indexOfFirst { it.id == bookId }
        return if (before in 0..mine) (span + BookRows.GAP) * density else 0f
    }

    /** The room at the end of a row in dp while a book is over it. Without it the last books could not be scrolled into view. */
    fun roomAtEnd(row: String): Float = if (gap?.row == row) (carried?.book?.fit?.span ?: 0f) + BookRows.GAP else 0f

    /** The book that a row leaves out, because it is in the hand or on its way there. */
    fun leftOut(row: String): String? = carried?.takeIf { it.row == row || landingAt?.row == row }?.book?.id

    /** The top left of the carried book on its page. Read while drawing. */
    fun carriedAt(): Offset {
        val held = finger - grip
        val place = if (landing.value > 0f) gapRoom()?.topLeft ?: held else held
        return held + (place - held) * landing.value + listAt - pageAt
    }

    /** From 1 in the hand to 0 on the shelf. */
    fun lifted(): Float = 1f - landing.value

    // ---- the hand ----

    fun take(book: BookOnShelf, from: Offset, at: Offset) {
        val room = spans(book.row).firstOrNull { it.id == book.book.id }
        val bottom = band(book.row)?.endInclusive
        grip = if (room == null || bottom == null) Offset.Zero else Offset(from.x - room.left, from.y - bottom + book.book.fit.height * density)
        finger = at
        listAt = listPlace?.takeIf { it.isAttached }?.positionInRoot() ?: Offset.Zero
        armed = false
        carried = book
    }

    fun follow(at: Offset) {
        finger = at
    }

    fun felt() = haptics.pickedUp()

    /** Lets the book go where it is. */
    fun drop() {
        val book = carried ?: return
        val at = gap
        val to = at?.let { row(it.row) }
        when (button) {
            DropButton.PICK_MORE -> pick(book)
            DropButton.NEW_SHELF -> naming = listOf(book.move)
            DropButton.TAKE_OFF -> if (book.shelfId != null) mover?.move(listOf(book.move), MoveTo.OffShelf)
            null -> {
                if (to == null || at == home(book)) return land(book, home(book)) {}
                val shelf = to.shelf?.shelf
                val goal = if (shelf != null) MoveTo.Shelf(shelf.id, shelf.name, at.before)
                else MoveTo.Finished(to.name, to.books.map { it.id }.placed(book.book.id, at.before).orEmpty())
                return land(book, at) { mover?.move(listOf(book.move), goal) }
            }
        }
        carried = null
    }

    /** Another finger or a call came in between. The book goes back. */
    fun cancel() {
        val book = carried ?: return
        if (!isLanding) land(book, home(book)) {}
    }

    private fun home(book: BookOnShelf): RowGap {
        val ids = row(book.row)?.books.orEmpty().map { it.id }
        return RowGap(book.row, ids.getOrNull(ids.indexOf(book.book.id) + 1))
    }

    private fun land(book: BookOnShelf, at: RowGap, store: () -> Unit) {
        val moved = at != home(book)
        landingAt = at
        scope.launch {
            try {
                val comesIn = launch { showWhole(at.row) }
                if (gapRoom() != null) settle(landing)
                comesIn.join()
                val shown = rows
                store()
                if (moved) withTimeoutOrNull(STORED_BY) { snapshotFlow { rows }.first { it !== shown } }
            } finally {
                // A row holds on to its first book in sight. A book that comes in before that one would stand outside the page.
                rowStates[at.row]?.let { it.requestScrollToItem(it.firstVisibleItemIndex, it.firstVisibleItemScrollOffset) }
                carried = null
                landingAt = null
                landing.snapTo(0f)
            }
        }
    }

    /** A place that is half outside the page comes in, with the book on its way to it. */
    private suspend fun showWhole(row: String) {
        val books = rowStates[row] ?: return
        val right = gapRoom()?.right ?: return
        val outside = right + BookRows.EDGE * density - (list?.layoutInfo?.viewportSize?.width ?: return)
        if (outside > 0f) books.animateScrollBy(outside)
    }

    // ---- picking ----

    fun isPicked(row: String, bookId: String): Boolean = picked.any { it.row == row && it.book.id == bookId }

    fun pick(book: BookOnShelf) {
        picking = true
        if (picked.none { it.key == book.key }) picked += book
    }

    fun toggle(book: BookOnShelf) {
        haptics.tick()
        if (!picked.removeAll { it.key == book.key }) picked += book
    }

    fun stopPicking() {
        picking = false
        picked.clear()
    }

    fun movePicked(to: MoveTo) {
        mover?.move(picked.map { it.move }, to)
        stopPicking()
    }

    fun nameShelfForPicked() {
        naming = picked.map { it.move }
    }

    fun name(shelf: String?) {
        val books = naming ?: return
        naming = null
        if (shelf == null) return
        mover?.move(books, MoveTo.NewShelf(shelf))
        stopPicking()
    }

    /** Library went away, so nothing stays in the hand. */
    fun leave() {
        carried = null
        stopPicking()
    }

    // ---- the edges ----

    suspend fun feelGaps() = snapshotFlow { (if (isLanding) null else gap) to button }.drop(1).collect { (gap, button) -> if (gap != null || button != null) haptics.tick() }

    suspend fun scrollAtEdges() {
        var last = withFrameNanos { it }
        while (carrying && !isLanding) {
            val now = withFrameNanos { it }
            val step = EDGE_SCROLL * density * (now - last) / 1_000_000_000f
            last = now
            val shelves = list ?: return
            val at = finger
            val size = shelves.layoutInfo.viewportSize
            val zone = EDGE_ZONE * density
            // A book taken at an edge does not run away with the page before the finger has left that edge.
            if (at.y > zone && at.y < size.height - zone) armed = true
            val down = if (!armed || button != null || at.y < 0 || at.y > size.height) 0f else edgeSpeed(at.y, 0f, size.height.toFloat(), zone)
            if (down != 0f) shelves.scrollBy(down * step)
            // An empty shelf has no list to scroll.
            val books = gap?.row?.let { key -> rowStates[key].takeIf { spans(key).isNotEmpty() } }
            val across = if (books == null) 0f else edgeSpeed(at.x, rowLeft(gap?.row.orEmpty()), size.width.toFloat(), SIDE_ZONE * density)
            if (across != 0f) books?.scrollBy(across * step)
            if (down == 0f && across == 0f) {
                // Nothing to do until the finger moves again.
                snapshotFlow { finger to (carrying && !isLanding) }.first { it.first != at || !it.second }
                last = withFrameNanos { it }
            }
        }
    }
}

@Composable
internal fun rememberBookMoving(mover: BookMover? = null): BookMoving {
    val haptics = rememberReaderHaptics()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density
    val spec = rememberMotionSpec<Float>(ReaderMotion.EXCERPT_EXPAND_MS)
    return remember(mover, haptics, scope, density, spec) { BookMoving(mover, haptics, scope, density) { it.animateTo(1f, spec) } }
}

@Composable
internal fun WhileCarrying(moving: BookMoving) {
    if (!moving.carrying) return
    LaunchedEffect(moving) { moving.scrollAtEdges() }
    LaunchedEffect(moving) { moving.feelGaps() }
}
