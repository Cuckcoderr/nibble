package dev.readonmob.reader

import kotlin.math.min

private const val BAR_MARGIN = 24f
private const val BAR_MIN_MARGIN = 12f
private const val BAR_MIN_GAP = 8f

/** The round glass button. Sizes in dp. */
internal const val GLASS_SIZE = 60f
internal const val GLASS_SIDE = 20f
internal const val GLASS_ON_BAR = 16f

/** On a wheel the button stands in the middle of the rings. */
internal const val GLASS_IN_WHEEL = 8f
internal const val GLASS_IN_WHEEL_SIDE = 17f

/** A strip as high as this holds Android's three buttons. The line for gestures has a lower one. */
private const val THREE_BUTTONS = 40f

/** How far the glass button stands from the bottom, with a strip of the phone of height [bar] or on the [keyboard]. */
internal fun glassBottom(bar: Float, keyboard: Boolean = false): Float =
    if (keyboard || bar >= THREE_BUTTONS) bar + 12f else maxOf(24f, bar + 8f)

/** In a low window the rows of the wheel's list end this far from the edge on the thumb side. */
internal const val CORNER_ROW_END = GLASS_SIZE + GLASS_SIDE + 8f
internal const val LIST_SIDE = 28f

/** A row that is narrower breaks words into letters. */
private const val ROW_MIN = 170f

/** Above this text size the rows need the whole width. */
private const val ROW_END_TEXT = 1.3f

/** True when the rows of a list [width] wide, with a phone [bar] at its side, can end beside the corner. */
internal fun cornerClear(width: Float, bar: Float, fontScale: Float): Boolean =
    fontScale <= ROW_END_TEXT && width - bar - LIST_SIDE - CORNER_ROW_END >= ROW_MIN * fontScale

/** How far up the screen the glass button reaches, with a little room. */
internal fun cornerReach(bottomInset: Float): Float = glassBottom(bottomInset) + GLASS_SIZE + 8f

/**
 * Which rows of a list in a low [window] end beside the corner: those it would cover with the list at its start or at its end.
 * The others can be scrolled clear. [foot] is the room under the last row and [height] a row's height at either width. The
 * answer does not depend on where the list is scrolled, so no row changes its width under the reader's finger.
 */
internal fun rowsBesideCorner(rows: Int, window: Int, reach: Int, foot: Int, height: (row: Int, beside: Boolean) -> Int): BooleanArray {
    val beside = BooleanArray(rows)
    // A narrower row is higher and moves its neighbours, so look again until no other row gives way.
    do {
        var changed = false
        fun giveWay(row: Int) {
            if (!beside[row]) {
                beside[row] = true
                changed = true
            }
        }
        var top = 0
        for (row in 0 until rows) {
            if (top < window && top + height(row, beside[row]) > window - reach) giveWay(row)
            top += height(row, beside[row])
        }
        if (top + foot > window) {
            var under = foot
            for (row in rows - 1 downTo 0) {
                if (under < reach) giveWay(row)
                under += height(row, beside[row])
            }
        }
    } while (changed)
    return beside
}

/** Sizes in dp. [textScale] multiplies the reader's own text size and is 1 whenever the words fit. */
internal data class BottomBarFit(val sideMargin: Float, val gap: Float, val textScale: Float)

/** Fits the bottom bar's words. The side margin shrinks first. The words shrink only after it reaches its minimum. */
internal fun fitBottomBar(width: Float, wordsWidth: Float, words: Int): BottomBarFit {
    val gaps = words - 1
    val smallestGaps = gaps * BAR_MIN_GAP
    val margin = ((width - wordsWidth - smallestGaps) / 2).coerceIn(BAR_MIN_MARGIN, BAR_MARGIN)
    val room = width - margin * 2
    val textScale = min(1f, (room - smallestGaps) / wordsWidth)
    return BottomBarFit(margin, (room - wordsWidth * textScale) / gaps, textScale)
}
