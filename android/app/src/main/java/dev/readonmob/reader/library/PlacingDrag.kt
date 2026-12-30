package dev.readonmob.reader.library

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.flow.first

private const val EDGE_ZONE = 44f

/** The fastest scroll while a book is held at an edge, in dp a second. */
private const val EDGE_SCROLL = 620f

/** Knows which gap is under the finger. Positions are in pixels from the top left of the screen. */
@Stable
internal class PlacingDrag(val shelves: LazyListState, private val density: Float) {
    private val rows = HashMap<String, LazyListState>()

    /** Each shelf keeps its sideways place while it is off the screen. */
    fun row(shelfId: String): LazyListState = rows.getOrPut(shelfId) { LazyListState() }

    /** Null while nothing is carried. */
    var finger by mutableStateOf<Offset?>(null)
    var listTop by mutableFloatStateOf(0f)

    /** The list starts beside the phone's buttons when they stand at the left. */
    var listLeft by mutableFloatStateOf(0f)

    /** The panel is below the list, so the list only scrolls down once the book has been over it. */
    private var reachedShelves = false

    val target: PlaceTarget? by derivedStateOf { finger?.let(::targetAt) }

    private fun shelfAt(y: Float): Pair<String, IntRange>? {
        val info = shelves.layoutInfo
        if (y < listTop || y > listTop + info.viewportSize.height) return null
        val slack = BookRows.ROW_GAP / 2 * density
        for (item in info.visibleItemsInfo) {
            val key = item.key as? String ?: continue
            if (key !in rows) continue
            val top = listTop + item.offset - info.viewportStartOffset
            if (y >= top - slack && y < top + item.size + slack) return key to (top.toInt()..(top + item.size).toInt())
        }
        return null
    }

    private fun targetAt(at: Offset): PlaceTarget? {
        val shelf = shelfAt(at.y)?.first ?: return null
        val info = row(shelf).layoutInfo
        val x = at.x - listLeft
        val books = info.visibleItemsInfo
        if (books.isEmpty() || x >= shelves.layoutInfo.viewportSize.width - END_COVERS * density) return PlaceTarget(shelf, null)
        val start = shelves.layoutInfo.viewportSize.width - info.viewportSize.width - info.viewportStartOffset
        val spots = books.map { GapSpot(start + it.offset + gapMiddle(it.index == 0) * density, it.key as String) }.toMutableList()
        books.last().takeIf { it.index == info.totalItemsCount - 1 }
            ?.let { spots += GapSpot(start + it.offset + it.size + PLACING_GAP / 2 * density, null) }
        return PlaceTarget(shelf, nearestGap(x, spots)?.before)
    }

    suspend fun scrollAtEdges() {
        reachedShelves = false
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val step = EDGE_SCROLL * density * (now - last) / 1_000_000_000f
            last = now
            val at = finger ?: return
            val zone = EDGE_ZONE * density
            val bottom = listTop + shelves.layoutInfo.viewportSize.height
            if (at.y < bottom - zone) reachedShelves = true
            val down = edgeSpeed(at.y, listTop, bottom, zone)
            if (down < 0 || (down > 0 && reachedShelves)) shelves.scrollBy(down * step)
            val shelf = shelfAt(at.y)?.first
            val across = if (shelf == null) 0f else edgeSpeed(at.x - listLeft, ROW_EDGE * density, shelves.layoutInfo.viewportSize.width - END_COVERS * density, zone / 2)
            // Over the End place the row stands still.
            if (shelf != null && across != 0f && target?.before != null) row(shelf).scrollBy(across * step)
            if (down == 0f && across == 0f) {
                // Nothing to do until the finger moves again.
                snapshotFlow { finger }.first { it != at }
                last = withFrameNanos { it }
            }
        }
    }

    private companion object {
        const val ROW_EDGE = 46f
    }
}

@Composable
internal fun ScrollWhileCarrying(drag: PlacingDrag) {
    val carrying by remember(drag) { derivedStateOf { drag.finger != null } }
    if (carrying) LaunchedEffect(drag) { drag.scrollAtEdges() }
}
