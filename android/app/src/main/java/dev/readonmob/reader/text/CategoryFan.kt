package dev.readonmob.reader.text

import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.LocalBookFamily
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.SlipColors
import dev.readonmob.reader.WheelGeometry
import dev.readonmob.reader.WheelPens
import dev.readonmob.reader.WheelRing
import dev.readonmob.reader.at
import dev.readonmob.reader.canvasAngle
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.of
import dev.readonmob.reader.keepBackOff
import dev.readonmob.reader.rememberReaderHaptics
import dev.readonmob.reader.rememberWheelPens
import dev.readonmob.reader.ring
import dev.readonmob.reader.slice
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** The fan's ring, in dp from its middle. The Note button stands in the space inside it. */
internal object FanGeometry {
    const val INNER = 104f
    const val OUTER = 212f
    const val WORD = 158f
    const val EDGE = 4f

    /** The panel's height above the middle of the fan. */
    const val PANEL = 220f

    /** The middle stands this high, or on top of taller system buttons. */
    fun lift(bottomInset: Float): Float = maxOf(28f, bottomInset)

    fun ring(count: Int) = WheelRing(count, step = 20f, first = 0.7f, gap = 1.4f, visible = 90f)

    /**
     * Whether a drag that starts at [angle] on the ring goes down and out of the fan, and not along the ring. [inward] is its way
     * towards the side where the fan has its middle. A fan that [canTurn] no further keeps no drag down for itself.
     */
    fun goesOut(inward: Float, down: Float, angle: Float, canTurn: Boolean): Boolean {
        if (down <= 0f) return false
        if (!canTurn) return down > abs(inward)
        val at = Math.toRadians(angle.toDouble())
        val out = inward * cos(at) + down * sin(at)
        val along = down * cos(at) - inward * sin(at)
        return out * 1.2 >= abs(along)
    }

    /** The words at the side of the fan: the room under the lowest row, the icon, and the air kept to the fan, with room for the blue arc. */
    const val SIDE_BOTTOM = 4f
    const val SIDE_ICON = 24f
    private const val SIDE_AIR = 9f

    /** As in the picture. */
    val SIDE = SidePlace(space = 28f, gap = 12f, end = 28f)

    /**
     * Where the words stand so that each stays clear of the fan, in dp. [words] are their widths from the lowest row up, each
     * [line] high in a row [row] high, in a window [window] wide. The space at the side gets smaller first, then the gap. [SidePlace.end]
     * stops a row's touch area before the fan. Null when the words do not fit, so the panel is a list.
     */
    fun side(window: Float, words: List<Float>, row: Float, line: Float): SidePlace? {
        // What is left for the space at the side and the gap, in the tightest row.
        val room = words.withIndex().minOf { (index, width) ->
            val low = SIDE_BOTTOM + index * row + (row - line) / 2
            window - sqrt((OUTER * OUTER - low * low).coerceAtLeast(0f)) - SIDE_AIR - SIDE_ICON - width
        }
        val space = (room - SIDE.gap).coerceIn(8f, SIDE.space)
        val gap = minOf(room - space, SIDE.gap)
        return if (gap < 5f) null else SidePlace(space, gap, end = minOf(room - space - gap + SIDE_AIR, SIDE.end))
    }
}

/** The space at the screen's side, between icon and word, and after the word towards the fan. */
internal data class SidePlace(val space: Float, val gap: Float, val end: Float)

/**
 * The categories of a book as slices under the thumb. A tap chooses one, a hold renames it if [onRename] is there, and a drag along the arc turns
 * the fan. [newColor] is the color the next category gets, and null leaves + New out. A blue arc stands outside [currentId].
 */
