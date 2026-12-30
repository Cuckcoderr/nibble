package dev.readonmob.reader.notes

import android.graphics.Bitmap
import android.graphics.Canvas
import dev.readonmob.reader.AndroidHostTest
import kotlin.math.ceil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuoteCardLayoutJvmTest {

    /**
     * Deterministic pure-JVM text measurer simulating word-wrapped lines and proportional glyphs
     * without requiring Android StaticLayout.
     */
    private val deterministicMeasurer = QuoteTextMeasurer { text, textSizePx, maxWidthPx, lineSpacing, bold, _ ->
        val avgCharWidth = textSizePx * (if (bold) 0.58f else 0.53f)
        val paragraphs = text.split('\n')
        var totalLines = 0
        var widestLine = 0f

        for (paragraph in paragraphs) {
            val words = paragraph.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) {
                totalLines += 1
                continue
            }
            var currentWidth = 0f
            var linesInParagraph = 1
            for (word in words) {
                val wordWidth = word.codePointCount(0, word.length) * avgCharWidth
                if (currentWidth == 0f) {
                    if (wordWidth > maxWidthPx) {
                        val wrappedChunks = ceil(wordWidth / maxWidthPx).toInt().coerceAtLeast(1)
                        linesInParagraph += wrappedChunks - 1
                        currentWidth = wordWidth - (wrappedChunks - 1) * maxWidthPx
                        widestLine = maxOf(widestLine, maxWidthPx.toFloat())
                    } else {
                        currentWidth = wordWidth
                        widestLine = maxOf(widestLine, currentWidth)
                    }
                } else {
                    val candidate = currentWidth + avgCharWidth + wordWidth
                    if (candidate <= maxWidthPx) {
                        currentWidth = candidate
                        widestLine = maxOf(widestLine, currentWidth)
                    } else {
                        linesInParagraph += 1
                        if (wordWidth > maxWidthPx) {
                            val wrappedChunks = ceil(wordWidth / maxWidthPx).toInt().coerceAtLeast(1)
                            linesInParagraph += wrappedChunks - 1
                            currentWidth = wordWidth - (wrappedChunks - 1) * maxWidthPx
                            widestLine = maxOf(widestLine, maxWidthPx.toFloat())
                        } else {
                            currentWidth = wordWidth
                            widestLine = maxOf(widestLine, currentWidth)
                        }
                    }
                }
            }
            totalLines += linesInParagraph
        }

        val lineHeightPx = textSizePx * lineSpacing
        MeasuredTextBlock(
            lines = totalLines.coerceAtLeast(1),
            heightPx = ceil(totalLines.coerceAtLeast(1) * lineHeightPx).toInt(),
            maxLineWidthPx = widestLine,
            fullyVisible = true,
        )
    }

    @Test
    fun formatDimensionsMatchSpecAndDefaultToPortrait() {
        assertEquals(1080, QuoteCardFormat.PORTRAIT.widthPx)
        assertEquals(1350, QuoteCardFormat.PORTRAIT.heightPx)
        assertEquals(1080, QuoteCardFormat.SQUARE.widthPx)
        assertEquals(1080, QuoteCardFormat.SQUARE.heightPx)
        assertEquals(1080, QuoteCardFormat.STORY.widthPx)
        assertEquals(1920, QuoteCardFormat.STORY.heightPx)
        assertEquals(QuoteCardFormat.PORTRAIT, QuoteCardSpec("Hello", "Book", null).format)
    }

    @Test
    fun shortExcerptUsesMaximum64PxBodyTextAndClearsFooter() {
        val spec = QuoteCardSpec(
            excerpt = "The lantern stayed lit beside the river until dawn.",
            bookTitle = "Lanterns by the River",
            bookAuthor = "A. Storyteller",
        )
        val result = QuoteCardLayoutEngine.measure(spec, deterministicMeasurer)
        assertTrue("Expected fitted layout, got $result", result is QuoteCardLayoutResult.Fitted)
        val layout = (result as QuoteCardLayoutResult.Fitted).layout

        assertEquals(QuoteCardLayoutEngine.MAX_QUOTE_TEXT_SIZE_PX, layout.quoteTextSizePx)
        assertTrue("Quote bottom must stay above divider", layout.quoteBottomPx <= layout.dividerY)
        assertTrue("Title must sit below divider", layout.titleTopPx > layout.dividerY)
        assertNotNull("Author should be laid out when provided", layout.authorTopPx)
        assertNotNull("Brand credit should be laid out when enabled", layout.brandBaselineY)
        assertTrue(
            "Attribution and brand credit must stay inside safe bottom",
            (layout.brandBaselineY ?: 0f) <= layout.safeBottomPx,
        )
    }

    @Test
    fun boundedSizeSearchShrinksLongerQuoteToward36PxFloorWithoutClipping() {
        val mediumQuote = List(14) { "Lanterns along the harbor glowed softly across the water." }.joinToString(" ")
        val spec = QuoteCardSpec(
            excerpt = mediumQuote,
            bookTitle = "Harbor Nights",
            bookAuthor = "M. Verne",
            format = QuoteCardFormat.STORY,
        )
        val result = QuoteCardLayoutEngine.measure(spec, deterministicMeasurer)
        assertTrue("Long quote should fit in Story with bounded shrink, got $result", result is QuoteCardLayoutResult.Fitted)
        val layout = (result as QuoteCardLayoutResult.Fitted).layout

        assertTrue(
            "Quote size must stay within [36, 64], was ${layout.quoteTextSizePx}",
            layout.quoteTextSizePx in QuoteCardLayoutEngine.MIN_QUOTE_TEXT_SIZE_PX..QuoteCardLayoutEngine.MAX_QUOTE_TEXT_SIZE_PX,
        )
        assertTrue(
            "Quote size should shrink below 64 px for long excerpt",
            layout.quoteTextSizePx < QuoteCardLayoutEngine.MAX_QUOTE_TEXT_SIZE_PX,
        )
        assertTrue("Quote must never clip into divider", layout.quoteBottomPx <= layout.dividerY)
    }

    @Test
    fun overflowSuggestsTallerFormatWhenTallerFitsAndNullWhenEvenStoryOverflows() {
        val squareOverflowQuote = List(14) { "Shadows lengthened over the quiet orchard and the stone path." }.joinToString(" ")
        val squareSpec = QuoteCardSpec(
            excerpt = squareOverflowQuote,
            bookTitle = "Orchard Walks",
            bookAuthor = "L. Finch",
            format = QuoteCardFormat.SQUARE,
        )
        val squareResult = QuoteCardLayoutEngine.measure(squareSpec, deterministicMeasurer)
        assertTrue("Expected Square overflow, got $squareResult", squareResult is QuoteCardLayoutResult.Overflow)
        val overflow = squareResult as QuoteCardLayoutResult.Overflow
        assertEquals(QuoteCardOverflowReason.QUOTE_TOO_LONG, overflow.reason)
        val suggested = requireNotNull(overflow.suggestedFormat)
        assertTrue(
            "Suggested format must be taller than Square",
            suggested.heightPx > QuoteCardFormat.SQUARE.heightPx,
        )

        val suggestedFit = QuoteCardLayoutEngine.measure(
            squareSpec.copy(format = suggested),
            deterministicMeasurer,
        )
        assertTrue("Suggested taller format must genuinely fit", suggestedFit is QuoteCardLayoutResult.Fitted)

        val massiveQuote = List(80) { "An exceedingly long passage that cannot fit on any card format." }.joinToString(" ")
        val storyOverflow = QuoteCardLayoutEngine.measure(
            squareSpec.copy(excerpt = massiveQuote, format = QuoteCardFormat.STORY),
            deterministicMeasurer,
        )
        assertTrue(storyOverflow is QuoteCardLayoutResult.Overflow)
        assertNull((storyOverflow as QuoteCardLayoutResult.Overflow).suggestedFormat)
    }

    @Test
    fun wrapsLongTitleAndAuthorAndOmitsUnknownAuthorAndOptionalBrandCredit() {
        val longTitle = "The Complete and Unabridged Chronicles of the Northern Archipelago and Its Forgotten Maritime Routes"
        val longAuthor = "Dr. Genevieve Alexandra Featherstonehaugh-Montgomery, Fellow of the Maritime Society"

        val withAuthor = QuoteCardLayoutEngine.measure(
            QuoteCardSpec(
                excerpt = "Short line.",
                bookTitle = longTitle,
                bookAuthor = longAuthor,
                includeBrandCredit = true,
            ),
            deterministicMeasurer,
        ) as QuoteCardLayoutResult.Fitted

        assertTrue("Long title must wrap to multiple lines", withAuthor.layout.titleLines >= 2)
        assertTrue("Long author must wrap to multiple lines", withAuthor.layout.authorLines >= 2)
        assertNotNull(withAuthor.layout.authorTopPx)
        assertTrue(
            "Author must start strictly below title",
            withAuthor.layout.authorTopPx!! >= withAuthor.layout.titleTopPx + withAuthor.layout.titleHeightPx,
        )

        val withoutAuthorOrBrand = QuoteCardLayoutEngine.measure(
            QuoteCardSpec(
                excerpt = "Short line.",
                bookTitle = "Anonymous Folio",
                bookAuthor = "   ",
                includeBrandCredit = false,
            ),
            deterministicMeasurer,
        ) as QuoteCardLayoutResult.Fitted

        assertNull("Blank author must be omitted", withoutAuthorOrBrand.layout.authorTopPx)
        assertEquals(0, withoutAuthorOrBrand.layout.authorLines)
        assertNull("Disabled brand credit must be omitted", withoutAuthorOrBrand.layout.brandBaselineY)
    }

    @Test
    fun handlesEmptyExcerptAndUnicodeEmojiApostrophesAndCombiningMarks() {
        assertEquals(
            QuoteCardLayoutResult.EmptyExcerpt,
            QuoteCardLayoutEngine.measure(
                QuoteCardSpec("   \n\t  ", "Book", "Author"),
                deterministicMeasurer,
            ),
        )

        val unicodeQuote = "Don’t forget cafe\u0301 lanterns — “twice, twice” ✨ beside the pier!"
        val result = QuoteCardLayoutEngine.measure(
            QuoteCardSpec(unicodeQuote, "Sea’s Edge", "É. Brontë"),
            deterministicMeasurer,
        )
        assertTrue(result is QuoteCardLayoutResult.Fitted)
        val plainText = QuoteCardSpec(unicodeQuote, "Sea’s Edge", "É. Brontë").formatPlainText()
        assertTrue(plainText.contains(unicodeQuote))
        assertTrue(plainText.contains("Sea’s Edge"))
        assertTrue(plainText.contains("É. Brontë"))
        assertFalse(plainText.contains("PRIVATE_NOTE_SENTINEL"))
    }

    @Test
    fun allThreeApprovedLooksFitAcrossTallSquareAndStoryAndReserveBookOrAttribution() {
        for (look in QuoteCardLook.entries) {
            for (format in QuoteCardFormat.entries) {
                val spec = QuoteCardSpec(
                    excerpt = "I am no bird; and no net ensnares me",
                    bookTitle = "Jane Eyre",
                    bookAuthor = "Charlotte Brontë",
                    format = format,
                    includeBrandCredit = false,
                    look = look,
                    swatchIndex = 0,
                )
                val result = QuoteCardLayoutEngine.measure(spec, deterministicMeasurer)
                assertTrue("Expected $look/$format to fit, got $result", result is QuoteCardLayoutResult.Fitted)
                val layout = (result as QuoteCardLayoutResult.Fitted).layout
                assertTrue("$look/$format quote must clear bottom reservation", layout.quoteBottomPx <= layout.dividerY)
                if (look == QuoteCardLook.BOOK) {
                    assertTrue("Book look must reserve hardcover width", layout.bookCoverWidthPx > 150f)
                } else {
                    assertTrue("$look/$format must lay out title", layout.titleLines >= 1)
                    assertNotNull("$look/$format must lay out author", layout.authorTopPx)
                }
            }
        }
    }

    @Test
    fun theDrawnQuoteHasTheMeasuredNumberOfLines() {
        val fonts = QuoteCardLookPainter.loadFonts(RuntimeEnvironment.getApplication())
        val words = "the lantern stayed lit beside a quiet river until morning came over stone piers".split(" ")
        val canvas = Canvas(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
        val wrong = mutableListOf<String>()
        for (look in QuoteCardLook.entries) {
            var drawnCards = 0
            for (count in 1..160) {
                val excerpt = List(count) { words[(it * 7 + count) % words.size] }.joinToString(" ")
                val spec = QuoteCardSpec(excerpt, "Harbor Nights", "M. Verne", look = look, includeBrandCredit = false)
                val result = QuoteCardLayoutEngine.measure(spec, QuoteCardRenderer.measurerFor(fonts, look))
                val layout = (result as? QuoteCardLayoutResult.Fitted)?.layout ?: continue
                var drawnLines = 0
                QuoteCardLookPainter.drawLookCard(
                    canvas = canvas,
                    layout = layout,
                    fonts = fonts,
                    buildStaticLayout = { text, paint, width, spacing ->
                        QuoteCardRenderer.buildStaticLayout(text, paint, width, spacing, exactCssLineHeight = true)
                            .also { if (text == excerpt) drawnLines = it.lineCount }
                    },
                )
                drawnCards++
                if (drawnLines != layout.quoteLines) {
                    wrong += "$look, $count words: measured ${layout.quoteLines}, drawn $drawnLines"
                }
            }
            assertTrue("No $look quote fitted", drawnCards > 0)
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun approvedLooksShrinkLongQuotesAndSuggestTallerFormatOnOverflow() {
        val medium = List(12) { "I am no bird; and no net ensnares me." }.joinToString(" ")
        val fitted = QuoteCardLayoutEngine.measure(
            QuoteCardSpec(medium, "Jane Eyre", "Charlotte Brontë", format = QuoteCardFormat.STORY, look = QuoteCardLook.CLOTH, includeBrandCredit = false),
            deterministicMeasurer,
        ) as QuoteCardLayoutResult.Fitted
        assertTrue(fitted.layout.quoteTextSizePx >= QuoteCardLayoutEngine.MIN_QUOTE_TEXT_SIZE_PX)
        assertTrue(fitted.layout.quoteBottomPx <= fitted.layout.dividerY)

        val huge = List(120) { "An exceedingly long passage that cannot fit on any card format." }.joinToString(" ")
        val overflow = QuoteCardLayoutEngine.measure(
            QuoteCardSpec(huge, "Jane Eyre", "Charlotte Brontë", format = QuoteCardFormat.STORY, look = QuoteCardLook.MARKED, includeBrandCredit = false),
            deterministicMeasurer,
        )
        assertTrue(overflow is QuoteCardLayoutResult.Overflow)
        assertNull((overflow as QuoteCardLayoutResult.Overflow).suggestedFormat)
    }
}
