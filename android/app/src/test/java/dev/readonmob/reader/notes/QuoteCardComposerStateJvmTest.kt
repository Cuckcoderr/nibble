package dev.readonmob.reader.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuoteCardComposerStateJvmTest {

    @Test
    fun initialDraftUsesPortraitAndThemeTemplateAndPreservesOriginalSourceOnCrop() {
        val lightDraft = QuoteCardDraftState.create(
            excerpt = "The lantern stayed lit beside the stone pier until morning.",
            bookTitle = "Harbor Nights",
            bookAuthor = "M. Verne",
            defaultDark = false,
        )
        assertEquals(QuoteCardFormat.PORTRAIT, lightDraft.format)
        assertEquals(QuoteCardTemplate.PAPER, lightDraft.template)
        assertEquals(QuoteCardLook.CLOTH, lightDraft.look)
        assertFalse(lightDraft.includeBrandCredit)

        val darkDraft = QuoteCardDraftState.create(
            excerpt = "Night excerpt",
            bookTitle = "Harbor Nights",
            bookAuthor = null,
            defaultDark = true,
        )
        assertEquals(QuoteCardTemplate.NIGHT, darkDraft.template)
        assertNull(darkDraft.bookAuthor)

        val cropped = lightDraft.withDraftExcerpt("The lantern stayed lit until morning.")
        assertEquals("The lantern stayed lit until morning.", cropped.draftExcerpt)
        assertEquals("The lantern stayed lit beside the stone pier until morning.", cropped.originalExcerpt)
        assertEquals("Harbor Nights", cropped.bookTitle)
        assertEquals("M. Verne", cropped.bookAuthor)
    }

    @Test
    fun shareAvailabilityBlocksStalePreviewRenderingAndOverflow() {
        val spec = QuoteCardSpec("Hello world", "Book", "Author")
        val differentSpec = spec.copy(template = QuoteCardTemplate.LETTERPRESS)
        val fittedLayout = QuoteCardLayoutEngine.measure(
            rawSpec = spec,
            measurer = QuoteTextMeasurer { _, size, _, spacing, _, _ ->
                MeasuredTextBlock(1, (size * spacing).toInt(), 200f, true)
            },
        ) as QuoteCardLayoutResult.Fitted

        val readyPreview = QuoteCardPreviewStatus(
            renderedSpec = spec,
            layoutResult = fittedLayout,
            isRendering = false,
        )
        assertTrue(readyPreview.canShare(spec))
        assertFalse("Must never allow sharing stale preview for changed spec", readyPreview.canShare(differentSpec))

        val renderingPreview = readyPreview.copy(isRendering = true)
        assertFalse("Must never allow sharing while render is in flight", renderingPreview.canShare(spec))

        val overflowPreview = QuoteCardPreviewStatus(
            renderedSpec = spec,
            layoutResult = QuoteCardLayoutResult.Overflow(
                reason = QuoteCardOverflowReason.QUOTE_TOO_LONG,
                suggestedFormat = QuoteCardFormat.STORY,
                requiredQuoteHeightPx = 1200,
                availableQuoteHeightPx = 600,
            ),
            isRendering = false,
        )
        assertFalse(overflowPreview.canShare(spec))

        val emptyPreview = QuoteCardPreviewStatus(
            renderedSpec = spec.copy(excerpt = ""),
            layoutResult = QuoteCardLayoutResult.EmptyExcerpt,
            isRendering = false,
        )
        assertFalse(emptyPreview.canShare(spec.copy(excerpt = "")))
    }

    @Test
    fun draftCodecRoundTripsAcrossRotationAndHandlesBlankOrMalformedInput() {
        val draft = QuoteCardDraftState(
            originalExcerpt = "Original line: part 1; part 2",
            draftExcerpt = "Shortened line",
            bookTitle = "The Quiet Harbor",
            bookAuthor = "A. Author",
            format = QuoteCardFormat.STORY,
            template = QuoteCardTemplate.LETTERPRESS,
            includeBrandCredit = false,
            look = QuoteCardLook.BOOK,
            clothSwatch = 2,
            bookSwatch = 1,
            markedSwatch = 4,
            bookId = "a".repeat(64),
            coverFilePath = "/tmp/cover.png",
            bookWordCount = 123_456,
        )
        val encoded = QuoteCardDraftCodec.encode(draft)
        assertEquals(draft, QuoteCardDraftCodec.decode(encoded))

        val switched = draft.withSwatch(3)
        assertEquals(3, switched.bookSwatch)
        assertEquals(2, switched.clothSwatch)
        assertEquals(4, switched.markedSwatch)

        val noAuthor = draft.copy(bookAuthor = null)
        assertEquals(noAuthor, QuoteCardDraftCodec.decode(QuoteCardDraftCodec.encode(noAuthor)))

        assertNull(QuoteCardDraftCodec.decode(QuoteCardDraftCodec.encode(null)))
        assertNull(QuoteCardDraftCodec.decode("bad-data"))
    }
}
