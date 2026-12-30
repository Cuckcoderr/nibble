package dev.readonmob.reader.profile

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.FingerDrag
import dev.readonmob.reader.ReaderMotion
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.SwipeRules
import dev.readonmob.reader.rememberReaderHaptics
import dev.readonmob.reader.rememberReducedMotion
import java.time.LocalDate
import java.time.format.TextStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.ceil

/** The drawn squares: 14.6 wide, one every 17.6, under a line of month names. */
private val SQUARE = 14.6.dp
private val PITCH = 17.6.dp
private val NAMES = 24.dp
private val NAME_BASE = 16.dp
private val LETTERS_END = 46.5.dp

/** The ring around a day reaches this far past its square, so the drawing has this much room on both sides. */
private val RING = 3.dp
internal val HEAT_MAP_HEIGHT = NAMES + PITCH * 7

/** Where each day of a year stands. Weeks are columns and Monday is the top row. */
internal class HeatGrid(year: Int, private val last: Long) {
    private val first = LocalDate.of(year, 1, 1).toEpochDay()
    private val monday = first - LocalDate.ofEpochDay(first).dayOfWeek.value + 1
    val weeks = ((last - monday) / 7 + 1).toInt()

    fun day(week: Int, weekday: Int): Long? = dayOrNull(monday + week * 7L + weekday)

    private fun dayOrNull(day: Long) = day.takeIf { it in first..last }

    /** The day under a finger. The nearest one answers, because a square is smaller than a fingertip. */
    fun nearest(week: Int, weekday: Int): Long = (monday + week.coerceIn(0, weeks - 1) * 7L + weekday.coerceIn(0, 6)).coerceIn(first, last)

    /** The month whose name stands over this week, from January as 0. A month that begins on a Friday or later has it over its first whole week. */
    fun monthNamed(week: Int): Int? =
        (-3..3).firstNotNullOfOrNull { row -> dayOrNull(monday + week * 7L + row)?.let(LocalDate::ofEpochDay)?.takeIf { it.dayOfMonth == 1 } }?.let { it.monthValue - 1 }
}

/**
 * A year of reading days in one drawing. It opens at the newest week and scrolls sideways under the still weekday letters.
 * TalkBack gets it as one item, and [listAction] opens the same days as a list.
 */
@Composable
internal fun HeatMap(
    activity: YearActivity,
    chosen: Long,
    onChoose: (Long) -> Unit,
    words: ProfileWords,
    spoken: String,
    listAction: String,
    onList: () -> Unit,
    modifier: Modifier = Modifier,
    onYearBefore: (() -> Unit)? = null,
) {
    val grid = remember(activity.year, activity.lastDay) { HeatGrid(activity.year, activity.lastDay) }
    val times = remember(activity.days) { activity.days.associate { it.day to it.millis } }
    val colors = MaterialTheme.colorScheme
    val heat = colors.mode.heat
    val measurer = rememberTextMeasurer()
    val style = ReaderType.ui(fontSize = 13.sp, color = colors.fact)
    val choose by rememberUpdatedState(onChoose)
    Box(
        modifier.fillMaxWidth().height(HEAT_MAP_HEIGHT).clearAndSetSemantics {
            contentDescription = spoken
            customActions = listOf(CustomAccessibilityAction(listAction) { onList(); true })
        },
    ) {
        key(activity.year) {
            val scroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(Int.MAX_VALUE) }
            // The room on the left shows only at the start of the year. Farther on it would show a strip of the week before.
            val room = with(LocalDensity.current) { RING.toPx() }
            val cut by remember(scroll, room) { derivedStateOf { scroll.value.toFloat().coerceAtMost(room) } }
            Box(
                Modifier.padding(start = LETTERS_END - RING).fillMaxWidth().pullsYearBefore(scroll, onYearBefore)
                    .drawWithContent {
                        val pitch = PITCH.toPx()
                        val firstWeek = ceil((scroll.value - RING.toPx()) / pitch).coerceAtLeast(0f)
                        val firstSquare = RING.toPx() + firstWeek * pitch - scroll.value
                        val clipStart = (firstSquare - RING.toPx()).coerceAtLeast(cut)
                        clipRect(left = clipStart) { this@drawWithContent.drawContent() }
                    }
                    .horizontalScroll(scroll),
            ) {
                Box(
                    Modifier
                        .padding(end = 28.dp - RING)
                        .size(PITCH * grid.weeks - (PITCH - SQUARE) + RING * 2, HEAT_MAP_HEIGHT)
                        .pointerInput(grid) {
                            detectTapGestures { at ->
                                val pitch = PITCH.toPx()
                                val gap = (PITCH - SQUARE).toPx() / 2
                                choose(grid.nearest(((at.x - RING.toPx() + gap) / pitch).toInt(), ((at.y - NAMES.toPx() + gap) / pitch).toInt()))
                            }
                        }
                        // Hundreds of squares are drawn once into a picture, and a swipe only moves the picture.
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithCache {
                            val names = (0 until grid.weeks).mapNotNull { week ->
                                grid.monthNamed(week)?.let { week to measurer.measure(words.month(it, TextStyle.FULL_STANDALONE), style, maxLines = 1) }
                            }
                            onDrawBehind {
                                translate(left = RING.toPx()) {
                                    val pitch = PITCH.toPx()
                                    val firstWeek = ceil((scroll.value - RING.toPx()) / pitch).coerceAtLeast(0f)
                                    val minX = firstWeek * pitch
                                    val right = scroll.value.toFloat() + size.width - scroll.maxValue
                                    names.forEach { (week, name) ->
                                        val x = pitch * week
                                        if (x >= minX && x + RING.toPx() + name.size.width <= right) {
                                            textAt(name, x, NAME_BASE.toPx())
                                        }
                                    }
                                    squares(grid, times, activity.firstDay, heat)
                                    ring(grid, chosen, colors.onSurface)
                                }
                            }
                        },
                )
            }
        }
        WeekdayLetters(words, style.copy(color = colors.fact), Modifier.width(LETTERS_END))
    }
}

