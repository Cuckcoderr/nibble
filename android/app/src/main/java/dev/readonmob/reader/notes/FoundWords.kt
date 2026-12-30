package dev.readonmob.reader.notes

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.getTextLayoutResult
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.text.findMatchRanges

private val LINE = 2.5.dp

/** The depth of the letters below their baseline, for each unit of text size. The line starts there, as in the picture. */
private const val RUBIK_DEPTH = 0.25f
private const val BOOK_DEPTH = 0.308f

/**
 * Text with each found part heavier and underlined in blue, also where it wraps. [onLaid] hears every layout. A
 * [passage] does not end with one short word on its own line, as in the approved pictures. With [tails] the line stops at
 * letters that reach below it, as the picture of an open word has it. [depth] and [thickness] are for a picture with another line.
 */
@Composable
internal fun FoundWords(
    text: String,
    find: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    passage: Boolean = false,
    tails: Boolean = false,
    depth: Float = if (style.fontFamily == ReaderType.interfaceFamily) RUBIK_DEPTH else BOOK_DEPTH,
    thickness: Dp = LINE,
    onLaid: (TextLayoutResult) -> Unit = {},
) {
    val found = remember(text, find) { findMatchRanges(text, find) }
    val words = remember(text, found) {
        buildAnnotatedString {
            append(text)
            found.forEach { addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), it.first, it.last + 1) }
        }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val blue = MaterialTheme.colorScheme.primary
    val underlined = if (found.isEmpty()) modifier else modifier.drawBehind {
        val laidOut = layout ?: return@drawBehind
        val below = depth * style.fontSize.toPx()
        val lined = if (tails) found.flatMap { betweenTails(text, it) } else found
        lined.flatMap { laidOut.underlines(it, below, thickness.toPx()) }.forEach { drawRect(blue, it.topLeft, it.size) }
    }
    val onLayout = { result: TextLayoutResult ->
        layout = result
        onLaid(result)
    }
    if (passage) Passage(words, style, color, maxLines, underlined, onLayout)
    else Text(words, underlined, color, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis, onTextLayout = onLayout)
}

/** Lays the words out before it knows whether the last line is too short, so no frame shows the first try. */
@Composable
private fun Passage(words: AnnotatedString, style: TextStyle, color: Color, maxLines: Int, modifier: Modifier, onLayout: (TextLayoutResult) -> Unit) {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val told by rememberUpdatedState(onLayout)
    var shown by remember { mutableStateOf<TextLayoutResult?>(null) }
    Box(
        modifier
            .semantics {
                text = words
                getTextLayoutResult { results -> shown?.let(results::add) ?: false }
            }
            .drawBehind { shown?.let { drawText(it, color) } }
            .layout { box, constraints ->
                fun lay(text: AnnotatedString) =
                    measurer.measure(text, style, TextOverflow.Ellipsis, maxLines = maxLines, constraints = Constraints(maxWidth = constraints.maxWidth))
                val first = lay(words)
                val ends = if (!first.endsShort(constraints.maxWidth)) null
                else first.betterEnds(measurer.measure(words, style, softWrap = false, maxLines = 1), constraints.maxWidth)
                val result = ends?.let { lay(words.endingAt(it)) } ?: first
                shown = result
                told(result)
                // The empty box inside must be placed too. Without it nothing here is drawn or touched.
                val inside = box.measure(Constraints.fixed(result.size.width.coerceAtLeast(constraints.minWidth), result.size.height))
                layout(inside.width, inside.height) { inside.place(0, 0) }
            },
    )
}

/** True when one short word stands alone on the last line. */
private fun TextLayoutResult.endsShort(width: Int): Boolean {
    val last = lineCount - 1
    if (last < 1 || hasVisualOverflow || getLineRight(last) - getLineLeft(last) >= PassageLines.SHORT * width) return false
    return layoutInput.text.text.substring(getLineStart(last)).trim().none { it.isWhitespace() }
}

/** The places of the spaces that become line ends. [line] is the same text on one endless line. */
private fun TextLayoutResult.betterEnds(line: TextLayoutResult, width: Int): List<Int>? {
    val lines = minOf(lineCount, PassageLines.LAST)
    val from = getLineStart(lineCount - lines)
    val text = layoutInput.text.text
    // The endless line stops at a line break of the passage itself, so it has no places for the words after it.
    if ('\n' in text) return null
    val words = Regex("\\S+").findAll(text, from).map { it.range }.toList()
    val ends = PassageLines.breaks(
        start = FloatArray(words.size) { line.getHorizontalPosition(words[it].first, usePrimaryDirection = true) },
        end = FloatArray(words.size) { line.getBoundingBox(words[it].last).right },
        width = width.toFloat(), lines = lines,
    ) ?: return null
    val above = if (from == 0) emptyList() else (1..lineCount - lines).map { getLineStart(it) - 1 }
    return (above + ends.map { words[it].first - 1 }).takeIf { all -> all.all { text[it] == ' ' } }
}

/** Every letter keeps its place. */
private fun AnnotatedString.endingAt(ends: List<Int>) =
    AnnotatedString(StringBuilder(text).apply { ends.forEach { setCharAt(it, '\n') } }.toString(), spanStyles)

/** The parts of [found] without the letters that reach below the line. */
internal fun betweenTails(text: String, found: IntRange): List<IntRange> =
    Regex("[^gjpqy]+").findAll(text.substring(found)).map { it.range.first + found.first..it.range.last + found.first }.toList()

/** One line under each row of [found]. Words that were cut off have none. */
internal fun TextLayoutResult.underlines(found: IntRange, below: Float, thickness: Float): List<Rect> {
    val shown = getLineEnd(lineCount - 1, visibleEnd = true)
    if (found.first >= shown) return emptyList()
    val last = minOf(found.last, shown - 1)
    return (getLineForOffset(found.first)..getLineForOffset(last)).mapNotNull { line ->
        val from = maxOf(found.first, getLineStart(line))
        val to = minOf(last, getLineEnd(line, visibleEnd = true) - 1)
        if (to < from) return@mapNotNull null
        val start = getBoundingBox(from)
        val end = getBoundingBox(to)
        val top = getLineBaseline(line) + below
        Rect(Offset(minOf(start.left, end.left), top), Offset(maxOf(start.right, end.right), top + thickness))
    }
}
