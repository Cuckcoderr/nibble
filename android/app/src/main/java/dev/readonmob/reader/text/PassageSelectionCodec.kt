package dev.readonmob.reader.text

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration

internal fun AnnotatedString.withSearchUnderlines(query: String?): AnnotatedString {
    if (query.isNullOrBlank()) return this
    val hits = findMatchRanges(text, query)
    if (hits.isEmpty()) return this
    val underline = SpanStyle(textDecoration = TextDecoration.Underline)
    return AnnotatedString.Builder(this).apply {
        for (hit in hits) addStyle(underline, hit.first, hit.last + 1)
    }.toAnnotatedString()
}

/**
 * Encodes non-visual paragraph and UTF-16 offset markers as [AnnotatedString] string annotations
 * so Compose 1.13's `SelectionState.selectedTexts` (which slices via `AnnotatedString.subSequence`)
 * yields exact paragraph indices and character offsets without text-matching or visual changes.
 *
 * For a nonempty paragraph of length L, the intervals `[0, 2)`, `[1, 4)`, `[3, 6)`, ...
 * add `1 + floor(L / 2)` offset markers. Their overlap distinguishes single characters
 * even when adjacent characters are identical.
 */
internal object PassageSelectionCodec {
    private const val PARAGRAPH_TAG = "dev.readonmob.reader.sel.p"
    private const val OFFSET_TAG = "dev.readonmob.reader.sel.o"

    fun encodeParagraph(text: String, paragraphIndex: Int): AnnotatedString {
        if (text.isEmpty()) return AnnotatedString("")
        return buildAnnotatedString {
            append(text)
            addStringAnnotation(
                tag = PARAGRAPH_TAG,
                annotation = paragraphIndex.toString(),
                start = 0,
                end = text.length,
            )
            addStringAnnotation(
                tag = OFFSET_TAG,
                annotation = "0",
                start = 0,
                end = minOf(2, text.length),
            )
            var anchorStart = 1
            while (anchorStart < text.length) {
                addStringAnnotation(
                    tag = OFFSET_TAG,
                    annotation = anchorStart.toString(),
                    start = anchorStart,
                    end = minOf(anchorStart + 3, text.length),
                )
                anchorStart += 2
            }
        }
    }

    fun decodeSelection(
        paragraphs: List<TextParagraph>,
        selectedTexts: List<AnnotatedString>,
    ): ExactTextSelection? {
        if (selectedTexts.isEmpty()) return null
        val renderedSlices = mutableListOf<RenderedParagraphSelection>()
        for (selected in selectedTexts) {
            if (selected.text.isEmpty()) continue
            val paragraphMarkers = selected.getStringAnnotations(PARAGRAPH_TAG, 0, selected.length)
            if (paragraphMarkers.size != 1) return null
            val paragraphIndex = paragraphMarkers.single().item.toIntOrNull() ?: return null
            val paragraph = paragraphs.getOrNull(paragraphIndex) ?: return null
            val localRange = decodeLocalRange(paragraph.text, selected) ?: return null
            renderedSlices.add(
                RenderedParagraphSelection(
                    paragraphIndex = paragraphIndex,
                    charStart = localRange.start,
                    charEndExclusive = localRange.endExclusive,
                ),
            )
        }
        if (renderedSlices.isEmpty()) return null
        return TextSourceMapper.mapRenderedSelection(paragraphs, renderedSlices)
    }

    /** The page's own texts in [range], as Compose would give them when the reader chooses these words. */
    fun textsIn(paragraphs: List<TextParagraph>, range: TextSourceRange): List<AnnotatedString> = paragraphs.mapIndexedNotNull { index, paragraph ->
        TextSourceMapper.intersect(range, paragraph)?.let { encodeParagraph(paragraph.text, index).subSequence(it.start, it.endExclusive) }
    }

    /** Where [selected] stands in [all] texts of the page put end to end, which is how Compose counts when it chooses words. */
    fun rangeInAll(paragraphs: List<TextParagraph>, all: List<AnnotatedString>, selected: List<AnnotatedString>): TextRange? {
        val texts = selected.filter { it.isNotEmpty() }
        fun place(part: AnnotatedString): TextCharRange? {
            val paragraph = part.paragraphIndex() ?: return null
            val at = all.indexOfFirst { it.paragraphIndex() == paragraph }.takeIf { it >= 0 } ?: return null
            val local = decodeLocalRange(paragraphs.getOrNull(paragraph)?.text ?: return null, part) ?: return null
            val before = all.take(at).sumOf { it.length }
            return TextCharRange(before + local.start, before + local.endExclusive)
        }
        val first = place(texts.firstOrNull() ?: return null) ?: return null
        val last = place(texts.last()) ?: return null
        return TextRange(first.start, last.endExclusive)
    }

    private fun AnnotatedString.paragraphIndex(): Int? = getStringAnnotations(PARAGRAPH_TAG, 0, length).singleOrNull()?.item?.toIntOrNull()

    internal fun decodeLocalRange(fullText: String, selected: AnnotatedString): TextCharRange? {
        val fullLength = fullText.length
        val selectedLength = selected.length
        if (selectedLength <= 0 || selectedLength > fullLength) return null

        val offsetRanges = selected.getStringAnnotations(OFFSET_TAG, 0, selectedLength)
        if (offsetRanges.isEmpty()) return null

        var startOffset: Int? = null
        val anchorStarts = IntArray(offsetRanges.size)
        for (i in offsetRanges.indices) {
            val range = offsetRanges[i]
            val anchorStart = range.item.toIntOrNull() ?: return null
            if (anchorStart < 0 || anchorStart >= fullLength) return null
            anchorStarts[i] = anchorStart
            if (startOffset == null && range.start > 0) {
                startOffset = anchorStart - range.start
            }
        }
        if (startOffset == null) {
            for (i in offsetRanges.indices) {
                val range = offsetRanges[i]
                if (range.end < selectedLength) {
                    val anchorEnd = intervalEnd(anchorStarts[i], fullLength)
                    startOffset = anchorEnd - range.end
                    break
                }
            }
        }
        if (startOffset == null) {
            if (selectedLength != 1) return null
            startOffset = when (anchorStarts.size) {
                1 -> if (anchorStarts[0] == 0) 0 else anchorStarts[0] + 1
                2 -> maxOf(anchorStarts[0], anchorStarts[1])
                else -> return null
            }
        }

        val endOffset = startOffset + selectedLength
        if (startOffset < 0 || endOffset > fullLength || startOffset >= endOffset) return null
        if (!fullText.regionMatches(startOffset, selected.text, 0, selectedLength)) return null
        return TextCharRange(startOffset, endOffset)
    }

    private fun intervalEnd(anchorStart: Int, fullLength: Int): Int =
        minOf(if (anchorStart == 0) 2 else anchorStart + 3, fullLength)
}
