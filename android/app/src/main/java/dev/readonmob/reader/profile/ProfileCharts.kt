package dev.readonmob.reader.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines

/** The full color set behind Material's roles, for the few colors that Material has no role for. */
internal val ColorScheme.mode: ReaderTokens.Mode
    get() = when (background) {
        ReaderTokens.Dark.background -> ReaderTokens.Dark
        ReaderTokens.Cream.background -> ReaderTokens.Cream
        else -> ReaderTokens.Light
    }

/** Small facts under a name or a chart. The approved Light pictures draw them paler. Dark and Cream have no Profile picture, so they stay quiet. */
internal val ColorScheme.fact: Color
    get() = mode.let { if (it === ReaderTokens.Light) it.neighbor else it.quiet }

/**
 * A section name at 20 with one quiet fact on the right. The fact moves under the name when both do not fit. The pictures
 * put both on one baseline.
 */
@Composable
internal fun ProfileHeading(name: String, modifier: Modifier = Modifier, fact: String? = null) {
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            name, Modifier.semantics { heading() }.alignByBaseline(), MaterialTheme.colorScheme.onSurface,
            style = ReaderType.title(20.sp, 28.sp).copy(letterSpacing = (-0.2).sp).fullLines(),
        )
        if (fact != null) {
            Text(fact, Modifier.alignByBaseline(), MaterialTheme.colorScheme.fact, style = ReaderType.ui(16.sp, 28.sp).fullLines())
        }
    }
}

/** One bar. [label] stands over it, and only the highest bar and the current one have it. */
internal data class ChartBar(val value: Long, val name: String, val label: String? = null, val now: Boolean = false)

/**
 * Bars that stand on a line, in one drawing. The highest is [tallest] high. [above] is the room from the top of this drawing
 * to the line. [goal] draws a dotted line at that value. TalkBack reads [spoken].
 */
@Composable
internal fun BarChart(bars: List<ChartBar>, tallest: Dp, above: Dp, spoken: String, goal: Long? = null) {
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val fontScale = LocalDensity.current.fontScale
    val large = (fontScale - 1).coerceAtLeast(0f)
    // Two large letters do not fit side by side, so every second one stays.
    val letters = remember(bars, colors, fontScale) {
        bars.mapIndexed { i, bar ->
            val weight = if (bar.now) FontWeight.SemiBold else FontWeight.Normal
            val style = ReaderType.ui(14.sp, fontWeight = weight, color = if (bar.now) colors.onSurface else colors.fact)
            if (fontScale >= LARGE_TEXT && (bars.lastIndex - i) % 2 == 1) null else measurer.measure(bar.name, style)
        }
    }
    val labels = remember(bars, colors, fontScale) {
        bars.map { bar -> bar.label?.let { measurer.measure(it, ReaderType.title(14.sp, 18.sp).copy(color = colors.onSurface)) } }
    }
    val base = above + 18.dp * large
    Canvas(Modifier.fillMaxWidth().height(base + 28.dp + 20.dp * large).semantics { contentDescription = spoken }.drawnOnce(HEAD)) {
        val most = maxOf(bars.maxOf { it.value }, goal ?: 0).coerceAtLeast(1)
        val width = (if (bars.size > 7) 18.dp else 24.dp).toPx()
        val step = (size.width - width) / (bars.size - 1)
        val line = (HEAD + base).toPx()
        fun top(value: Long) = line - tallest.toPx() * value / most
        val taken = ArrayList<Rect>(2)
        // The newest label is placed first. The highest one leaves when it would cover it.
        for (i in bars.indices.reversed()) {
            val left = i * step
            if (bars[i].value > 0) standingBar(colors.primary, left, top(bars[i].value), width, line)
            letters[i]?.let { textAt(it, left + (width - it.size.width) / 2, line + 21.dp.toPx() + 8.dp.toPx() * large) }
            labels[i]?.let { label -> placeLabel(label, left, width, top(bars[i].value) - 8.dp.toPx(), taken) }
        }
        if (goal != null) goalLine(top(goal), colors.background, colors.onSurface)
        drawLine(colors.mode.axis, Offset(0f, line), Offset(size.width, line), 1.dp.toPx())
    }
}

/** The label of the tallest bar can reach this far above the chart. */
private val HEAD = 12.dp

/** The drawing becomes one picture, and a swipe only moves it. The picture has [head] more room at its top. */
private fun Modifier.drawnOnce(head: Dp): Modifier = layout { measurable, constraints ->
    val room = head.roundToPx()
    val drawing = measurable.measure(constraints.copy(minHeight = constraints.minHeight + room, maxHeight = constraints.maxHeight + room))
    layout(drawing.width, drawing.height - room) { drawing.place(0, -room) }
}.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }

