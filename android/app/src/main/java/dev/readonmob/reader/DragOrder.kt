package dev.readonmob.reader

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.library.edgeSpeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val EDGE_ZONE = 56f

/** The fastest scroll while a row is held at an edge, in dp a second. */
private const val EDGE_SCROLL = 620f

/** Holds the order on the screen while a row of [list] is dragged. Letting go saves it once. Each row's key is its ID. */
@Stable
internal class DragOrder(private val saved: List<String>, private val list: LazyListState, private val haptics: ReaderHaptics, private val scope: CoroutineScope) {
    val ids = mutableStateListOf<String>().apply { addAll(saved) }
    var held by mutableStateOf<String?>(null)
        private set

    /** The finger, in pixels from the top of the list, and where on the row it took hold. */
    private var finger by mutableFloatStateOf(0f)
    private var grip = 0f

    fun take(id: String, at: Float) {
        val item = item(id) ?: return
        held = id
        grip = at
        finger = item.offset - list.layoutInfo.viewportStartOffset + at
        haptics.pickedUp()
    }

    fun move(by: Float) {
        finger += by
        settle()
    }

    /** How far the held row is from its place in the list. Read while drawing. */
    fun shift(id: String): Float {
        val item = item(id) ?: return 0f
        return if (held == id) finger - grip - (item.offset - list.layoutInfo.viewportStartOffset) else 0f
    }

    /** Calls [onMoved] with the row and its new place, unless it is back where it was. */
    fun drop(onMoved: (id: String, place: Int) -> Unit) {
        val id = held ?: return
        scope.launch {
            // A quick flick can end before the list has drawn its last move.
            repeat(2) { withFrameNanos { } }
            settle()
            held = null
            if (ids.toList() != saved) onMoved(id, ids.indexOf(id))
        }
    }

    /** Moves the held row past a neighbor once its middle is over that neighbor. */
    private fun settle() {
        val id = held ?: return
        val mine = item(id) ?: return
        val middle = mine.offset + shift(id) + mine.size / 2f
        val over = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key != id && it.key in ids && middle >= it.offset && middle < it.offset + it.size } ?: return
        val from = ids.indexOf(id)
        // The list has not shown the last move yet, so its positions are old.
        if (mine.index != from) return
        val to = ids.indexOf(over.key)
        // Without this the list would follow its first row to the new place.
        if (minOf(from, to) <= list.firstVisibleItemIndex) list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        ids.add(to, ids.removeAt(from))
        haptics.tick()
    }

    private fun item(id: String) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }

    suspend fun scrollAtEdges(density: Float) {
        var last = withFrameNanos { it }
        while (held != null) {
            val now = withFrameNanos { it }
            val height = list.layoutInfo.viewportSize.height.toFloat()
            val speed = edgeSpeed(finger, 0f, height, EDGE_ZONE * density)
            if (speed == 0f) {
                // Nothing to do until the finger moves again.
                val still = finger
                snapshotFlow { finger to held }.first { it.first != still || it.second == null }
                last = withFrameNanos { it }
            } else {
                list.scrollBy(speed * EDGE_SCROLL * density * (now - last) / 1_000_000_000f)
                settle()
                last = now
            }
        }
    }
}

@Composable
internal fun rememberDragOrder(saved: List<String>, list: LazyListState): DragOrder {
    val haptics = rememberReaderHaptics()
    val scope = rememberCoroutineScope()
    return remember(saved) { DragOrder(saved, list, haptics, scope) }
}

/** Scrolls the list while a row is held at its top or bottom. */
@Composable
internal fun ScrollAtEdges(order: DragOrder) {
    val density = LocalDensity.current.density
    if (order.held != null) LaunchedEffect(order, density) { order.scrollAtEdges(density) }
}
