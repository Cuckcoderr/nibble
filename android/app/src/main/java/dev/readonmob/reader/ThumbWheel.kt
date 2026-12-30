package dev.readonmob.reader

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One setting on the inner ring. [value] is the large word above the wheel. */
internal class WheelSetting(val id: String, val name: String, val value: String, val outer: WheelOuter)

/** What the outer ring shows while its setting is open. */
internal sealed interface WheelOuter {
    class Choices(
        val items: List<WheelChoice>,
        val chosenId: String?,
        val onChoose: (String) -> Unit,
    ) : WheelOuter

    /** [low] and [high] stand at the two ends, in letters of [lowSize] and [highSize]. */
    class Slider(
        val value: Int,
        val range: IntRange,
        val step: Int,
        val low: String,
        val high: String,
        val lowSize: Int = 15,
        val highSize: Int = 15,
        val onChange: (Int) -> Unit,
    ) : WheelOuter

    class Action(val label: String, val onRun: () -> Unit) : WheelOuter
}

/** Every choice has a [name]. [font] sets the name in its own letters. */
internal class WheelChoice(
    val id: String,
    val name: String,
    val colors: WheelColors? = null,
    val font: FontFamily? = null,
    val enabled: Boolean = true,
)

internal class WheelColors(val fill: Color, val ink: Color)

/**
 * Settings on two rings under the thumb. The inner ring opens a setting and the outer ring changes it. The caller owns
 * every value and decides what [action], the glass button, does. The wheel owns only how far each ring is turned.
 *
 * [asList] shows the same settings as named rows, for TalkBack, switches, a keyboard, large text and low windows. See
 * [prefersList].
 */
@Composable
internal fun ThumbWheel(
    settings: List<WheelSetting>,
    openId: String,
    onOpen: (String) -> Unit,
    action: String,
    onAction: () -> Unit,
    leftHanded: Boolean,
    asList: Boolean,
    modifier: Modifier = Modifier,
) {
    if (asList) {
        WheelList(settings, action, onAction, leftHanded, modifier)
        return
    }
    val open = settings.firstOrNull { it.id == openId } ?: settings.first()
    val thumbCorner = if (leftHanded) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight
    val density = LocalDensity.current
    val inset = WindowInsets.navigationBars.getBottom(density) / density.density
    val lift = WheelGeometry.lift(inset)
    Box(modifier) {
        Text(
            text = open.value,
            modifier = Modifier
                .align(if (leftHanded) AbsoluteAlignment.BottomRight else AbsoluteAlignment.BottomLeft)
                .padding(horizontal = 28.dp)
                .padding(bottom = (lift + WheelGeometry.VALUE_FOOT).dp),
            style = ReaderType.title(fontSize = 28.sp, lineHeight = 32.sp).copy(letterSpacing = (-0.5).sp),
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Rings(settings, open, onOpen, leftHanded, lift, Modifier.align(thumbCorner))
        WheelGlass(ReaderIcon.CHECK, action, onAction, lift.dp, Modifier.align(thumbCorner), leftHanded)
    }
}

/** True when rows serve the reader better than a wheel that needs a thumb on an arc. */
@Composable
internal fun prefersList(): Boolean {
    val configuration = LocalConfiguration.current
    if (configuration.fontScale > 1.5f || configuration.screenHeightDp < 480) return true
    if (LocalInputModeManager.current.inputMode == InputMode.Keyboard) return true
    val context = LocalContext.current
    return remember(context) {
        val manager = context.getSystemService(AccessibilityManager::class.java)
        manager.isTouchExplorationEnabled || manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS != 0 }
    }
}

/**
 * A drag along a ring starts at the edge of the screen, where Android would take it as Back. Android keeps Back off 200 dp of
 * an edge at most and counts from the bottom, so this asks only for the part above [inner], the start of the ring.
 */
internal fun Modifier.keepBackOff(density: Density, lift: Float, inner: Float): Modifier = systemGestureExclusion { place ->
    with(density) {
        val bottom = place.size.height - (lift + inner).dp.toPx()
        Rect(0f, (bottom - 200.dp.toPx()).coerceAtLeast(0f), place.size.width.toFloat(), bottom)
    }
}

private enum class Held { INNER, OUTER, SLIDER }

