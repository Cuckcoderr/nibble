package dev.readonmob.reader.notes

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.ReaderHaptics
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconMark
import dev.readonmob.reader.ReaderMotion
import dev.readonmob.reader.rememberMotionSpec
import dev.readonmob.reader.rememberReaderHaptics
import dev.readonmob.reader.rememberReducedMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val BIN_WIDTH = 84f
private const val BIN_HEIGHT = 92f

/** How far above or below the finger the bin stands, so a note is never on it from the start. */
private const val BIN_AWAY = 128f

/** The size of a note in the hand, so the bin and the list stay in view. */
private const val IN_HAND = 0.62f

/** The vibration goes on this often while a note is over the bin. */
private const val SHAKE_MS = 90L
private const val SHAKE_DEGREES = 7f

/** The note in the reader's hand, and the bin at the side of the page. Places are in pixels from the top left of the page. */
@Stable
internal class NoteBin(private val scope: CoroutineScope) {
    var key by mutableStateOf<Any?>(null)
        private set

    /** The note goes back to its place. */
    private var goesBack by mutableStateOf(false)
    private val back = Animatable(0f)
    private var start by mutableStateOf(Offset.Zero)
    private var finger by mutableStateOf(Offset.Zero)
    private var pivot by mutableStateOf(TransformOrigin.Center)
    var page: LayoutCoordinates? = null

    // The newest values from the screen.
    var density = 1f
    var leftHanded = false
    var haptics: ReaderHaptics? = null
    var settle: suspend (Animatable<Float, *>) -> Unit = { it.snapTo(1f) }

    val isOut: Boolean by derivedStateOf { key != null && !goesBack }

    /** The place of the bin. It stays there while the note moves. */
    val place: Rect by derivedStateOf {
        val size = page?.size
        val width = BIN_WIDTH * density
        val height = BIN_HEIGHT * density
        val away = BIN_AWAY * density
        val room = (size?.height ?: 0) - height
        val below = start.y + away - height / 2
        val top = if (below <= room) below else start.y - away - height / 2
        Rect(Offset(if (leftHanded) 0f else (size?.width ?: 0) - width, top.coerceIn(0f, room.coerceAtLeast(0f))), Size(width, height))
    }

    val isOver: Boolean by derivedStateOf { isOut && place.contains(finger) }

    fun take(row: Any, note: LayoutCoordinates, at: Offset) {
        val from = page?.takeIf { it.isAttached }?.localPositionOf(note, at) ?: return
        start = from
        finger = from
        pivot = TransformOrigin(at.x / note.size.width.coerceAtLeast(1), at.y / note.size.height.coerceAtLeast(1))
        goesBack = false
        key = row
        haptics?.pickedUp()
    }

    fun follow(note: LayoutCoordinates, at: Offset) {
        if (note.isAttached) finger = page?.takeIf { it.isAttached }?.localPositionOf(note, at) ?: finger
    }

    /** Lets the note go. True if it fell into the bin. */
    fun drop(): Boolean {
        if (isOver) {
            haptics?.done()
            key = null
            return true
        }
        putBack()
        return false
    }

    fun putBack() {
        if (!isOut) return
        goesBack = true
        val row = key
        scope.launch {
            try {
                back.snapTo(0f)
                settle(back)
            } finally {
                if (key == row && goesBack) {
                    key = null
                    goesBack = false
                }
            }
        }
    }

    /** From 0 in the hand to 1 in its place. Read while drawing. */
    fun home(): Float = if (goesBack) back.value else 0f
    fun moved(): Offset = (finger - start) * (1f - home())
    fun origin(): TransformOrigin = pivot
    fun felt() = haptics?.slide()
}

@Composable
internal fun rememberNoteBin(): NoteBin {
    val scope = rememberCoroutineScope()
    val bin = remember { NoteBin(scope) }
    val density = LocalDensity.current.density
    val leftHanded = LocalLeftHanded.current
    val haptics = rememberReaderHaptics()
    val spec = rememberMotionSpec<Float>(ReaderMotion.EXCERPT_EXPAND_MS)
    SideEffect {
        bin.density = density
        bin.leftHanded = leftHanded
        bin.haptics = haptics
        bin.settle = { it.animateTo(1f, spec) }
    }
    return bin
}

