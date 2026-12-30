package dev.readonmob.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Views that stand side by side, such as the five tabs or Activity and Kept. The view under the finger moves with it, and the
 * one beside it is built when the swipe starts and not before. [beside] gives that view, or null where there is none. Then the
 * swipe is left to the views outside these. A strip inside that scrolls sideways keeps its own swipe, unless it stood at that
 * end when the finger came down.
 *
 * A change of [current] that is not a swipe shows at once. Only [current] takes touches and focus
 * and is read aloud. With [outermost] nothing outside these changes by a swipe. The
 * view [stays] is kept beside the screen while another one is open, so it comes back exactly as it was.
 */
@Composable
internal fun <T : Any> SwipeViews(
    current: T,
    beside: (view: T, step: Int) -> T?,
    onSwipe: (T) -> Unit,
    modifier: Modifier = Modifier,
    outermost: Boolean = false,
    stays: T? = null,
    content: @Composable (view: T, isActive: Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember { SwipeState(current, scope) }
    val still = rememberReducedMotion()
    val motionScale = LocalReaderMotionScale.current
    val density = LocalDensity.current.density
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val haptics = rememberReaderHaptics()
    Snapshot.withoutReadObservation { if (!state.holds(current)) state.show(current) }
    SideEffect {
        state.current = current
        state.beside = beside
        state.onSwipe = onSwipe
        state.onFar = haptics::farEnough
        state.still = still
        state.outermost = outermost
        state.motionScale = motionScale
        state.density = density
        state.rtl = rtl
    }

    Box(
        modifier
            .fillMaxSize()
            .onSizeChanged { state.width = it.width }
            .nestedScroll(state)
            .pointerInput(state) { with(state) { follow(first = false) } },
    ) {
        val shown = if (still) listOf(current) else listOfNotNull(state.page, state.neighbor)
        for (view in if (stays == null || stays in shown) shown else listOf(stays) + shown) key(view) {
            // One place for each view, also when it changes its part, so it keeps its scroll place.
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = if (view == stays && (if (still) view != current else !state.holds(view))) size.width * 2 else state.placeOf(view)
                    }
                    .then(if (view == current) Modifier else Modifier.blockInteractionAndSemantics()),
            ) { content(view, view == current) }
        }
    }
}

/** Views of one screen that change by a tap on their names. A sideways swipe is left to the five tabs around them. */
@Composable
internal fun <T : Any> TappedViews(current: T, modifier: Modifier = Modifier, content: @Composable (view: T, isActive: Boolean) -> Unit) =
    SwipeViews(current, { _, _ -> null }, {}, modifier, content = content)

/** [page] is the view the swipe started from, and [neighbor] the one that comes in beside it. */
@Stable
private class SwipeState<T : Any>(first: T, private val scope: CoroutineScope) : FingerDrag(vertical = false) {
    var page by mutableStateOf(first)
        private set
    var neighbor by mutableStateOf<T?>(null)
        private set
    private var place by mutableFloatStateOf(0f)
    private var side = 0
    private var settling: Job? = null

    // The newest values from the screen, for work that starts with a finger.
    var current = first
    var beside: (T, Int) -> T? = { _, _ -> null }
    var onSwipe: (T) -> Unit = {}
    var still = false
    var motionScale: Float? = null
    var density = 1f
    var rtl = false
    var width = 0

    override var outermost = false
    override val moving get() = place != 0f
    override val far get() = neighbor != null && SwipeRules.goesOn(place / density, 0f, width / density)
    override var onFar: () -> Unit = {}

    fun holds(view: T) = page == view || neighbor == view

    fun show(view: T) {
        settling?.cancel()
        page = view
        rest()
    }

    private fun rest() {
        neighbor = null
        place = 0f
    }

    fun placeOf(view: T): Float = when {
        still -> 0f
        view == neighbor -> place - if (place < 0) -width else width
        else -> place
    }

    /** The last swipe may still move. It ends at once, so the next one starts from a page that stands still. */
    private fun ready() {
        if (settling?.isActive != true) return
        settling?.cancel()
        page = current
        rest()
    }

    override fun canGo(distance: Float): Boolean {
        ready()
        return width > 0 && beside(page, SwipeRules.step(distance, rtl)) != null
    }

    override fun drag(by: Float) {
        val next = place + by
        if (neighbor == null) {
            side = if (next < 0) -1 else 1
            neighbor = beside(page, SwipeRules.step(next, rtl)) ?: return
        }
        place = if (side < 0) next.coerceIn(-width.toFloat(), 0f) else next.coerceIn(0f, width.toFloat())
    }

    override fun release(speed: Float) {
        val next = neighbor ?: return
        val on = SwipeRules.goesOn(place / density, speed / density, width / density)
        if (on) onSwipe(next)
        settling = scope.launch {
            val end = if (on) side * width.toFloat() else 0f
            Animatable(place).animateTo(end, ReaderMotion.tweenSpec(ReaderMotion.SHEET_ENTER_MS, reducedMotion = still, durationScaleOverride = motionScale)) {
                place = value
            }
            page = if (on) next else page
            rest()
        }
    }
}

/** For a view that is on its way in or out. */
internal fun Modifier.blockInteractionAndSemantics(): Modifier = this
    .fillMaxSize()
    .clearAndSetSemantics {}
    .focusProperties { canFocus = false }
    .pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
    }
