package dev.readonmob.reader.text

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.ReaderMotion
import dev.readonmob.reader.data.of
import dev.readonmob.reader.rememberMotionSpec

/** How far the page moves up, so that words ending at [bottom] stand [gap] above a panel that starts at [panelTop]. */
internal fun pageLift(bottom: Float?, panelTop: Float, gap: Float): Float =
    if (bottom == null) 0f else (bottom + gap - panelTop).coerceAtLeast(0f)

/**
 * Moves the drawing of the page up while a panel would cover the chosen words. It is no scrolling, so the saved place and the
 * reading credit stay as they are. The page waits for [settled], which is the moment the finger lifts.
 */
@Composable
internal fun rememberPageLift(open: Boolean, settled: Boolean, bounds: Rect?, panelHeight: Int): () -> Int {
    val lift = remember { Animatable(0f) }
    val words by rememberUpdatedState(bounds)
    val spec = rememberMotionSpec<Float>(ReaderMotion.SHEET_ENTER_MS)
    val window = LocalWindowInfo.current.containerSize.height
    val gap = with(LocalDensity.current) { 24.dp.toPx() }
    LaunchedEffect(open, settled, panelHeight, window) {
        if (!open) {
            lift.animateTo(0f, spec)
        } else if (settled && panelHeight > 0) {
            // The words were measured where they stand now, which includes the lift so far.
            lift.animateTo(pageLift(words?.bottom?.plus(lift.value), (window - panelHeight).toFloat(), gap), spec)
        }
    }
    return { lift.value.toInt() }
}