/** A page with notes. While one is held the bin stands at the side of the thumb. */
@Composable
internal fun NoteBinPage(bin: NoteBin, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.onPlaced { bin.page = it }) {
        content()
        if (bin.isOut) Bin(bin)
    }
}

/** It shakes and vibrates while a note is over it. TalkBack has an action by name in its place. */
@Composable
private fun Bin(bin: NoteBin) {
    val colors = MaterialTheme.colorScheme
    val still = rememberReducedMotion()
    val over = bin.isOver
    val slide = remember { Animatable(if (still) 0f else BIN_WIDTH) }
    val slideSpec = rememberMotionSpec<Float>(100)
    LaunchedEffect(Unit) { slide.animateTo(0f, slideSpec) }
    var shake by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(over) {
        var way = 1f
        while (over) {
            bin.felt()
            if (!still) shake = SHAKE_DEGREES * way
            way = -way
            delay(SHAKE_MS)
        }
        shake = 0f
    }
    val turned = animateFloatAsState(shake, rememberMotionSpec(SHAKE_MS.toInt()), label = "shake")
    val round = if (bin.leftHanded) AbsoluteRoundedCornerShape(topRight = 34.dp, bottomRight = 34.dp) else AbsoluteRoundedCornerShape(topLeft = 34.dp, bottomLeft = 34.dp)
    Box(Modifier.fillMaxSize().zIndex(1f)) {
        Box(
            Modifier
                .offset { bin.place.topLeft.let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }
                .graphicsLayer { translationX = slide.value.dp.toPx() * if (bin.leftHanded) -1 else 1 }
                .size(BIN_WIDTH.dp, BIN_HEIGHT.dp)
                .background(if (over) colors.error else colors.surfaceContainer, round),
            contentAlignment = Alignment.Center,
        ) {
            ReaderIconMark(ReaderIcon.BIN, Modifier.graphicsLayer { rotationZ = turned.value }, if (over) colors.onError else colors.error, size = 30.dp)
        }
    }
}

/** The held note leaves its place in the list, over the other notes. It costs nothing at any other time. */
@Composable
internal fun Modifier.leavesFor(bin: NoteBin, row: Any): Modifier {
    if (bin.key != row) return this
    val lifted = remember { Animatable(0f) }
    val spec = rememberMotionSpec<Float>(ReaderMotion.EXCERPT_EXPAND_MS)
    LaunchedEffect(row) { lifted.animateTo(1f, spec) }
    return zIndex(1f).graphicsLayer {
        val away = lifted.value * (1f - bin.home())
        val size = 1f - (1f - IN_HAND) * away
        val moved = bin.moved()
        transformOrigin = bin.origin()
        translationX = moved.x
        translationY = moved.y
        scaleX = size
        scaleY = size
        alpha = if (bin.isOver) 0.7f else 1f
    }
}

/**
 * A hold takes the note into the hand, and letting it go over the bin calls [onDelete]. Before the hold every movement belongs to
 * the list and the tabs. It belongs inside the note's own tap, so a button on the note keeps its touches.
 */
@Composable
internal fun Modifier.heldForBin(bin: NoteBin, row: Any, onDelete: () -> Unit): Modifier {
    val delete by rememberUpdatedState(onDelete)
    val here = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return onPlaced { here[0] = it }.pointerInput(bin, row) {
        awaitEachGesture {
            val down = awaitFirstDown()
            var way = Offset.Zero
            val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    val change = event.changes.find { it.id == down.id } ?: break
                    val by = change.positionChangeIgnoreConsumed()
                    way += by
                    // The note's own tap takes the first touch. Only a movement that something else takes ends the hold.
                    if (!change.pressed || (change.isConsumed && by != Offset.Zero) || event.changes.size > 1 || way.getDistance() > viewConfiguration.touchSlop) break
                }
            }
            val note = here[0]
            if (ended != null || note == null || bin.key != null) return@awaitEachGesture
            bin.take(row, note, down.position)
            var dropped = false
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.find { it.id == down.id } ?: break
                    bin.follow(note, change.position)
                    change.consume()
                    if (!change.pressed) {
                        dropped = true
                        break
                    }
                }
            } finally {
                if (!dropped) bin.putBack() else if (bin.drop()) delete()
            }
        }
    }
}
