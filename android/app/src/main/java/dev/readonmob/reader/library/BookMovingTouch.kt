package dev.readonmob.reader.library

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.ReaderMotion
import dev.readonmob.reader.rememberMotionSpec

/** A held book moves with the finger after this. A finger that rests shakes less. */
private val CARRY_AFTER = 16.dp

/** Two fingers that rest or scroll together change their distance by less than this share. */
private const val PINCH = 0.18f

/**
 * Holding a book and moving it carries the book. Holding it and letting go opens its own page with [onAbout]. Two fingers that
 * close show all shelves. Everything else is left to taps and scrolling.
 */
@Composable
internal fun Modifier.movesBooks(moving: BookMoving, onAbout: (String) -> Unit, onPinch: () -> Unit): Modifier {
    val about by rememberUpdatedState(onAbout)
    val pinch by rememberUpdatedState(onPinch)
    return pointerInput(moving) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial)
            if (moving.carrying) return@awaitEachGesture
            val book = if (moving.picking) null else moving.bookAt(down.position)
            if (book == null || !isHeld(down)) {
                if (!moving.picking) awaitPinch(closing = true) { pinch() }
                return@awaitEachGesture
            }
            moving.felt()
            var last = down.position
            var ended = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val finger = event.changes.firstOrNull { it.id == down.id }
                    event.changes.forEach { it.consume() }
                    if (finger == null) break
                    last = finger.position
                    if (!moving.carrying) {
                        if ((last - down.position).getDistance() >= CARRY_AFTER.toPx()) moving.take(book, down.position, last)
                    } else {
                        moving.follow(last)
                    }
                    if (!finger.pressed) {
                        ended = true
                        break
                    }
                }
            } finally {
                if (moving.carrying) if (ended) moving.drop() else moving.cancel()
            }
            if (ended && (last - down.position).getDistance() < CARRY_AFTER.toPx() && !moving.carrying) about(book.book.id)
        }
    }
}

/** Two fingers that open go back from all shelves, and two that close open them. */
@Composable
internal fun Modifier.pinches(closing: Boolean, onPinch: () -> Unit): Modifier {
    val pinch by rememberUpdatedState(onPinch)
    return pointerInput(closing) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial)
            awaitPinch(closing) { pinch() }
        }
    }
}

/** True once one finger has rested for as long as Android asks for a long press. */
private suspend fun AwaitPointerEventScope.isHeld(down: PointerInputChange): Boolean = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val finger = event.changes.firstOrNull { it.id == down.id }
        val moved = finger != null && (finger.position - down.position).getDistance() > viewConfiguration.touchSlop
        if (finger == null || !finger.pressed || moved || event.changes.count { it.pressed } > 1) break
    }
} == null

private suspend fun AwaitPointerEventScope.awaitPinch(closing: Boolean, onPinch: () -> Unit) {
    var zoom = 1f
    var done = false
    while (currentEvent.changes.any { it.pressed }) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        if (event.changes.count { it.pressed } >= 2) zoom *= event.calculateZoom()
        if (!done && (if (closing) zoom < 1f - PINCH else zoom > 1f + PINCH)) {
            done = true
            onPinch()
        }
        if (done) event.changes.forEach { it.consume() }
    }
}

/** Slides a book aside while another is carried over its shelf. It costs nothing at any other time. */
@Composable
internal fun Modifier.makesRoom(moving: BookMoving, row: String, bookId: String): Modifier {
    if (!moving.carrying) return this
    val aside by remember(moving, row, bookId) { derivedStateOf { moving.shift(row, bookId) } }
    val now = animateFloatAsState(aside, rememberMotionSpec(ReaderMotion.EXCERPT_EXPAND_MS), label = "aside")
    return graphicsLayer { translationX = now.value }
}
