package dev.readonmob.reader.text

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.text.ReaderHighlightGeometry.lineGlyphRects

/** How far a mark reaches past its words. The text needs this much room at each side. */
internal val MARK_REACH = 4.dp
private val TOP_CORNER = 7.dp
private val BOTTOM_CORNER = 2.dp
private val LINE = 2.5.dp

/** The height of a letter box for each unit of text size. Literata sets it, and the other reading fonts are within 0.1. */
private const val LETTER_BOX = 1.485f

/** One marked stretch of a text, as letter positions, with its two colors. */
internal data class MarkedWords(val start: Int, val end: Int, val fill: Color, val line: Color)

/** Where one row of a mark starts and ends inside its line of text. */
internal fun markRow(lineTop: Float, lineBottom: Float, fontSize: Float): Pair<Float, Float> {
    val spare = ((lineBottom - lineTop - fontSize * LETTER_BOX) / 2).coerceAtLeast(0f)
    return lineTop + spare to lineBottom - spare
}

/**
 * Draws [marks] behind a text: a fill with a darker line under each row. It knows nothing about passages, books or stored
 * highlights. [layout] is the text's own layout, and [shown] fades the marks in.
 */
internal fun Modifier.drawMarks(
    marks: List<MarkedWords>,
    layout: () -> TextLayoutResult?,
    shown: () -> Float = { 1f },
): Modifier = if (marks.isEmpty()) this else drawWithCache {
    val text = layout()
    val fontSize = text?.layoutInput?.style?.fontSize?.toPx() ?: 0f
    val reach = MARK_REACH.toPx()
    val top = CornerRadius(TOP_CORNER.toPx())
    val bottom = CornerRadius(BOTTOM_CORNER.toPx())
    val line = LINE.toPx()
    val rows = if (text == null) emptyList() else marks.map { mark ->
        val fill = Path()
        val under = Path()
        lineGlyphRects(text, TextCharRange(mark.start, mark.end)).forEach { row ->
            val (rowTop, rowBottom) = markRow(row.top, row.bottom, fontSize)
            val box = Rect(row.left - reach, rowTop, row.right + reach, rowBottom)
            fill.addRoundRect(RoundRect(box, top, top, bottom, bottom))
            under.addRoundRect(RoundRect(box.copy(top = rowBottom - line), bottomLeft = bottom, bottomRight = bottom))
        }
        Triple(mark, fill, under)
    }
    onDrawBehind {
        val alpha = shown()
        rows.forEach { (mark, fill, under) ->
            drawPath(fill, mark.fill, alpha)
            drawPath(under, mark.line, alpha)
        }
    }
}
