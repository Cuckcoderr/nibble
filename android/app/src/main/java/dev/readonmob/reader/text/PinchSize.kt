package dev.readonmob.reader.text

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import dev.readonmob.reader.appearance.AppearanceStyle
import kotlin.math.abs
import kotlin.math.roundToInt

/** Two fingers that rest or scroll together move apart by less than this share. */
private const val PINCH_SLOP = 0.06f

/** The text size when a pinch that began at [start] has spread the fingers by [zoom]. It has the steps of Reading settings. */
internal fun pinchedSize(start: Int, zoom: Float): Int =
    (start * zoom).roundToInt().coerceIn(AppearanceStyle.MIN_FONT_SIZE, AppearanceStyle.MAX_FONT_SIZE)

/**
 * Two fingers change the text from its [size]. [onSize] gets each new step, and [onEnd] comes once when the fingers leave.
 * One finger is left to taps, scrolling and choosing words.
 */
@Composable
internal fun Modifier.pinchSizes(size: Int, enabled: () -> Boolean, onSize: (Int) -> Unit, onEnd: () -> Unit): Modifier {
    val may by rememberUpdatedState(enabled)
    val now by rememberUpdatedState(size)
    val step by rememberUpdatedState(onSize)
    val end by rememberUpdatedState(onEnd)
    return pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial)
            var zoom = 1f
            var start = 0
            var last = 0
            var pinching = false
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.count { it.pressed } >= 2 && (pinching || may())) {
                        zoom *= event.calculateZoom()
                        if (!pinching && abs(zoom - 1f) > PINCH_SLOP) {
                            pinching = true
                            start = now
                            last = now
                            zoom = 1f
                        }
                        val next = if (pinching) pinchedSize(start, zoom) else last
                        if (next != last) {
                            last = next
                            step(next)
                        }
                    }
                    if (pinching) event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            } finally {
                if (pinching) end()
            }
        }
    }
}