@Composable
internal fun CategoryFan(
    categories: List<BookCategory>,
    currentId: String?,
    newColor: HighlightMarker?,
    dark: Boolean,
    leftHanded: Boolean,
    lift: Float,
    onChoose: (BookCategory) -> Unit,
    onRename: ((BookCategory) -> Unit)?,
    onNew: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val count = categories.size + if (newColor == null) 0 else 1
    val ring = remember(count) { FanGeometry.ring(count) }
    val current = categories.indexOfFirst { it.id == currentId }
    // Another number of slices starts a new fan, but a tap on a slice leaves it where it is.
    var turn by rememberSaveable(count) { mutableFloatStateOf(ring.showing(current.coerceAtLeast(0), 0f)) }
    var pressedSlice by remember(ring) { mutableIntStateOf(-1) }
    val latest by rememberUpdatedState(Triple(onChoose, onRename, onNew))
    val shown by rememberUpdatedState(categories)
    val haptics = rememberReaderHaptics()
    val reach = FanGeometry.OUTER + 12f
    Box(
        modifier
            .size(reach.dp, (reach + lift).dp)
            .keepBackOff(LocalDensity.current, lift, FanGeometry.INNER)
            // TalkBack gets the list in place of the fan.
            .clearAndSetSemantics { testTag = "category_fan" }
            .pointerInput(ring, leftHanded, lift) {
                val middle = Offset(if (leftHanded) 0f else size.width.toFloat(), size.height - lift.dp.toPx())
                fun polar(at: Offset) = WheelGeometry.polar((at.x - middle.x).toDp().value, (at.y - middle.y).toDp().value, leftHanded)
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val (radius, from) = polar(down.position)
                    if (radius < FanGeometry.INNER || radius > FanGeometry.OUTER + WheelGeometry.REACH) return@awaitEachGesture
                    down.consume()
                    val index = ring.at(from, turn)
                    pressedSlice = index ?: -1
                    val lifted = try {
                        withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            awaitStillOrLifted(down) { way -> FanGeometry.goesOut(if (leftHanded) -way.x else way.x, way.y, from, canTurn = turn < ring.maxTurn) }
                        }
                    } finally {
                        pressedSlice = -1
                    }
                    if (lifted == null) {
                        // Held in place. + New has no name to change.
                        val held = index?.let { shown.getOrNull(it) }
                        val rename = latest.second
                        if (held != null && rename != null) {
                            haptics.pickedUp()
                            rename(held)
                        }
                        waitForAllUp()
                    } else if (lifted == FanTouch.OUT) {
                        // The panel around the fan follows the finger from here.
                        return@awaitEachGesture
                    } else if (lifted == FanTouch.TAP) {
                        if (index != null) shown.getOrNull(index)?.let(latest.first) ?: latest.third()
                    } else {
                        var angle = from
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                            val next = polar(change.position).second
                            val before = ring.notch(turn)
                            turn = (turn - (next - angle)).coerceIn(0f, ring.maxTurn)
                            if (ring.notch(turn) != before) haptics.tick()
                            angle = next
                        }
                    }
                }
            },
    ) {
        val pens = rememberWheelPens(leftHanded, lift)
        val direction = if (leftHanded) 1f else -1f
        val pivot = TransformOrigin(if (leftHanded) 0f else 1f, reach / (reach + lift))
        val add = stringResource(R.string.fan_new)
        val book = LocalBookFamily.current
        val slices = remember(categories, newColor, dark, add) {
            categories.map { it.name to ReaderTokens.slip(it.color, dark) } + listOfNotNull(newColor?.let { add to ReaderTokens.slip(it, dark) })
        }
        // Drawn once and then turned as one layer.
        Spacer(
            Modifier
                .matchParentSize()
                .graphicsLayer {
                    rotationZ = turn * direction
                    transformOrigin = pivot
                }
                .drawWithCache { drawFan(pens, ring, slices, current, book) { pressedSlice } },
        )
    }
}

private enum class FanTouch { TAP, TURN, OUT }

/** What the finger does once it lifts or moves. A drag that [goesOut] is left to the panel, so none of it is taken here. */
private suspend fun AwaitPointerEventScope.awaitStillOrLifted(down: PointerInputChange, goesOut: (Offset) -> Boolean): FanTouch {
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == down.id } ?: return FanTouch.OUT
        if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) return FanTouch.OUT
        val way = change.position - down.position
        val moved = way.getDistance() > viewConfiguration.touchSlop
        if (moved && goesOut(way)) return FanTouch.OUT
        if (!change.pressed || moved) change.consume()
        if (!change.pressed) return FanTouch.TAP
        if (moved) return FanTouch.TURN
    }
}

private suspend fun AwaitPointerEventScope.waitForAllUp() {
    do {
        val event = awaitPointerEvent()
        event.changes.forEach { it.consume() }
    } while (event.changes.any { it.pressed })
}

private fun CacheDrawScope.drawFan(
    pens: WheelPens,
    ring: WheelRing,
    slices: List<Pair<String, SlipColors>>,
    current: Int,
    font: FontFamily,
    pressedSlice: () -> Int,
): DrawResult {
    class Slice(val name: String, val fill: Path, val edge: Path, val colors: SlipColors, val paint: TextPaint)
    val room = (FanGeometry.OUTER - FanGeometry.INNER - 14f).dp.toPx()
    val drawn = slices.mapIndexed { i, (name, colors) ->
        val paint = TextPaint(pens.paint(this, 17, colors.text, font)).apply { textAlign = Paint.Align.CENTER }
        Slice(
            name = TextUtils.ellipsize(name, paint, room, TextUtils.TruncateAt.END).toString(),
            fill = slice(pens, size, FanGeometry.INNER, FanGeometry.OUTER, ring.start(i), ring.end(i)),
            edge = slice(pens, size, FanGeometry.OUTER - FanGeometry.EDGE, FanGeometry.OUTER, ring.start(i), ring.end(i)),
            colors = colors,
            paint = paint,
        )
    }
    return onDrawBehind {
        val pressed = pressedSlice()
        drawn.forEachIndexed { i, item ->
            drawPath(item.fill, if (i == pressed) lerp(item.colors.fill, item.colors.text, 0.15f) else item.colors.fill)
            drawPath(item.edge, item.colors.line)
            if (i == current) {
                val oval = ring(pens, size, FanGeometry.OUTER + 6f)
                drawArc(
                    color = pens.mode.blue,
                    startAngle = pens.canvasAngle(ring.start(i)),
                    sweepAngle = pens.canvasAngle(ring.end(i)) - pens.canvasAngle(ring.start(i)),
                    useCenter = false,
                    topLeft = oval.topLeft,
                    size = oval.size,
                    style = Stroke(5.dp.toPx(), cap = StrokeCap.Round),
                )
            }
            val at = at(pens, size, FanGeometry.WORD, ring.middle(i))
            val native = drawContext.canvas.nativeCanvas
            native.save()
            native.rotate(if (pens.leftHanded) -ring.middle(i) else ring.middle(i), at.x, at.y)
            native.drawText(item.name, at.x, at.y - (item.paint.ascent() + item.paint.descent()) / 2, item.paint)
            native.restore()
        }
    }
}
