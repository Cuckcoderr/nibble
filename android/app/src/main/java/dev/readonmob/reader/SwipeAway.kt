package dev.readonmob.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A bar with a message that a swipe to either side takes away, as its cross does. */
@Composable
internal fun Modifier.swipeAway(onGone: () -> Unit): Modifier {
    val scope = rememberCoroutineScope()
    val drag = remember { AwayDrag(scope) }
    val still = rememberReducedMotion()
    val motionScale = LocalReaderMotionScale.current
    val density = LocalDensity.current.density
    val haptics = rememberReaderHaptics()
    SideEffect {
        drag.onGone = onGone
        drag.onFar = haptics::farEnough
        drag.still = still
        drag.motionScale = motionScale
        drag.density = density
    }
    return this
        .onSizeChanged { drag.width = it.width }
        .pointerInput(drag) { with(drag) { follow(first = false) } }
        .graphicsLayer {
            translationX = drag.place
            alpha = 1f - (abs(drag.place) / size.width.coerceAtLeast(1f)).coerceAtMost(1f)
        }
}

@Stable
private class AwayDrag(private val scope: CoroutineScope) : FingerDrag(vertical = false) {
    var place by mutableFloatStateOf(0f)
        private set
    private var settling: Job? = null
    var onGone: () -> Unit = {}
    override var onFar: () -> Unit = {}
    var still = false
    var motionScale: Float? = null
    var density = 1f
    var width = 0

    override val moving get() = place != 0f
    override val far get() = goes(0f)

    private fun goes(speed: Float) = SwipeRules.goesOn(place / density, speed / density, width / density)

    override fun canGo(distance: Float) = width > 0

    override fun drag(by: Float) {
        settling?.cancel()
        place += by
    }

    override fun release(speed: Float) {
        if (!moving) return
        val goes = goes(speed)
        settling = scope.launch {
            val end = if (goes) sign(place) * width else 0f
            Animatable(place).animateTo(end, ReaderMotion.tweenSpec(ReaderMotion.SHEET_EXIT_MS, reducedMotion = still, durationScaleOverride = motionScale)) { place = value }
            if (goes) onGone()
            // The bar stays for the next message.
            place = 0f
        }
    }
}

/** A drag on the results takes the keyboard away, so it covers none of them. */
@Composable
internal fun HideKeyboardOnDrag(list: LazyListState) {
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(list, keyboard) {
        list.interactionSource.interactions.collect { if (it is DragInteraction.Start) keyboard?.hide() }
    }
}

/** How long a bar with Undo stays. Android gives a reader who uses TalkBack or a switch more time. */
private const val UNDO_MILLIS = 2_000L

/** Takes a bar with Undo away after a short time. Another [shown] starts the time again. */
@Composable
internal fun LeavesByItself(shown: Any, onGone: () -> Unit) {
    val gone by rememberUpdatedState(onGone)
    val access = LocalAccessibilityManager.current
    LaunchedEffect(shown) {
        delay(access?.calculateRecommendedTimeoutMillis(UNDO_MILLIS, containsText = true, containsControls = true) ?: UNDO_MILLIS)
        gone()
    }
}
