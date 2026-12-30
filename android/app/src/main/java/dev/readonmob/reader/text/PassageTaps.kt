package dev.readonmob.reader.text

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import dev.readonmob.reader.ReaderTokens

/**
 * Turns the passage on a tap at the thumb side, opens a mark on a tap on its words, and opens a picture on a tap on it
 * away from the thumb side. A long press or a drag is left to
 * the text. Nothing happens while words are chosen, so a tap that clears them never turns the passage. While a mark is
 * open, a tap anywhere only leaves it.
 */
@Composable
internal fun Modifier.passageTaps(
    edgeOnLeft: Boolean,
    canGoBack: Boolean,
    canGoForward: Boolean,
    hasSelection: () -> Boolean,
    openMark: () -> String?,
    onLeaveMark: () -> Unit,
    highlightAt: (Offset) -> String?,
    onHighlight: (String) -> Unit,
    pictureAt: (Offset) -> Boolean,
    onPicture: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
): Modifier {
    val selecting by rememberUpdatedState(hasSelection)
    val marking by rememberUpdatedState(openMark)
    val leaveMark by rememberUpdatedState(onLeaveMark)
    val findHighlight by rememberUpdatedState(highlightAt)
    val openHighlight by rememberUpdatedState(onHighlight)
    val onPictureAt by rememberUpdatedState(pictureAt)
    val openPicture by rememberUpdatedState(onPicture)
    val previous by rememberUpdatedState(onPrevious)
    val next by rememberUpdatedState(onNext)
    return pointerInput(edgeOnLeft, canGoBack, canGoForward) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (selecting()) return@awaitEachGesture
            val tapZoneWidth = maxOf(
                ReaderTokens.Spacing.minTapZoneWidth.toPx(),
                size.width * ReaderTokens.Spacing.tapZoneFraction,
            )
            val startsInNavZone = if (edgeOnLeft) down.position.x <= tapZoneWidth else down.position.x >= size.width - tapZoneWidth
            val open = marking()
            val leaves = open != null
            // Another mark waits until the open one is left. A second tap on the open one takes it away.
            val tappedHighlightId = findHighlight(down.position).takeIf { open == null || it == open }
            val opensPicture = !startsInNavZone && !leaves && onPictureAt(down.position)
            if (!startsInNavZone && tappedHighlightId == null && !leaves && !opensPicture) return@awaitEachGesture
            val tapped = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                var isTap = false
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                    if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                    if (change.changedToUp()) { isTap = true; break }
                }
                isTap
            }
            if (tapped != true) return@awaitEachGesture
            if (tappedHighlightId != null) {
                openHighlight(tappedHighlightId)
            } else if (leaves) {
                leaveMark()
            } else if (opensPicture) {
                openPicture()
            } else if (down.position.y < size.height / 2f) {
                if (canGoBack) previous()
            } else if (canGoForward) {
                next()
            }
        }
    }
}
