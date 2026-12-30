package dev.readonmob.reader.library

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.text.ReaderHighlightPalette

/** How far a tab sticks out of the book, in dp. */
internal const val PAPER_TAB_OUT = 9f

/**
 * Colored paper tabs between the pages of a book of size [fit]. A tab near the top is near the start of the book.
 * They keep their colors in every mode, like the cover. Each is a box and a circle, because uneven corners draw slowly.
 */
internal fun Modifier.paperTabs(tabs: List<PaperTab>, fit: Hardcover.Fit): Modifier = if (tabs.isEmpty()) this else drawWithContent {
    drawContent()
    val dp = density
    val high = maxOf(8f, fit.coverWidth * 0.085f)
    val start = fit.width + fit.unit * 3.4f
    val end = fit.span + PAPER_TAB_OUT - high / 2
    for (tab in tabs) {
        val marker = HighlightMarker.fromId(tab.markerId) ?: continue
        val color = ReaderHighlightPalette.visualFor(marker, darkTheme = false).underline
        val top = fit.height * 0.045f + tab.place * (fit.height * 0.91f - high)
        drawRect(color, Offset(start * dp, top * dp), Size((end - start) * dp, high * dp))
        drawCircle(color, high / 2 * dp, Offset(end * dp, (top + high / 2) * dp))
    }
}
