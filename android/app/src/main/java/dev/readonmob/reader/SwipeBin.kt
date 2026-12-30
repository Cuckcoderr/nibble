package dev.readonmob.reader

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** How far a row moves to show its bin. */
private const val BIN_ROOM = 56f

/** The rows of one list that a swipe opens to their bin. One is open at a time. */
@Stable
internal class BinRows(private val scope: CoroutineScope) {
    /** The row that stands beside its place. */
    var key by mutableStateOf<Any?>(null)
        private set
    var isOpen by mutableStateOf(false)
        private set
    private var place by mutableFloatStateOf(0f)
    private var dragged = false
    private var settling: Job? = null

    // The newest values from the screen.
    var still = false
    var motionScale: Float? = null
    var density = 1f
    var rtl = false
    var onFar: () -> Unit = {}
    var onDeleted: () -> Unit = {}

    private val room get() = BIN_ROOM * density
    private val openPlace get() = if (rtl) room else -room

    fun placeOf(row: Any): Float = if (key == row) place else 0f

    fun shown(): Float = abs(place) / room

    fun isFar(row: Any) = key == row && SwipeRules.goesOn(place, 0f, room)

    /** Only a swipe toward the start opens a closed row. The other way belongs to the views around the list. */
    fun canGo(row: Any, distance: Float): Boolean {
        if (key == row && place != 0f) return true
        if ((distance < 0) == rtl) return false
        settling?.cancel()
        key = row
        isOpen = false
        place = 0f
        return true
    }

    fun drag(row: Any, by: Float) {
        if (key != row) return
        settling?.cancel()
        dragged = true
        place = (place + by).coerceIn(minOf(openPlace, 0f), maxOf(openPlace, 0f))
    }

    fun release(row: Any, speed: Float) {
        if (key != row || !dragged) return
        dragged = false
        val from = if (isOpen) openPlace else 0f
        val turns = SwipeRules.goesOn((place - from) / density, speed / density, BIN_ROOM)
        settle(open = isOpen != turns)
    }

    fun close() {
        if (key != null) settle(open = false)
    }

    /** The row is on its way out of the list. */
    fun forget() {
        settling?.cancel()
        key = null
        isOpen = false
        place = 0f
    }

    private fun settle(open: Boolean) {
        settling?.cancel()
        isOpen = open
        settling = scope.launch {
            val spec = ReaderMotion.tweenSpec<Float>(ReaderMotion.SHEET_ENTER_MS, reducedMotion = still, durationScaleOverride = motionScale)
            Animatable(place).animateTo(if (open) openPlace else 0f, spec) { place = value }
            if (!open) key = null
        }
    }
}

/** A scroll of [list] and Back close the open row. */
@Composable
internal fun rememberBinRows(list: ScrollableState): BinRows {
    val scope = rememberCoroutineScope()
    val rows = remember { BinRows(scope) }
    val still = rememberReducedMotion()
    val motionScale = LocalReaderMotionScale.current
    val density = LocalDensity.current.density
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val haptics = rememberReaderHaptics()
    SideEffect {
        rows.still = still
        rows.motionScale = motionScale
        rows.density = density
        rows.rtl = rtl
        rows.onFar = haptics::farEnough
        rows.onDeleted = haptics::done
    }
    CloseBin(rows)
    LaunchedEffect(rows, list) { snapshotFlow { list.isScrollInProgress }.collect { if (it) rows.close() } }
    return rows
}

/** On its own, so an open row does not draw the whole list again. */
@Composable
private fun CloseBin(rows: BinRows) = BackHandler(enabled = rows.isOpen) { rows.close() }

private class RowDrag(private val rows: BinRows, private val row: Any) : FingerDrag(vertical = false) {
    override val moving get() = rows.placeOf(row) != 0f
    override val far get() = rows.isFar(row)
    override val onFar get() = rows.onFar
    override fun canGo(distance: Float) = rows.canGo(row, distance)
    override fun drag(by: Float) = rows.drag(row, by)
    override fun release(speed: Float) = rows.release(row, speed)
}

/**
 * A row that a swipe moves aside to show its bin. The swipe alone never deletes, however long it is. A tap on the row closes
 * it again. [binEnd] is the room after the bin, and [below] the room under the words that belongs to the row. A row that [asks] first is not gone yet. TalkBack does not
 * swipe, so the row needs an action of its own with the same name.
 */
@Composable
internal fun BinRow(
    rows: BinRows,
    row: Any,
    label: String,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    binEnd: Dp = 15.dp,
    below: Dp = 0.dp,
    asks: Boolean = false,
    content: @Composable () -> Unit,
) {
    val drag = remember(rows, row) { RowDrag(rows, row) }
    val beside = rows.key == row
    Box(
        modifier
            .then(if (beside) Modifier.clipToBounds() else Modifier)
            .pointerInput(drag) { with(drag) { follow(first = false) } },
        propagateMinConstraints = true,
    ) {
        if (beside) {
            Box(Modifier.matchParentSize().padding(end = binEnd, bottom = below).graphicsLayer { alpha = rows.shown() }, Alignment.CenterEnd) {
                ReaderIconButton(
                    icon = ReaderIcon.BIN,
                    contentDescription = label,
                    onClick = {
                        rows.forget()
                        onDelete()
                        if (!asks) rows.onDeleted()
                    },
                    tint = MaterialTheme.colorScheme.error,
                    iconSize = 24.dp,
                )
            }
        }
        Box(Modifier.offset { IntOffset(rows.placeOf(row).roundToInt(), 0) }, propagateMinConstraints = true) { content() }
        if (beside && rows.isOpen) {
            Box(Modifier.matchParentSize().padding(end = BIN_ROOM.dp).pointerInput(rows) { detectTapGestures { rows.close() } })
        }
    }
}
