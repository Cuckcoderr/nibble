package dev.readonmob.reader.text

/** Immutable UTF-16 character span for one word in an indexed EPUB block. */
internal data class SourceWordSpan(
    val wordIndex: Int,
    val charStart: Int,
    val charEndExclusive: Int,
) {
    init {
        require(wordIndex >= 0) { "wordIndex must be non-negative: $wordIndex" }
        require(charStart >= 0) { "charStart must be non-negative: $charStart" }
        require(charEndExclusive > charStart) { "Invalid word char span [$charStart, $charEndExclusive)" }
    }
}

/** Immutable EPUB source provenance for one rendered [TextParagraph] fragment. */
internal data class TextParagraphSource(
    val chapterIndex: Int,
    val blockIndex: Int,
    val charStart: Int,
    val charEndExclusive: Int,
    val words: List<SourceWordSpan>,
) {
    init {
        require(chapterIndex >= 0) { "chapterIndex must be non-negative: $chapterIndex" }
        require(blockIndex >= 0) { "blockIndex must be non-negative: $blockIndex" }
        require(charStart >= 0) { "charStart must be non-negative: $charStart" }
        require(charEndExclusive > charStart) { "Invalid paragraph source span [$charStart, $charEndExclusive)" }
    }
}

/** Immutable UTF-16 character coordinate in a book's indexed EPUB blocks. */
internal data class TextSourcePosition(
    val chapterIndex: Int,
    val blockIndex: Int,
    val charOffset: Int,
) : Comparable<TextSourcePosition> {
    init {
        require(chapterIndex >= 0) { "chapterIndex must be non-negative: $chapterIndex" }
        require(blockIndex >= 0) { "blockIndex must be non-negative: $blockIndex" }
        require(charOffset >= 0) { "charOffset must be non-negative: $charOffset" }
    }

    override fun compareTo(other: TextSourcePosition): Int {
        if (chapterIndex != other.chapterIndex) return chapterIndex.compareTo(other.chapterIndex)
        if (blockIndex != other.blockIndex) return blockIndex.compareTo(other.blockIndex)
        return charOffset.compareTo(other.charOffset)
    }
}

/** Half-open paragraph-local UTF-16 character interval `[start, endExclusive)`. */
internal data class TextCharRange(
    val start: Int,
    val endExclusive: Int,
) {
    init {
        require(start >= 0) { "start must be non-negative: $start" }
        require(endExclusive > start) { "Invalid char range [$start, $endExclusive)" }
    }
}

/**
 * Immutable half-open selection/highlight interval `[start, endExclusive)` paired with its
 * smallest enclosing book word range for navigation and persistence.
 */
internal data class TextSourceRange(
    val start: TextSourcePosition,
    val endExclusive: TextSourcePosition,
    val wordRange: WordRange,
) {
    init {
        require(start < endExclusive) { "Selection range must be non-empty: [$start, $endExclusive)" }
        require(wordRange.startWord >= 0 && wordRange.endWordExclusive > wordRange.startWord) {
            "Enclosing word range must be non-empty: $wordRange"
        }
    }
}

/** Exact mapped reader selection with its normalized text and immutable EPUB source range. */
internal data class ExactTextSelection(
    val text: String,
    val range: TextSourceRange,
)

/** Paragraph-local UTF-16 selection slice inside a rendered [TextSlide]. */
internal data class RenderedParagraphSelection(
    val paragraphIndex: Int,
    val charStart: Int,
    val charEndExclusive: Int,
)

/** Pure Kotlin mapper between rendered slide paragraphs and immutable EPUB block coordinates. */
internal object TextSourceMapper {
    /**
     * Validates that [offset] is a legal UTF-16 boundary in [text] that does not split a surrogate
     * pair or separate a combining mark from its base character.
     */
    fun isValidUtf16Boundary(text: String, offset: Int): Boolean {
        if (offset !in 0..text.length) return false
        if (offset == 0 || offset == text.length) return true
        if (text[offset - 1].isHighSurrogate() && text[offset].isLowSurrogate()) return false
        val codePoint = Character.codePointAt(text, offset)
        return !isCombiningMark(codePoint)
    }