/** A label stands in the middle over its bar, and inside the chart at both ends. */
internal fun labelLeft(bar: Float, barWidth: Float, label: Float, chart: Float): Float {
    val middle = bar + (barWidth - label) / 2
    return (if (middle + label > chart) bar + barWidth - label else middle).coerceAtLeast(0f)
}

private fun DrawScope.placeLabel(label: TextLayoutResult, left: Float, width: Float, baseline: Float, taken: MutableList<Rect>) {
    val x = labelLeft(left, width, label.size.width.toFloat(), size.width)
    val area = Rect(Offset(x - 4.dp.toPx(), baseline - label.firstBaseline), Size(label.size.width + 8.dp.toPx(), label.size.height.toFloat()))
    if (taken.any { it.overlaps(area) }) return
    taken += area
    textAt(label, x, baseline)
}

/** Two plain boxes over each other. One box with uneven corners is a path, and a path costs much more in every frame of a swipe. */
private fun DrawScope.standingBar(color: Color, left: Float, top: Float, width: Float, base: Float) {
    val height = (base - top).coerceAtLeast(1f)
    val round = 4.dp.toPx().coerceAtMost(height / 2)
    drawRoundRect(color, Offset(left, base - height), Size(width, height), CornerRadius(round))
    drawRect(color, Offset(left, base - height + round), Size(width, height - round))
}

/** A box with small corners on the left and round ones on the right, from two plain boxes. [color] must be solid. */
internal fun DrawScope.roundEnd(color: Color, at: Offset, size: Size, square: Float, round: Float) {
    val right = round.coerceAtMost(size.width / 2)
    drawRoundRect(color, at, size, CornerRadius(right))
    drawRoundRect(color, at, Size(size.width - right, size.height), CornerRadius(square))
}

/** The line cuts through the bars, so it can be seen on both sides of them. */
private fun DrawScope.goalLine(y: Float, behind: Color, color: Color) {
    drawLine(behind, Offset(0f, y), Offset(size.width, y), 4.dp.toPx())
    // Single dots, because a dashed line is drawn again as a path in every frame.
    val high = 1.5.dp.toPx()
    val dot = Size(2.dp.toPx() + high, high)
    var x = 0f
    while (x < size.width) {
        drawRoundRect(color, Offset(x - high / 2, y - high / 2), dot, CornerRadius(high / 2))
        x += 7.dp.toPx()
    }
}

internal const val LARGE_TEXT = 1.95f

/** Quiet lines under a chart or a name, 23 apart. */
@Composable
internal fun QuietLines(lines: List<String>, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.fact) {
    Text(
        lines.joinToString("\n"), modifier.fillMaxWidth(), color,
        style = ReaderType.ui(16.sp, 23.sp).fullLines(),
    )
}

@Composable
internal fun Strong(text: String, size: Int = 17, line: Int = 25) {
    Text(
        text, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        style = ReaderType.title(size.sp, line.sp).fullLines(),
    )
}

/** A bar that fills from the left. [round] is the radius of its right end. */
@Composable
internal fun ProgressBar(share: Float, height: Dp, round: Dp, square: Dp, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Canvas(modifier.fillMaxWidth().height(height)) {
        fun part(width: Float, color: Color) {
            if (width > 0) roundEnd(color, Offset.Zero, Size(width, size.height), square.toPx(), round.toPx())
        }
        part(size.width, colors.mode.unfilled)
        part(size.width * share.coerceIn(0f, 1f), colors.primary)
    }
}

/**
 * The pictures never leave one short word alone on the last line. The last two words stay together, and the lines above
 * share the room.
 */
internal fun TextStyle.evenLines(): TextStyle = copy(lineBreak = LineBreak.Paragraph)

internal fun lastWordsTogether(text: String): String {
    val space = text.trimEnd().lastIndexOf(' ')
    return if (space <= 0) text else text.replaceRange(space, space + 1, "\u00a0")
}

/**
 * For a list whose parts are few and large. It builds the next parts while nothing moves and keeps the ones that were
 * passed, so a swipe does not wait for a chart.
 */
@OptIn(ExperimentalFoundationApi::class)
internal val PartsReady = LazyLayoutCacheWindow(1500.dp, 3000.dp, true)

internal val ProfileEdge = Modifier.padding(horizontal = 28.dp)

@Composable
internal fun ProfileMessage(text: String, modifier: Modifier = Modifier, even: Boolean = false) {
    Text(text, modifier, MaterialTheme.colorScheme.fact, style = ReaderType.ui(16.sp, 23.sp).fullLines().let { if (even) it.evenLines() else it })
}