/** At the start of the year one more swipe the same way opens the year before. */
@Composable
private fun Modifier.pullsYearBefore(scroll: ScrollState, onYearBefore: (() -> Unit)?): Modifier {
    val scope = rememberCoroutineScope()
    val pull = remember(scroll) { YearPull(scroll, scope) }
    val still = rememberReducedMotion()
    val density = LocalDensity.current.density
    val haptics = rememberReaderHaptics()
    SideEffect {
        pull.onYearBefore = onYearBefore
        pull.onFar = haptics::farEnough
        pull.still = still
        pull.density = density
    }
    return nestedScroll(pull).pointerInput(pull) { with(pull) { follow(first = false) } }.graphicsLayer { translationX = pull.place }
}

private class YearPull(private val scroll: ScrollState, private val scope: CoroutineScope) : FingerDrag(vertical = false) {
    var place by mutableFloatStateOf(0f)
        private set
    private var settling: Job? = null
    var onYearBefore: (() -> Unit)? = null
    override var onFar: () -> Unit = {}
    var still = false
    var density = 1f

    override val moving get() = place > 0f
    override val far get() = SwipeRules.goesOn(place / density, 0f, PULL)

    override fun canGo(distance: Float) = distance > 0f && scroll.value == 0 && onYearBefore != null

    override fun drag(by: Float) {
        settling?.cancel()
        place = (place + by).coerceIn(0f, PULL * density)
    }

    override fun release(speed: Float) {
        if (!moving) return
        if (SwipeRules.goesOn(place / density, speed / density, PULL)) onYearBefore?.invoke()
        settling = scope.launch {
            Animatable(place).animateTo(0f, ReaderMotion.tweenSpec(ReaderMotion.SHEET_ENTER_MS, reducedMotion = still)) { place = value }
        }
    }

    private companion object {
        /** The map follows the finger this far, in dp. */
        const val PULL = 160f
    }
}

@Composable
private fun WeekdayLetters(words: ProfileWords, style: androidx.compose.ui.text.TextStyle, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    Canvas(modifier.height(HEAT_MAP_HEIGHT)) {
        for (row in 0..6 step 2) {
            textAt(measurer.measure(words.weekday(row), style), 28.dp.toPx(), (NAMES + PITCH * row + 12.dp).toPx())
        }
    }
}

private fun DrawScope.squares(grid: HeatGrid, times: Map<Long, Long>, firstRecord: Long?, heat: List<Color>) {
    val pitch = PITCH.toPx()
    val square = Size(SQUARE.toPx(), SQUARE.toPx())
    val round = CornerRadius(2.5.dp.toPx())
    val line = 1.dp.toPx()
    val inner = Size(square.width - line, square.height - line)
    for (week in 0 until grid.weeks) for (row in 0..6) {
        val day = grid.day(week, row) ?: continue
        val at = Offset(week * pitch, NAMES.toPx() + row * pitch)
        if (firstRecord == null || day < firstRecord) {
            // The app kept no record yet, so this is not a day without reading.
            drawRoundRect(heat[0], at + Offset(line / 2, line / 2), inner, round, Stroke(line))
        } else {
            drawRoundRect(heat[ActivityFacts.level(times[day] ?: 0)], at, square, round)
        }
    }
}

private fun DrawScope.ring(grid: HeatGrid, chosen: Long, color: Color) {
    for (week in 0 until grid.weeks) for (row in 0..6) {
        if (grid.day(week, row) != chosen) continue
        val at = Offset(week * PITCH.toPx() - 2.dp.toPx(), NAMES.toPx() + row * PITCH.toPx() - 2.dp.toPx())
        val side = (SQUARE + 4.dp).toPx()
        drawRoundRect(color, at, Size(side, side), CornerRadius(4.dp.toPx()), Stroke(1.8.dp.toPx()))
    }
}

/** Draws text so that its first line stands on [baseline]. */
internal fun DrawScope.textAt(text: TextLayoutResult, x: Float, baseline: Float) = drawText(text, topLeft = Offset(x, baseline - text.firstBaseline))

/** The five steps between "Less" and "More". */
@Composable
internal fun HeatSteps(modifier: Modifier = Modifier) {
    val step = 12.6.dp
    val heat = MaterialTheme.colorScheme.mode.heat
    Canvas(modifier.size(step * heat.size - 2.2.dp, 12.dp)) {
        heat.forEachIndexed { i, color -> drawRoundRect(color, Offset(step.toPx() * i, 0f), Size(10.4.dp.toPx(), size.height), CornerRadius(2.3.dp.toPx())) }
    }
}