@Composable
private fun Rings(
    settings: List<WheelSetting>,
    open: WheelSetting,
    onOpen: (String) -> Unit,
    leftHanded: Boolean,
    lift: Float,
    modifier: Modifier,
) {
    val now by rememberUpdatedState(settings to open)
    val latestOnOpen by rememberUpdatedState(onOpen)
    val haptics = rememberReaderHaptics()
    val innerRing = remember(settings.size) { WheelGeometry.inner(settings.size) }
    val choices = open.outer as? WheelOuter.Choices
    val outerCount = choices?.items?.size ?: 1
    val outerRing = remember(outerCount) { WheelGeometry.outer(outerCount) }
    var innerTurn by rememberSaveable { mutableFloatStateOf(innerRing.showing(settings.indexOf(open), 0f)) }
    var outerTurn by rememberSaveable(open.id) {
        mutableFloatStateOf(outerRing.showing(choices?.items?.indexOfFirst { it.id == choices.chosenId }?.coerceAtLeast(0) ?: 0, 0f))
    }
    val reach = WheelGeometry.OUTER_END + 10f
    val direction = if (leftHanded) 1f else -1f
    val spoken = "${open.name}, ${open.value}"
    Box(
        modifier
            .size(reach.dp, (reach + lift).dp)
            .keepBackOff(LocalDensity.current, lift, WheelGeometry.INNER_START)
            .semantics { contentDescription = spoken }
            .pointerInput(innerRing, outerRing, leftHanded, lift) {
                val middleX = if (leftHanded) 0f else size.width.toFloat()
                val middleY = size.height - lift.dp.toPx()
                fun polar(at: Offset) = WheelGeometry.polar((at.x - middleX).toDp().value, (at.y - middleY).toDp().value, leftHanded)
                fun slide(slider: WheelOuter.Slider, at: Offset) {
                    val value = WheelGeometry.sliderValue(polar(at).second, slider.range, slider.step)
                    if (value != slider.value) {
                        haptics.slide()
                        slider.onChange(value)
                    }
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val (radius, startAngle) = polar(down.position)
                    val outer = now.second.outer
                    val held = when {
                        radius < WheelGeometry.INNER_START - WheelGeometry.REACH -> null
                        radius <= (WheelGeometry.INNER_END + WheelGeometry.OUTER_START) / 2 -> Held.INNER
                        outer is WheelOuter.Slider -> Held.SLIDER.takeIf { radius <= WheelGeometry.SLIDER + 26f }
                        radius <= WheelGeometry.OUTER_END + WheelGeometry.REACH -> Held.OUTER
                        else -> null
                    } ?: return@awaitEachGesture
                    down.consume()
                    if (held == Held.SLIDER) (outer as? WheelOuter.Slider)?.let { slide(it, down.position) }
                    var angle = startAngle
                    var turning = held == Held.SLIDER
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (change.changedToUp()) {
                            if (!turning) {
                                if (held == Held.INNER) {
                                    innerRing.at(startAngle, innerTurn)?.let { haptics.tick(); latestOnOpen(now.first[it].id) }
                                } else {
                                    when (val shown = now.second.outer) {
                                        is WheelOuter.Choices -> outerRing.at(startAngle, outerTurn)?.let { shown.items[it] }
                                            ?.takeIf { it.enabled }?.let { haptics.tick(); shown.onChoose(it.id) }
                                        is WheelOuter.Action -> shown.onRun()
                                        is WheelOuter.Slider -> Unit
                                    }
                                }
                            }
                            change.consume()
                            break
                        }
                        if (!turning && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) turning = true
                        if (turning) {
                            val next = polar(change.position).second
                            when (held) {
                                Held.SLIDER -> (now.second.outer as? WheelOuter.Slider)?.let { slide(it, change.position) }
                                Held.INNER -> {
                                    val before = innerRing.notch(innerTurn)
                                    innerTurn = (innerTurn - (next - angle)).coerceIn(0f, innerRing.maxTurn)
                                    if (innerRing.notch(innerTurn) != before) haptics.tick()
                                }
                                Held.OUTER -> {
                                    val before = outerRing.notch(outerTurn)
                                    outerTurn = (outerTurn - (next - angle)).coerceIn(0f, outerRing.maxTurn)
                                    if (outerRing.notch(outerTurn) != before) haptics.tick()
                                }
                            }
                            angle = next
                            change.consume()
                        }
                    }
                }
            },
    ) {
        val pivot = TransformOrigin(if (leftHanded) 0f else 1f, reach / (reach + lift))
        val pens = rememberWheelPens(leftHanded, lift)
        val names = settings.map { it.name }
        // Each ring is drawn once and then turned as one layer. A ring longer than a circle is drawn again as slices pass.
        Spacer(
            Modifier
                .matchParentSize()
                .graphicsLayer { rotationZ = innerTurn * direction; transformOrigin = pivot }
                .drawWithCache { drawInner(pens, innerRing, names, settings.indexOf(open)) },
        )
        val passed by remember(outerRing) { derivedStateOf { outerRing.passed(outerTurn) } }
        val turned = Modifier.matchParentSize().graphicsLayer { rotationZ = outerTurn * direction; transformOrigin = pivot }
        when (val outer = open.outer) {
            is WheelOuter.Choices -> {
                Spacer(turned.drawWithCache { drawChoices(pens, outerRing, outer, passed) })
            }
            is WheelOuter.Action -> Spacer(turned.drawWithCache { drawChoices(pens, outerRing, WheelOuter.Choices(listOf(WheelChoice("", outer.label)), null) {}, passed = 0) })
            is WheelOuter.Slider -> Spacer(Modifier.matchParentSize().drawBehind { drawSlider(pens, outer) })
        }
    }
}
