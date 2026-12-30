package dev.readonmob.reader.notes

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.R
import dev.readonmob.reader.profile.mode
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** A color as the wheel shows it: [hue] in degrees around it, [strength] from its middle to its edge, and [light] on the bar. */
internal data class WheelColor(val hue: Float, val strength: Float, val light: Float) {
    val argb: Int get() = Color.hsv(hue, strength, light).toArgb()

    /** The place in the list of color names that TalkBack reads. Zero is gray. */
    val nameIndex: Int get() = if (strength < 0.1f || light < 0.1f) 0 else 1 + HUE_ENDS.indexOfFirst { hue < it }.coerceAtLeast(0)

    /** Where the color stands, measured from the middle of a wheel of this [radius]. */
    fun place(radius: Float): Offset {
        val turn = Math.toRadians(hue.toDouble())
        return Offset((cos(turn) * strength * radius).toFloat(), (sin(turn) * strength * radius).toFloat())
    }

    /** The color under a finger. Outside the wheel it is the nearest one on the edge. */
    fun at(place: Offset, radius: Float): WheelColor {
        val turn = Math.toDegrees(atan2(place.y, place.x).toDouble()).toFloat()
        return copy(hue = (turn + 360f) % 360f, strength = min(1f, hypot(place.x, place.y) / radius))
    }

    companion object {
        /** The ends of red, orange, yellow, green, turquoise, blue, purple and pink. Above the last one it is red again. */
        private val HUE_ENDS = listOf(15f, 45f, 70f, 165f, 195f, 255f, 290f, 345f)

        fun of(argb: Int): WheelColor {
            val parts = FloatArray(3)
            android.graphics.Color.colorToHSV(argb, parts)
            return WheelColor(parts[0], parts[1], parts[2])
        }
    }
}

/** A wheel with every color and a bar that makes it lighter or darker. [onColor] follows the finger and [onDone] says that it was lifted. */
@Composable
internal fun ColorWheel(argb: Int, onColor: (Int) -> Unit, onDone: () -> Unit, wheel: Dp, leftHanded: Boolean, modifier: Modifier = Modifier) {
    // Black and gray have no hue of their own, so the wheel remembers where the finger was.
    var picked by remember { mutableStateOf(WheelColor.of(argb)) }
    val shown = if (picked.argb == argb) picked else WheelColor.of(argb)
    val latest by rememberUpdatedState(shown)
    fun pick(color: WheelColor) {
        picked = color
        onColor(color.argb)
    }
    val done by rememberUpdatedState(onDone)
    val change by rememberUpdatedState(::pick)
    fun set(color: WheelColor): Boolean {
        pick(color)
        onDone()
        return true
    }
    val line = MaterialTheme.colorScheme.mode.outline
    val page = MaterialTheme.colorScheme.background

    val disc = @Composable {
        val label = stringResource(R.string.color_wheel)
        val name = stringArrayResource(R.array.color_names)[shown.nameIndex]
        val stronger = stringResource(R.string.color_stronger)
        val paler = stringResource(R.string.color_paler)
        Spacer(
            Modifier.size(wheel).testTag("color_wheel").systemGestureExclusion()
                .semantics {
                    contentDescription = label
                    stateDescription = name
                    progressBarRangeInfo = ProgressBarRangeInfo(shown.hue, 0f..360f)
                    setProgress { set(shown.copy(hue = it.coerceIn(0f, 359.9f))) }
                    customActions = listOf(
                        CustomAccessibilityAction(stronger) { set(shown.copy(strength = min(1f, shown.strength + STEP))) },
                        CustomAccessibilityAction(paler) { set(shown.copy(strength = maxOf(0f, shown.strength - STEP))) },
                    )
                }
                .followFinger({ done() }) { place, size ->
                    val radius = min(size.width, size.height) / 2
                    change(latest.at(place - Offset(size.width / 2, size.height / 2), radius))
                }
                .drawWithCache {
                    val hues = Brush.sweepGradient((0..6).map { Color.hsv(it * 60f % 360f, 1f, 1f) })
                    val pale = Color.hsv(0f, 0f, 1f)
                    val middle = Brush.radialGradient(listOf(pale, pale.copy(alpha = 0f)))
                    onDrawBehind {
                        drawCircle(hues)
                        drawCircle(middle)
                        drawCircle(line, style = Stroke(1.dp.toPx()))
                    }
                }
                .drawBehind { drawKnob(center + shown.place(size.minDimension / 2), Color(shown.argb), page, line) },
        )
    }
    val bar = @Composable {
        val label = stringResource(R.string.color_light)
        Spacer(
            Modifier.size(LIGHT_BAR, wheel).testTag("color_light").systemGestureExclusion()
                .semantics {
                    contentDescription = label
                    stateDescription = "${(shown.light * 100).roundToInt()}%"
                    progressBarRangeInfo = ProgressBarRangeInfo(shown.light, 0f..1f)
                    setProgress { set(shown.copy(light = it.coerceIn(0f, 1f))) }
                }
                .followFinger({ done() }) { place, size ->
                    val end = size.width / 2
                    change(latest.copy(light = (1f - (place.y - end) / (size.height - 2 * end)).coerceIn(0f, 1f)))
                }
                .drawBehind {
                    val end = size.width / 2
                    val track = 14.dp.toPx()
                    val from = Offset((size.width - track) / 2, end - track / 2)
                    val room = Size(track, size.height - 2 * end + track)
                    val round = CornerRadius(track / 2)
                    val shades = Brush.verticalGradient(
                        listOf(Color(shown.copy(light = 1f).argb), Color(shown.copy(light = 0f).argb)), end, size.height - end,
                    )
                    drawRoundRect(shades, from, room, round)
                    drawRoundRect(line, from, room, round, Stroke(1.dp.toPx()))
                    drawKnob(Offset(size.width / 2, end + (1f - shown.light) * (size.height - 2 * end)), Color(shown.argb), page, line)
                },
        )
    }
    Row(modifier, Arrangement.spacedBy(WHEEL_GAP)) {
        if (leftHanded) bar() else disc()
        if (leftHanded) disc() else bar()
    }
}

/** The chosen color in a ring of the page's own color, with a thin line, so that it shows on every color. */
private fun DrawScope.drawKnob(at: Offset, color: Color, page: Color, line: Color) {
    drawCircle(line, 15.dp.toPx(), at)
    drawCircle(page, 14.dp.toPx(), at)
    drawCircle(color, 11.dp.toPx(), at)
}

/** Reports the first touch and every move, and then once that the finger is gone. */
private fun Modifier.followFinger(onLift: () -> Unit, onPlace: (Offset, Size) -> Unit) = pointerInput(Unit) {
    val room = Size(size.width.toFloat(), size.height.toFloat())
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        onPlace(down.position, room)
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) {
                change.consume()
                break
            }
            onPlace(change.position, room)
            change.consume()
        }
        onLift()
    }
}

internal val LIGHT_BAR = 44.dp
internal val WHEEL_GAP = 12.dp
private const val STEP = 0.1f
