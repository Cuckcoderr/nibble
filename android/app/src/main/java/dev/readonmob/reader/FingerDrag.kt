package dev.readonmob.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Something that follows one finger up and down or to the side. A list or a strip inside it scrolls first. What the list
 * leaves over counts only if the list stood at that end when the finger came down.
 */
internal abstract class FingerDrag(private val vertical: Boolean) : NestedScrollConnection {
    private var down = false
    private var listMoved = false
    private var fromList = false

    /** It stands beside its place. */
    protected abstract val moving: Boolean

    /** Lifting the finger now goes on. Each time a drag comes to this point, [onFar] is called once. */
    open val far: Boolean get() = false
    open val onFar: () -> Unit get() = {}
    private var wasFar = false

    private fun move(by: Float) {
        drag(by)
        val isFar = far
        if (isFar && !wasFar) onFar()
        wasFar = isFar
    }

    /** Nothing outside can take the drag, so one that goes nowhere ends here. It must not count as a tap on what is under it. */
    open val outermost get() = false

    abstract fun canGo(distance: Float): Boolean
    abstract fun drag(by: Float)

    /** The finger has left the screen with [speed] in pixels for each second. */
    protected abstract fun release(speed: Float)

    private val Offset.along get() = if (vertical) y else x
    private fun along(distance: Float) = if (vertical) Offset(0f, distance) else Offset(distance, 0f)

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (!down || !fromList || !moving || source != NestedScrollSource.UserInput) return Offset.Zero
        move(available.along)
        return along(available.along)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (!down || source != NestedScrollSource.UserInput) return Offset.Zero
        if (consumed.along != 0f) listMoved = true
        val rest = available.along
        if (rest == 0f || listMoved || (!moving && !canGo(rest))) return Offset.Zero
        fromList = true
        move(rest)
        return along(rest)
    }

    override suspend fun onPreFling(available: Velocity) = when {
        !fromList -> Velocity.Zero
        vertical -> Velocity(0f, available.y)
        else -> Velocity(available.x, 0f)
    }

    /** With [first] the drag comes before the gestures inside. */
    suspend fun PointerInputScope.follow(first: Boolean) = awaitEachGesture {
        val pass = if (first) PointerEventPass.Initial else PointerEventPass.Main
        val start = awaitFirstDown(requireUnconsumed = false, pass)
        down = true
        listMoved = false
        fromList = false
        wasFar = far
        val speed = VelocityTracker().apply { addPointerInputChange(start) }
        val slop = viewConfiguration.touchSlop
        var way = Offset.Zero
        var mine = false
        // A button under the finger takes only the first touch. The drag is still free.
        var given = false
        while (true) {
            val event = awaitPointerEvent(pass)
            val change = event.changes.find { it.id == start.id } ?: break
            speed.addPointerInputChange(change)
            if (!change.pressed) break
            if (mine) {
                move(change.positionChange().along)
                change.consume()
            } else if (!given) {
                way += change.positionChange()
                val distance = way.along
                val across = if (vertical) way.x else way.y
                if (change.isConsumed || event.changes.size > 1 || abs(across) > slop) {
                    given = true
                } else if (abs(distance) > slop) {
                    if (canGo(distance) || outermost) {
                        mine = true
                        change.consume()
                        move(distance - if (distance < 0) -slop else slop)
                    } else {
                        given = true
                    }
                }
            }
        }
        down = false
        val end = speed.calculateVelocity()
        release(if (vertical) end.y else end.x)
    }
}

/** A panel that a drag down closes. */
@Stable
internal class PanelDrag(private val scope: CoroutineScope) : FingerDrag(vertical = true) {
    private var place by mutableFloatStateOf(0f)
    private var settling: Job? = null

    // The newest values from the screen.
    var enabled = true
    var leaves = false
    var onClose: () -> Unit = {}
    var isOpen: () -> Boolean = { true }
    var still = false
    var motionScale: Float? = null
    var density = 1f
    var height = 0

    override val moving get() = place > 0f
    override val far get() = closes(0f)
    override var onFar: () -> Unit = {}

    private fun closes(speed: Float) = enabled && SwipeRules.goesOn(place / density, speed / density, minOf(height / density, FAR))

    override fun canGo(distance: Float) = enabled && distance > 0f

    override fun drag(by: Float) {
        settling?.cancel()
        place = (place + by).coerceIn(0f, height.toFloat())
    }

    /** A little further down with Android's Back gesture. */
    private var pulled by mutableFloatStateOf(0f)

    fun offset() = place + pulled

    fun pull(progress: Float) {
        pulled = if (still) 0f else progress * BACK_PULL * density
    }

    fun back() {
        settling?.cancel()
        place += pulled
        pulled = 0f
        settling = scope.launch { close() }
    }

    fun stand() {
        settling?.cancel()
        place = 0f
    }

    override fun release(speed: Float) {
        if (!moving) return
        val closes = closes(speed)
        settling = scope.launch {
            if (closes) {
                if (leaves) glide(height.toFloat(), ReaderMotion.SHEET_EXIT_MS)
                close()
            } else {
                glide(0f, ReaderMotion.SHEET_ENTER_MS)
            }
        }
    }

    private suspend fun close() {
        onClose()
        // A question about unsaved words, or the step before this one, needs the panel back.
        repeat(2) { withFrameNanos { } }
        if (isOpen()) glide(0f, ReaderMotion.SHEET_ENTER_MS)
    }

    private suspend fun glide(to: Float, ms: Int) {
        Animatable(place).animateTo(to, ReaderMotion.tweenSpec(ms, reducedMotion = still, durationScaleOverride = motionScale)) { place = value }
    }

    private companion object {
        /** A tall panel needs no longer drag than one of this height, in dp. */
        const val FAR = 400f
    }
}

/**
 * [onClose] is what Back does. A panel that has no movement of its own when it closes [leaves] with the finger first.
 * [isOpen] says whether it is still there after [onClose].
 */
@Composable
internal fun rememberPanelDrag(onClose: () -> Unit, enabled: Boolean = true, leaves: Boolean = false, isOpen: () -> Boolean = { true }): PanelDrag {
    val scope = rememberCoroutineScope()
    val drag = remember { PanelDrag(scope) }
    val still = rememberReducedMotion()
    val motionScale = LocalReaderMotionScale.current
    val density = LocalDensity.current.density
    val haptics = rememberReaderHaptics()
    SideEffect {
        drag.onFar = haptics::farEnough
        drag.enabled = enabled
        drag.leaves = leaves
        drag.onClose = onClose
        drag.isOpen = isOpen
        drag.still = still
        drag.motionScale = motionScale
        drag.density = density
    }
    val open = isOpen()
    LaunchedEffect(open) { if (open) drag.stand() }
    return drag
}

/** Follows the finger down and closes. With [first] the drag comes before the gestures inside. */
internal fun Modifier.dragDownToClose(drag: PanelDrag, first: Boolean = false): Modifier = this
    .onSizeChanged { drag.height = it.height }
    .nestedScroll(drag)
    .pointerInput(drag, first) { with(drag) { follow(first) } }
    .graphicsLayer { translationY = drag.offset() }
