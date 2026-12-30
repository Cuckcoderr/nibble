package dev.readonmob.reader.text

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TextSourceMappingJvmTest {
    @Test
    fun searchUnderlinesKeepBothOccurrencesSelectableAtTheirOriginalOffsets() {
        val paragraph = paragraphWithWords(0, 0, "Lamp and lamp", 10)
        val encoded = PassageSelectionCodec.encodeParagraph(paragraph.text, 0)
        val decorated = encoded.withSearchUnderlines("LAMP")
        assertEquals(listOf(0 to 4, 9 to 13), decorated.spanStyles.map { it.start to it.end })
        assertEquals(TextDecoration.Underline, decorated.spanStyles.last().item.textDecoration)
        val second = PassageSelectionCodec.decodeSelection(listOf(paragraph), listOf(decorated.subSequence(9, 13)))
        assertEquals(WordRange(12, 13), second?.range?.wordRange)
        assertEquals(encoded, encoded.withSearchUnderlines(null))
    }

    @Test
    fun distinguishesSecondOccurrenceOfRepeatedPhraseInSameParagraph() {
        val text = "The lantern burned bright. The lantern burned dim."
        val paragraph = paragraphWithWords(chapterIndex = 0, blockIndex = 0, text = text, wordStart = 10)
        val encoded = PassageSelectionCodec.encodeParagraph(paragraph.text, paragraphIndex = 0)

        val firstStart = text.indexOf("lantern burned")
        val secondStart = text.indexOf("lantern burned", startIndex = firstStart + 1)
        val phraseLen = "lantern burned".length

        val firstSelection = PassageSelectionCodec.decodeSelection(
            paragraphs = listOf(paragraph),
            selectedTexts = listOf(encoded.subSequence(firstStart, firstStart + phraseLen)),
        )
        val secondSelection = PassageSelectionCodec.decodeSelection(
            paragraphs = listOf(paragraph),
            selectedTexts = listOf(encoded.subSequence(secondStart, secondStart + phraseLen)),
        )

        assertNotNull(firstSelection)
        assertNotNull(secondSelection)
        assertEquals("lantern burned", firstSelection!!.text)
        assertEquals("lantern burned", secondSelection!!.text)
        assertEquals(TextSourcePosition(0, 0, firstStart), firstSelection.range.start)
        assertEquals(TextSourcePosition(0, 0, firstStart + phraseLen), firstSelection.range.endExclusive)
        assertEquals(WordRange(11, 13), firstSelection.range.wordRange)

        assertEquals(TextSourcePosition(0, 0, secondStart), secondSelection.range.start)
        assertEquals(TextSourcePosition(0, 0, secondStart + phraseLen), secondSelection.range.endExclusive)
        assertEquals(WordRange(15, 17), secondSelection.range.wordRange)
    }

    @Test
    fun distinguishesIdenticalParagraphsAcrossBlocks() {
        val p0 = paragraphWithWords(chapterIndex = 2, blockIndex = 0, text = "Still water.", wordStart = 40)
        val p1 = paragraphWithWords(chapterIndex = 2, blockIndex = 1, text = "Still water.", wordStart = 42)
        val encodedP1 = PassageSelectionCodec.encodeParagraph(p1.text, paragraphIndex = 1)
        val start = "Still ".length
        val end = start + "water".length

        val result = PassageSelectionCodec.decodeSelection(
            paragraphs = listOf(p0, p1),
            selectedTexts = listOf(encodedP1.subSequence(start, end)),
        )

        assertNotNull(result)
        assertEquals("water", result!!.text)
        assertEquals(TextSourcePosition(2, 1, start), result.range.start)
        assertEquals(TextSourcePosition(2, 1, end), result.range.endExclusive)
        assertEquals(WordRange(43, 44), result.range.wordRange)
    }

    @Test
    fun mapsMultiParagraphSelectionAndSkipsEmptyBoundarySlices() {
        val p0 = paragraphWithWords(chapterIndex = 1, blockIndex = 3, text = "Rain fell softly.", wordStart = 100)
        val p1 = paragraphWithWords(chapterIndex = 1, blockIndex = 4, text = "Lanterns glowed.", wordStart = 103)
        val p2 = paragraphWithWords(chapterIndex = 1, blockIndex = 5, text = "Boats waited quietly.", wordStart = 105)
        val paragraphs = listOf(p0, p1, p2)

        val e0 = PassageSelectionCodec.encodeParagraph(p0.text, 0)
        val e1 = PassageSelectionCodec.encodeParagraph(p1.text, 1)
        val e2 = PassageSelectionCodec.encodeParagraph(p2.text, 2)

        val startInP0 = p0.text.indexOf("softly")
        val endInP2 = "Boats".length

        val result = PassageSelectionCodec.decodeSelection(
            paragraphs = paragraphs,
            selectedTexts = listOf(
                e0.subSequence(p0.text.length, p0.text.length), // collapsed boundary slice
                e0.subSequence(startInP0, p0.text.length),
                e1.subSequence(0, p1.text.length),
                e2.subSequence(0, endInP2),
            ),
        )

        assertNotNull(result)
        assertEquals("softly.\n\nLanterns glowed.\n\nBoats", result!!.text)
        assertEquals(TextSourcePosition(1, 3, startInP0), result.range.start)
        assertEquals(TextSourcePosition(1, 5, endInP2), result.range.endExclusive)
        assertEquals(WordRange(102, 106), result.range.wordRange)
    }

    @Test
    fun trimsOuterWhitespaceAndRefusesBlankOrUnmappableSelections() {
        val text = "Alpha beta gamma."
        val p0 = paragraphWithWords(chapterIndex = 0, blockIndex = 0, text = text, wordStart = 0)
        val encoded = PassageSelectionCodec.encodeParagraph(text, 0)

        // Leading and trailing spaces around "beta" trim cleanly to exact word bounds.
        val trimmed = PassageSelectionCodec.decodeSelection(
            paragraphs = listOf(p0),
            selectedTexts = listOf(encoded.subSequence(5, 11)), // " beta "
        )
        assertNotNull(trimmed)
        assertEquals("beta", trimmed!!.text)
        assertEquals(TextSourcePosition(0, 0, 6), trimmed.range.start)
        assertEquals(TextSourcePosition(0, 0, 10), trimmed.range.endExclusive)
        assertEquals(WordRange(1, 2), trimmed.range.wordRange)

        // Whitespace-only selection is refused.
        assertNull(
            PassageSelectionCodec.decodeSelection(
                paragraphs = listOf(p0),
                selectedTexts = listOf(encoded.subSequence(5, 6)), // " "
            ),
        )

        // Empty list is refused.
        assertNull(PassageSelectionCodec.decodeSelection(listOf(p0), emptyList()))

        // Untagged plain AnnotatedString is refused (no first-match guessing).
        assertNull(
            PassageSelectionCodec.decodeSelection(
                paragraphs = listOf(p0),
                selectedTexts = listOf(AnnotatedString("beta")),
            ),
        )

        // Paragraph without source provenance is refused.
        val unsourced = TextParagraph(text)
        assertNull(
            PassageSelectionCodec.decodeSelection(
                paragraphs = listOf(unsourced),
                selectedTexts = listOf(encoded.subSequence(6, 10)),
            ),
        )

        // Block with zero words is refused as unmappable.
        val divider = TextParagraph(
            text = "***",
            source = TextParagraphSource(0, 0, 0, 3, emptyList()),
        )
        val encodedDivider = PassageSelectionCodec.encodeParagraph(divider.text, 0)
        assertNull(
            PassageSelectionCodec.decodeSelection(
                paragraphs = listOf(divider),
                selectedTexts = listOf(encodedDivider.subSequence(0, 3)),
            ),
        )
    }

    @Test
    fun preservesSingleWordSpanForApostrophesAndHandlesPunctuationOnlySelection() {
        val text = "Don't stop."
        val words = listOf(
            SourceWordSpan(wordIndex = 7, charStart = 0, charEndExclusive = 5), // Don't
            SourceWordSpan(wordIndex = 8, charStart = 6, charEndExclusive = 10), // stop
        )
        val p0 = TextParagraph(
            text = text,
            source = TextParagraphSource(0, 0, 0, text.length, words),
        )
        val encoded = PassageSelectionCodec.encodeParagraph(text, 0)

        val partialApostrophe = PassageSelectionCodec.decodeSelection(
            paragraphs = listOf(p0),
            selectedTexts = listOf(encoded.subSequence(3, 5)), // "'t"
        )
        assertNotNull(partialApostrophe)
        assertEquals(WordRange(7, 8), partialApostrophe!!.range.wordRange)

        val trailingPeriod = PassageSelectionCodec.decodeSelection(
            paragraphs = listOf(p0),
            selectedTexts = listOf(encoded.subSequence(10, 11)), // "."
        )
        assertNotNull(trailingPeriod)
        assertEquals(TextSourcePosition(0, 0, 10), trailingPeriod!!.range.start)
        assertEquals(TextSourcePosition(0, 0, 11), trailingPeriod.range.endExclusive)
        assertEquals(WordRange(8, 9), trailingPeriod.range.wordRange)
    }

    @Test
    fun validatesSurrogatePairsAndCombiningMarksInUtf16Boundaries() {
        val emojiText = "Wave \uD83C\uDF0A crest"
        val emojiParagraph = TextParagraph(
            text = emojiText,
            source = TextParagraphSource(
                chapterIndex = 0,
                blockIndex = 0,
                charStart = 0,
                charEndExclusive = emojiText.length,
                words = listOf(
                    SourceWordSpan(0, 0, 4),
                    SourceWordSpan(1, 8, 13),
                ),
            ),
        )
        val emojiStart = 5
        val emojiEnd = 7

        // Complete surrogate pair succeeds.
        val validEmoji = TextSourceMapper.mapRenderedSelection(
            paragraphs = listOf(emojiParagraph),
            selections = listOf(RenderedParagraphSelection(0, emojiStart, emojiEnd)),
        )
        assertNotNull(validEmoji)
        assertEquals("\uD83C\uDF0A", validEmoji!!.text)
        assertEquals(TextSourcePosition(0, 0, emojiStart), validEmoji.range.start)
        assertEquals(TextSourcePosition(0, 0, emojiEnd), validEmoji.range.endExclusive)

        // Splitting surrogate pair is refused.
        assertNull(
            TextSourceMapper.mapRenderedSelection(
                paragraphs = listOf(emojiParagraph),
                selections = listOf(RenderedParagraphSelection(0, emojiStart, emojiStart + 1)),
            ),
        )
        assertNull(
            TextSourceMapper.mapRenderedSelection(
                paragraphs = listOf(emojiParagraph),
                selections = listOf(RenderedParagraphSelection(0, emojiStart + 1, emojiEnd)),
            ),
        )

        val combiningText = "Cafe\u0301 warm"
        val combiningParagraph = TextParagraph(
            text = combiningText,
            source = TextParagraphSource(
                chapterIndex = 0,
                blockIndex = 1,
                charStart = 0,
                charEndExclusive = combiningText.length,
                words = listOf(
                    SourceWordSpan(2, 0, 5),
                    SourceWordSpan(3, 6, 10),
                ),
            ),
        )
        // Complete combining sequence "Cafe\u0301" succeeds.
        val validCombining = TextSourceMapper.mapRenderedSelection(
            paragraphs = listOf(combiningParagraph),
            selections = listOf(RenderedParagraphSelection(0, 0, 5)),
        )
        assertNotNull(validCombining)
        assertEquals("Cafe\u0301", validCombining!!.text)
        assertEquals(WordRange(2, 3), validCombining.range.wordRange)

        // Splitting before the combining acute accent is refused.
        assertNull(
            TextSourceMapper.mapRenderedSelection(
                paragraphs = listOf(combiningParagraph),
                selections = listOf(RenderedParagraphSelection(0, 0, 4)),
            ),
        )
        assertNull(
            TextSourceMapper.mapRenderedSelection(
                paragraphs = listOf(combiningParagraph),
                selections = listOf(RenderedParagraphSelection(0, 4, 5)),
            ),
        )
    }

    @Test
    fun exhaustiveCodecRoundTripForAllSubrangesOfRepeatedCharacters() {
        for (length in 1..40) {
            val repeated = "a".repeat(length)
            val paragraph = TextParagraph(
                text = repeated,
                source = TextParagraphSource(
                    chapterIndex = 0,
                    blockIndex = 0,
                    charStart = 100,
                    charEndExclusive = 100 + length,
                    words = listOf(SourceWordSpan(0, 100, 100 + length)),
                ),
            )
            val encoded = PassageSelectionCodec.encodeParagraph(repeated, paragraphIndex = 0)
            for (start in 0 until length) {
                for (end in (start + 1)..length) {
                    val decoded = PassageSelectionCodec.decodeSelection(
                        paragraphs = listOf(paragraph),
                        selectedTexts = listOf(encoded.subSequence(start, end)),
                    )
                    assertNotNull("Failed for length=$length [$start,$end)", decoded)
                    assertEquals("Wrong start for length=$length [$start,$end)", 100 + start, decoded!!.range.start.charOffset)
                    assertEquals("Wrong end for length=$length [$start,$end)", 100 + end, decoded.range.endExclusive.charOffset)
                }
            }
        }
    }

    @Test
    fun intersectsSavedRangeAcrossRepaginatedFragmentsAndMultipleBlocks() {
        val fullBlock = "The lantern glowed. The lantern dimmed."
        val secondStart = fullBlock.indexOf("The lantern dimmed")
        // Highlight spans from "glowed." in sentence 1 into "The lantern" in sentence 2.
        val crossSentenceRange = TextSourceRange(
            start = TextSourcePosition(0, 0, fullBlock.indexOf("glowed")),
            endExclusive = TextSourcePosition(0, 0, secondStart + "The lantern".length),
            wordRange = WordRange(2, 5),
        )

        val fragment1 = TextParagraph(
            text = "The lantern glowed.",
            source = TextParagraphSource(0, 0, 0, 19, emptyList()),
        )
        val fragment2 = TextParagraph(
            text = "The lantern dimmed.",
            source = TextParagraphSource(0, 0, 20, 39, emptyList()),
        )
        val otherChapter = TextParagraph(
            text = "The lantern glowed.",
            source = TextParagraphSource(1, 0, 0, 19, emptyList()),
        )

        assertEquals(TextCharRange(12, 19), TextSourceMapper.intersect(crossSentenceRange, fragment1))
        assertEquals(TextCharRange(0, 11), TextSourceMapper.intersect(crossSentenceRange, fragment2))
        assertNull(TextSourceMapper.intersect(crossSentenceRange, otherChapter))

        // Multi-block range covers tail of block 0, all of block 1, and head of block 2.
        val multiBlock = TextSourceRange(
            start = TextSourcePosition(0, 0, 4),
            endExclusive = TextSourcePosition(0, 2, 5),
            wordRange = WordRange(1, 10),
        )
        val b0 = TextParagraph("One two.", source = TextParagraphSource(0, 0, 0, 8, emptyList()))
        val b1 = TextParagraph("Middle line.", source = TextParagraphSource(0, 1, 0, 12, emptyList()))
        val b2 = TextParagraph("Final words.", source = TextParagraphSource(0, 2, 0, 12, emptyList()))
        val b3 = TextParagraph("After.", source = TextParagraphSource(0, 3, 0, 6, emptyList()))

        assertEquals(TextCharRange(4, 8), TextSourceMapper.intersect(multiBlock, b0))
        assertEquals(TextCharRange(0, 12), TextSourceMapper.intersect(multiBlock, b1))
        assertEquals(TextCharRange(0, 5), TextSourceMapper.intersect(multiBlock, b2))
        assertNull(TextSourceMapper.intersect(multiBlock, b3))
    }

    private fun paragraphWithWords(
        chapterIndex: Int,
        blockIndex: Int,
        text: String,
        wordStart: Int,
        charOffsetBase: Int = 0,
    ): TextParagraph {
        val words = Regex("[A-Za-z']+").findAll(text).mapIndexed { index, match ->
            SourceWordSpan(
                wordIndex = wordStart + index,
                charStart = charOffsetBase + match.range.first,
                charEndExclusive = charOffsetBase + match.range.last + 1,
            )
        }.toList()
        return TextParagraph(
            text = text,
            source = TextParagraphSource(
                chapterIndex = chapterIndex,
                blockIndex = blockIndex,
                charStart = charOffsetBase,
                charEndExclusive = charOffsetBase + text.length,
                words = words,
            ),
        )
    }
}
