package dev.readonmob.reader.text

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.appearance.AppTheme
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderHighlightPaletteAndLookupJvmTest {
    @Test
    fun everyMarkerMaintainsAtLeastFourPointFiveContrastAcrossEveryColorMode() {
        val themes = listOf(
            Triple(AppTheme.LIGHT, ReaderTokens.Light.background, ReaderTokens.Light.ink),
            Triple(AppTheme.CREAM, ReaderTokens.Cream.background, ReaderTokens.Cream.ink),
            Triple(AppTheme.DARK, ReaderTokens.Dark.background, ReaderTokens.Dark.ink),
        )
        for ((theme, background, ink) in themes) {
            for (marker in HighlightMarker.entries) {
                val visual = ReaderHighlightPalette.visualFor(marker, darkTheme = theme.isDark)
                val blendedFill = visual.fill.compositeOver(background)
                val fillContrast = contrastRatio(ink, blendedFill)
                assertTrue(
                    "Highlight fill contrast too low for $theme/$marker: $fillContrast",
                    fillContrast >= 4.5,
                )
                val swatchContrast = contrastRatio(ink, visual.swatch)
                assertTrue(
                    "Swatch contrast too low for $theme/$marker: $swatchContrast",
                    swatchContrast >= 4.5,
                )
            }
        }
    }

    @Test
    fun everySlipKeepsItsWordsReadable() {
        for (color in HighlightMarker.entries) for (dark in listOf(false, true)) {
            val slip = ReaderTokens.slip(color, dark)
            assertTrue("$color dark=$dark", contrastRatio(slip.text, slip.fill) >= 7.5)
        }
    }

    @Test
    fun overlapsWordsSupportsPointNotesWithoutBreakingRangeBoundaryRule() {
        val slide1 = TextSlide(listOf(TextParagraph("One two three.")), startWord = 0, endWordExclusive = 3)
        val slide2 = TextSlide(listOf(TextParagraph("Four five six.")), startWord = 3, endWordExclusive = 6)

        // Point note at word 3 belongs only to slide 2.
        assertFalse(slide1.containsNote(3, 3))
        assertTrue(slide2.containsNote(3, 3))
        assertFalse(slide2.overlapsWords(3, 3))

        // Range note ending at word 3 stays on slide 1 (not slide 2).
        assertTrue(slide1.overlapsWords(1, 3))
        assertFalse(slide2.overlapsWords(1, 3))
    }

    @Test
    fun extractExcerptJoinsMultiParagraphRangeCleanly() {
        val p0 = TextParagraph(
            text = "Rain fell softly.",
            source = TextParagraphSource(0, 0, 0, 17, listOf(SourceWordSpan(0, 0, 4), SourceWordSpan(1, 5, 9), SourceWordSpan(2, 10, 16))),
        )
        val p1 = TextParagraph(
            text = "Lanterns glowed.",
            source = TextParagraphSource(0, 1, 0, 16, listOf(SourceWordSpan(3, 0, 8), SourceWordSpan(4, 9, 15))),
        )
        val range = TextSourceRange(
            start = TextSourcePosition(0, 0, 10),
            endExclusive = TextSourcePosition(0, 1, 8),
            wordRange = WordRange(2, 4),
        )
        assertEquals("softly.\n\nLanterns", TextSourceMapper.extractExcerpt(range, listOf(p0, p1)))
    }

    private fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(color: Color): Double {
        fun linear(c: Float): Double =
            if (c <= 0.03928f) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        return 0.2126 * linear(color.red) + 0.7152 * linear(color.green) + 0.0722 * linear(color.blue)
    }
}