    /**
     * Maps paragraph-local UTF-16 selection slices to an immutable [ExactTextSelection].
     * Refuses empty, whitespace-only, out-of-order, un-provenanced, unmappable, or mid-surrogate/
     * mid-combining-mark selections by returning null instead of guessing.
     */
    fun mapRenderedSelection(
        paragraphs: List<TextParagraph>,
        selections: List<RenderedParagraphSelection>,
    ): ExactTextSelection? {
        if (selections.isEmpty()) return null

        val nonEmpty = mutableListOf<TrimmedSlice>()
        var previousIndex = -1
        for (slice in selections) {
            if (slice.paragraphIndex !in paragraphs.indices) return null
            val paragraph = paragraphs[slice.paragraphIndex]
            if (slice.charStart < 0 || slice.charEndExclusive > paragraph.text.length) return null
            if (slice.charStart > slice.charEndExclusive) return null
            if (slice.charStart == slice.charEndExclusive) continue
            if (previousIndex >= 0 && slice.paragraphIndex != previousIndex + 1) return null
            previousIndex = slice.paragraphIndex
            nonEmpty.add(TrimmedSlice(slice.paragraphIndex, slice.charStart, slice.charEndExclusive))
        }
        if (nonEmpty.isEmpty()) return null

        // Trim leading whitespace from the start of the selection.
        while (nonEmpty.isNotEmpty()) {
            val first = nonEmpty.first()
            val text = paragraphs[first.paragraphIndex].text
            var s = first.charStart
            while (s < first.charEndExclusive && text[s].isWhitespace()) s++
            if (s == first.charEndExclusive) {
                nonEmpty.removeAt(0)
            } else {
                nonEmpty[0] = first.copy(charStart = s)
                break
            }
        }
        // Trim trailing whitespace from the end of the selection.
        while (nonEmpty.isNotEmpty()) {
            val lastIndex = nonEmpty.lastIndex
            val last = nonEmpty[lastIndex]
            val text = paragraphs[last.paragraphIndex].text
            var e = last.charEndExclusive
            while (e > last.charStart && text[e - 1].isWhitespace()) e--
            if (e == last.charStart) {
                nonEmpty.removeAt(lastIndex)
            } else {
                nonEmpty[lastIndex] = last.copy(charEndExclusive = e)
                break
            }
        }
        if (nonEmpty.isEmpty()) return null

        // Validate source provenance and UTF-16 boundaries for every spanned slice.
        var previousSourceEnd: TextSourcePosition? = null
        for (slice in nonEmpty) {
            val paragraph = paragraphs[slice.paragraphIndex]
            val source = paragraph.source ?: return null
            if (source.charEndExclusive - source.charStart != paragraph.text.length) return null
            if (!isValidUtf16Boundary(paragraph.text, slice.charStart)) return null
            if (!isValidUtf16Boundary(paragraph.text, slice.charEndExclusive)) return null
            val sliceStartPos = TextSourcePosition(source.chapterIndex, source.blockIndex, source.charStart + slice.charStart)
            val sliceEndPos = TextSourcePosition(source.chapterIndex, source.blockIndex, source.charStart + slice.charEndExclusive)
            if (sliceStartPos >= sliceEndPos) return null
            if (previousSourceEnd != null && sliceStartPos < previousSourceEnd) return null
            previousSourceEnd = sliceEndPos
        }

        val firstSlice = nonEmpty.first()
        val lastSlice = nonEmpty.last()
        val firstSource = paragraphs[firstSlice.paragraphIndex].source ?: return null
        val lastSource = paragraphs[lastSlice.paragraphIndex].source ?: return null
        val startPos = TextSourcePosition(firstSource.chapterIndex, firstSource.blockIndex, firstSource.charStart + firstSlice.charStart)
        val endPos = TextSourcePosition(lastSource.chapterIndex, lastSource.blockIndex, lastSource.charStart + lastSlice.charEndExclusive)
        if (startPos >= endPos) return null

        val wordRange = resolveEnclosingWordRange(paragraphs, nonEmpty) ?: return null
        val selectedText = nonEmpty.joinToString("\n\n") { slice ->
            paragraphs[slice.paragraphIndex].text.substring(slice.charStart, slice.charEndExclusive)
        }
        if (selectedText.isBlank()) return null

        return ExactTextSelection(
            text = selectedText,
            range = TextSourceRange(
                start = startPos,
                endExclusive = endPos,
                wordRange = wordRange,
            ),
        )
    }

