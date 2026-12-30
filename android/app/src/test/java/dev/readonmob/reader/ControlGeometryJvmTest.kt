package dev.readonmob.reader

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Widths are dp. The five words measure 258 dp in Rubik bold at 16 sp and 336 dp at 1.3 times text. */
class ControlGeometryJvmTest {
    @Test
    fun bottomBarKeepsTheDrawnSizeAndMarginAtNormalText() {
        val fit = fitBottomBar(width = 360f, wordsWidth = 258f, words = 5)
        assertEquals(24f, fit.sideMargin, 0.01f)
        assertEquals(1f, fit.textScale, 0.001f)
        assertEquals(13.5f, fit.gap, 0.01f)
    }

    @Test
    fun bottomBarGivesUpMarginBeforeTextSize() {
        val fit = fitBottomBar(width = 360f, wordsWidth = 290f, words = 5)
        assertEquals(19f, fit.sideMargin, 0.01f)
        assertEquals(1f, fit.textScale, 0.001f)
        assertEquals(8f, fit.gap, 0.01f)
    }

    @Test
    fun bottomBarStopsGrowingWhenEightDpIsLeftBetweenWords() {
        val narrow = fitBottomBar(width = 360f, wordsWidth = 336f, words = 5)
        assertEquals(12f, narrow.sideMargin, 0.01f)
        assertEquals(8f, narrow.gap, 0.01f)
        assertEquals(18.8f, 16f * 1.3f * narrow.textScale, 0.1f)

        val wide = fitBottomBar(width = 411f, wordsWidth = 516f, words = 5)
        assertEquals(12f, wide.sideMargin, 0.01f)
        assertEquals(22f, 16f * 2f * wide.textScale, 0.1f)
    }

    @Test
    fun bottomBarAlwaysFillsExactlyTheWidthItHas() {
        for (width in listOf(240f, 320f, 360f, 411f, 800f)) {
            for (words in listOf(258f, 336f, 516f)) {
                val fit = fitBottomBar(width, words, 5)
                assertEquals(width, fit.sideMargin * 2 + words * fit.textScale + fit.gap * 4, 0.01f)
                assertTrue(fit.gap >= 7.99f)
            }
        }
    }

    @Test
    fun theRowsOfALowWindowEndBesideTheCornerOnlyWhenWordsStillFit() {
        fun at(width: Float, bar: Float) = listOf(1f, 1.3f, 2f).map { cornerClear(width, bar, it) }
        assertEquals(listOf(true, false, false), at(320f, 0f))
        assertEquals(listOf(false, false, false), at(320f, 48f))
        assertEquals(listOf(true, true, false), at(366f, 0f))
        assertEquals(listOf(true, false, false), at(366f, 48f))
        assertEquals(listOf(true, true, false), at(416f, 0f))
        assertEquals(listOf(true, true, false), at(416f, 48f))
        assertTrue("A very wide list still keeps its rows under the large word", !cornerClear(600f, 0f, 1.5f))
    }

    @Test
    fun onlyTheRowsThatTheCornerCouldCoverEndBesideIt() {
        fun beside(vararg heights: Int, window: Int = 300) =
            rowsBesideCorner(heights.size, window, 112, 28) { row, _ -> heights[row] }.toList()
        assertEquals("A list that fits gives way only at the corner", listOf(false, true), beside(100, 100))
        assertEquals("Rows above the corner keep the width", listOf(false, false), beside(80, 80))
        assertEquals("Under the corner at the start or at the end", listOf(false, false, true, true, true), beside(100, 80, 100, 100, 60))
        assertEquals("A row below the screen gives way for the end of the list", listOf(true, true), beside(200, 60, window = 200))
    }

    @Test
    fun theGlassButtonKeepsClearOfThePhonesOwnButtons() {
        assertEquals("No bar at all", 24f, glassBottom(0f), 0.01f)
        assertEquals("Above the gesture line", 32f, glassBottom(24f), 0.01f)
        assertEquals("Above three buttons", 60f, glassBottom(48f), 0.01f)
        assertEquals("Above the keyboard", 312f, glassBottom(300f, keyboard = true), 0.01f)
        assertEquals(92f, cornerReach(0f), 0.01f)
        assertEquals(128f, cornerReach(48f), 0.01f)
    }
}
