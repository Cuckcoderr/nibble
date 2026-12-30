package dev.readonmob.reader.text

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.ReaderTokens

private const val WIDE = 34f
private const val LONGEST = 122f

/** It starts this much above its button, and ends this much above the words. */
private const val ABOVE = 5f
private const val CLEAR = 6f

/**
 * The bookmark, over the top edge of a bookmarked slide. It is drawn over its button and longer than that, but never
 * over words. [free] is the room without words under the bar, in pixels.
 */
@Composable
internal fun HangingBookmark(free: () -> Int, modifier: Modifier) {
    val below = if (LocalConfiguration.current.screenHeightDp < LOW_WINDOW) 0f else BAR_BELOW.value
    Spacer(
        modifier.size(48.dp).drawBehind {
            val long = bookmarkLength(size.height / density, below + free() / density)
            translate((size.width - WIDE * density) / 2, -ABOVE * density) {
                scale(density, density, Offset.Zero) { bookmark(long) }
            }
        },
    )
}

/** The length of a bookmark over a [button], with [free] dp without words under it. */
internal fun bookmarkLength(button: Float, free: Float) = (ABOVE + button + free - CLEAR).coerceIn(button, LONGEST)

/** A linen ribbon, drawn in dp. A soft shadow of two steps lifts it from the page. */
private fun DrawScope.bookmark(long: Float) {
    val shape = Path().apply {
        moveTo(4f, 0f)
        lineTo(WIDE - 4, 0f)
        lineTo(WIDE - 4, long)
        lineTo(WIDE / 2, long - 15)
        lineTo(4f, long)
        close()
    }
    for (down in 1..2) translate(0f, down.toFloat()) { drawPath(shape, Color.Black, alpha = 0.1f) }
    drawPath(shape, ReaderTokens.Bookmark)
    generateSequence(12f) { it + 9 }.takeWhile { it < long - 22 }.forEach { y ->
        drawLine(Color.White, Offset(8f, y), Offset(WIDE - 8, y), 1.3f, alpha = 0.5f)
    }
}