    /**
     * Intersects an immutable [TextSourceRange] with a visible [TextParagraph] fragment, returning
     * paragraph-local UTF-16 coordinates `[start, endExclusive)` or null when disjoint or invalid.
     */
    fun intersect(range: TextSourceRange, paragraph: TextParagraph): TextCharRange? {
        val source = paragraph.source ?: return null
        if (source.charEndExclusive - source.charStart != paragraph.text.length) return null
        val fragmentStart = TextSourcePosition(source.chapterIndex, source.blockIndex, source.charStart)
        val fragmentEnd = TextSourcePosition(source.chapterIndex, source.blockIndex, source.charEndExclusive)
        if (range.endExclusive <= fragmentStart || range.start >= fragmentEnd) return null

        val overlapStart = if (range.start > fragmentStart) range.start else fragmentStart
        val overlapEnd = if (range.endExclusive < fragmentEnd) range.endExclusive else fragmentEnd
        val localStart = overlapStart.charOffset - source.charStart
        val localEnd = overlapEnd.charOffset - source.charStart
        if (localStart < 0 || localEnd > paragraph.text.length || localStart >= localEnd) return null
        if (!isValidUtf16Boundary(paragraph.text, localStart) || !isValidUtf16Boundary(paragraph.text, localEnd)) {
            return null
        }
        return TextCharRange(localStart, localEnd)
    }

    /**
     * Extracts the exact text for [range] from the visible [paragraphs], joining spanned paragraphs
     * with a blank line. Returns null when no paragraph fragment intersects [range].
     */
    fun extractExcerpt(range: TextSourceRange, paragraphs: List<TextParagraph>): String? {
        val parts = paragraphs.mapNotNull { paragraph ->
            intersect(range, paragraph)?.let { slice ->
                paragraph.text.substring(slice.start, slice.endExclusive)
            }
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n\n")?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun resolveEnclosingWordRange(
        paragraphs: List<TextParagraph>,
        slices: List<TrimmedSlice>,
    ): WordRange? {
        var minWord = Int.MAX_VALUE
        var maxWord = Int.MIN_VALUE

        for (slice in slices) {
            val source = paragraphs[slice.paragraphIndex].source ?: return null
            val blockSelStart = source.charStart + slice.charStart
            val blockSelEnd = source.charStart + slice.charEndExclusive
            for (word in source.words) {
                if (word.charEndExclusive > blockSelStart && word.charStart < blockSelEnd) {
                    if (word.wordIndex < minWord) minWord = word.wordIndex
                    if (word.wordIndex > maxWord) maxWord = word.wordIndex
                }
            }
        }
        if (minWord <= maxWord) return WordRange(minWord, maxWord + 1)

        // Punctuation-only selection between or adjacent to words: anchor to nearest words in the spanned fragments.
        val firstSlice = slices.first()
        val lastSlice = slices.last()
        val firstSource = paragraphs[firstSlice.paragraphIndex].source ?: return null
        val lastSource = paragraphs[lastSlice.paragraphIndex].source ?: return null
        val startAnchor = nearestWordIndex(firstSource, firstSource.charStart + firstSlice.charStart)
            ?: nearestWordIndex(lastSource, lastSource.charStart + lastSlice.charEndExclusive)
            ?: return null
        val endAnchor = nearestWordIndex(lastSource, lastSource.charStart + lastSlice.charEndExclusive)
            ?: startAnchor
        val low = minOf(startAnchor, endAnchor)
        val high = maxOf(startAnchor, endAnchor)
        return WordRange(low, high + 1)
    }

    private fun nearestWordIndex(source: TextParagraphSource, blockCharOffset: Int): Int? {
        if (source.words.isEmpty()) return null
        val preceding = source.words.lastOrNull { it.charEndExclusive <= blockCharOffset }
        if (preceding != null) return preceding.wordIndex
        return source.words.first().wordIndex
    }

    private fun isCombiningMark(codePoint: Int): Boolean {
        val type = Character.getType(codePoint).toByte()
        return type == Character.NON_SPACING_MARK ||
            type == Character.COMBINING_SPACING_MARK ||
            type == Character.ENCLOSING_MARK
    }

    private data class TrimmedSlice(
        val paragraphIndex: Int,
        val charStart: Int,
        val charEndExclusive: Int,
    )
}
