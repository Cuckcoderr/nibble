package dev.readonmob.reader.data

import dev.readonmob.reader.text.ExactTextSelection
import dev.readonmob.reader.text.SourceWordSpan
import dev.readonmob.reader.text.TextParagraph
import dev.readonmob.reader.text.TextSourceMapper
import dev.readonmob.reader.text.TextSourcePosition
import dev.readonmob.reader.text.TextSourceRange
import dev.readonmob.reader.text.WordRange
import java.util.UUID

/** Immutable indexed source block required for pure overlap splitting and boundary validation. */
internal data class ImmutableSourceBlock(
    val chapterIndex: Int,
    val blockIndex: Int,
    val text: String,
    val words: List<SourceWordSpan>,
)

/** Immutable book source snapshot keyed by `(chapterIndex, blockIndex)` in reading order. */
internal class ImmutableBookSource(
    val bookWordCount: Int,
    blocks: List<ImmutableSourceBlock>,
) {
    val orderedBlocks: List<ImmutableSourceBlock> = blocks.sortedWith(
        compareBy<ImmutableSourceBlock> { it.chapterIndex }.thenBy { it.blockIndex },
    )
    private val blockMap: Map<Pair<Int, Int>, ImmutableSourceBlock> =
        orderedBlocks.associateBy { it.chapterIndex to it.blockIndex }

    fun block(chapterIndex: Int, blockIndex: Int): ImmutableSourceBlock? =
        blockMap[chapterIndex to blockIndex]

    fun blocksBetween(start: TextSourcePosition, endExclusive: TextSourcePosition): List<ImmutableSourceBlock> =
        orderedBlocks.filter { block ->
            val blockStart = TextSourcePosition(block.chapterIndex, block.blockIndex, 0)
            val blockEnd = TextSourcePosition(block.chapterIndex, block.blockIndex, block.text.length)
            blockStart < endExclusive && start < blockEnd
        }

    /** Return the complete marked text even if pagination splits it across two slides. */
    fun excerpt(mark: HighlightEntity): String? {
        if (!HighlightOverlapEngine.isHighlightValidForSource(mark, this)) return null
        val start = mark.startPosition()
        val end = mark.endPosition()
        return blocksBetween(start, end).joinToString("\n\n") { block ->
            val first = if (block.chapterIndex == start.chapterIndex && block.blockIndex == start.blockIndex) {
                mark.startCharOffset
            } else 0
            val last = if (block.chapterIndex == end.chapterIndex && block.blockIndex == end.blockIndex) {
                mark.endCharOffset
            } else block.text.length
            block.text.substring(first, last)
        }.takeIf { it.isNotBlank() }
    }

    companion object {
        fun fromParagraphs(bookWordCount: Int, paragraphs: List<TextParagraph>): ImmutableBookSource {
            val blocksByKey = LinkedHashMap<Pair<Int, Int>, MutableList<TextParagraph>>()
            for (paragraph in paragraphs) {
                val src = paragraph.source ?: continue
                blocksByKey.getOrPut(src.chapterIndex to src.blockIndex) { ArrayList() }.add(paragraph)
            }
            val blocks = blocksByKey.mapNotNull { (key, fragments) ->
                val sorted = fragments.sortedBy { it.source!!.charStart }
                val totalLen = sorted.maxOf { it.source!!.charEndExclusive }
                if (totalLen <= 0) return@mapNotNull null
                val chars = CharArray(totalLen) { ' ' }
                val words = LinkedHashMap<Int, SourceWordSpan>()
                for (fragment in sorted) {
                    val src = fragment.source!!
                    if (src.charEndExclusive - src.charStart != fragment.text.length) continue
                    for (i in fragment.text.indices) {
                        chars[src.charStart + i] = fragment.text[i]
                    }
                    fragment.source.words.forEach { words[it.wordIndex] = it }
                }
                ImmutableSourceBlock(
                    chapterIndex = key.first,
                    blockIndex = key.second,
                    text = String(chars),
                    words = words.values.sortedBy { it.wordIndex },
                )
            }
            return ImmutableBookSource(bookWordCount, blocks)
        }
    }
}

internal enum class HighlightRejectionReason {
    UNKNOWN_BOOK,
    UNKNOWN_MARKER,
    UNKNOWN_CATEGORY,
    EMPTY_OR_UNMAPPABLE_SELECTION,
    INVALID_UTF16_BOUNDARY,
    OUT_OF_BOOK_BOUNDS,
}

internal data class HighlightMutationPlan(
    val bookId: String,
    val selectionRange: TextSourceRange,
    val markerId: String,
    val requiresConfirmation: Boolean,
    val overlappingHighlights: List<HighlightEntity>,
    val removedIds: List<String>,
    val upsertedHighlights: List<HighlightEntity>,
    val categoryId: String? = null,
    /** The note of a mark that the new one covers whole. It goes with the new mark, and so does its category. */
    val carriedNoteId: String? = null,
)

internal sealed interface HighlightPlanResult {
    data class Ready(val plan: HighlightMutationPlan) : HighlightPlanResult
    data class NoChange(val existing: HighlightEntity) : HighlightPlanResult
    data class Invalid(val reason: HighlightRejectionReason) : HighlightPlanResult
}

internal data class HighlightUndoToken(
    val bookId: String,
    val previousHighlights: List<HighlightEntity>,
    val createdOrUpdatedIds: List<String>,
    val expectedAfterState: List<HighlightEntity>,
    val movedNote: MovedNote? = null,
)

/** A note before and after its mark took it to another category. */
internal data class MovedNote(val before: NoteEntity, val after: NoteEntity)

internal sealed interface HighlightCommitResult {
    data class Applied(
        val highlights: List<HighlightEntity>,
        val undoToken: HighlightUndoToken,
    ) : HighlightCommitResult

    data class ConfirmationRequired(val plan: HighlightMutationPlan) : HighlightCommitResult
    data object StalePlan : HighlightCommitResult
    data class Invalid(val reason: HighlightRejectionReason) : HighlightCommitResult
}

internal enum class HighlightUndoResult {
    Restored,
    StaleUndo,
}

/**
 * Pure Kotlin highlight overlap, splitting, recolor, and source validation engine.
 * Preserves unaffected fragments, original mark IDs, creation timestamps, note links, and adjacent marks.
 */
internal object HighlightOverlapEngine {
    fun validateRangeAgainstSource(
        range: TextSourceRange,
        source: ImmutableBookSource,
    ): HighlightRejectionReason? {
        if (range.wordRange.startWord < 0 ||
            range.wordRange.endWordExclusive <= range.wordRange.startWord ||
            range.wordRange.endWordExclusive > source.bookWordCount
        ) {
            return HighlightRejectionReason.OUT_OF_BOOK_BOUNDS
        }
        val startBlock = source.block(range.start.chapterIndex, range.start.blockIndex)
            ?: return HighlightRejectionReason.OUT_OF_BOOK_BOUNDS
        val endBlock = source.block(range.endExclusive.chapterIndex, range.endExclusive.blockIndex)
            ?: return HighlightRejectionReason.OUT_OF_BOOK_BOUNDS
        if (range.start.charOffset !in 0..startBlock.text.length ||
            range.endExclusive.charOffset !in 0..endBlock.text.length
        ) {
            return HighlightRejectionReason.OUT_OF_BOOK_BOUNDS
        }
        if (!TextSourceMapper.isValidUtf16Boundary(startBlock.text, range.start.charOffset) ||
            !TextSourceMapper.isValidUtf16Boundary(endBlock.text, range.endExclusive.charOffset)
        ) {
            return HighlightRejectionReason.INVALID_UTF16_BOUNDARY
        }
        if (resolveTrimmedSubRange(range.start, range.endExclusive, source) == null) {
            return HighlightRejectionReason.EMPTY_OR_UNMAPPABLE_SELECTION
        }
        return null
    }

    fun isHighlightValidForSource(highlight: HighlightEntity, source: ImmutableBookSource): Boolean {
        val range = runCatching { highlight.toTextSourceRange() }.getOrNull() ?: return false
        return validateRangeAgainstSource(range, source) == null
    }

    fun planApply(
        bookId: String,
        existingHighlights: List<HighlightEntity>,
        selection: ExactTextSelection,
        markerId: String,
        source: ImmutableBookSource,
        nowMillis: Long,
        idGenerator: () -> String = { UUID.randomUUID().toString() },
        categoryId: String? = null,
    ): HighlightPlanResult {
        val normalizedMarker = HighlightMarker.fromId(markerId)?.id
            ?: return HighlightPlanResult.Invalid(HighlightRejectionReason.UNKNOWN_MARKER)
        val validationError = validateRangeAgainstSource(selection.range, source)
        if (validationError != null) {
            return HighlightPlanResult.Invalid(validationError)
        }

        val targetStart = selection.range.start
        val targetEnd = selection.range.endExclusive
        val overlapping = existingHighlights
            .filter { it.bookId == bookId && it.overlapsCoordinates(targetStart, targetEnd) }
            .sortedWith(
                compareBy<HighlightEntity> { it.startChapterIndex }
                    .thenBy { it.startBlockIndex }
                    .thenBy { it.startCharOffset }
                    .thenBy { it.id },
            )

        // Case 1: Fresh non-overlapping mark (adjacent marks remain separate untouched records).
        if (overlapping.isEmpty()) {
            val newId = idGenerator()
            val created = buildHighlight(
                id = newId,
                originalMarkId = newId,
                bookId = bookId,
                range = selection.range,
                markerId = normalizedMarker,
                noteId = null,
                createdAtMillis = nowMillis,
                updatedAtMillis = nowMillis,
                categoryId = categoryId,
            )
            return HighlightPlanResult.Ready(
                HighlightMutationPlan(
                    bookId = bookId,
                    selectionRange = selection.range,
                    markerId = normalizedMarker,
                    requiresConfirmation = false,
                    overlappingHighlights = emptyList(),
                    removedIds = emptyList(),
                    upsertedHighlights = listOf(created),
                    categoryId = categoryId,
                ),
            )
        }

        // Case 2: Exact match on one existing mark -> update in place without confirmation.
        if (overlapping.size == 1) {
            val existing = overlapping.single()
            if (existing.startPosition() == targetStart && existing.endPosition() == targetEnd) {
                val nextCategory = existing.categoryAfter(normalizedMarker, categoryId)
                if (existing.markerId == normalizedMarker && existing.categoryId == nextCategory) {
                    return HighlightPlanResult.NoChange(existing)
                }
                val updated = existing.copy(
                    markerId = normalizedMarker,
                    categoryId = nextCategory,
                    updatedAtMillis = maxOf(nowMillis, existing.createdAtMillis),
                )
                return HighlightPlanResult.Ready(
                    HighlightMutationPlan(
                        bookId = bookId,
                        selectionRange = selection.range,
                        markerId = normalizedMarker,
                        requiresConfirmation = false,
                        overlappingHighlights = overlapping,
                        removedIds = emptyList(),
                        upsertedHighlights = listOf(updated),
                        categoryId = categoryId,
                    ),
                )
            }
        }

        // Case 3: Partial overlap, containment, or multi-mark overlap -> requires confirmation.
        val upserts = ArrayList<HighlightEntity>()
        val removedIds = ArrayList<String>()
        val consumedNoteIds = LinkedHashSet<String>()
        val preservedNoteIds = HashSet<String>()

        for (existing in overlapping) {
            val existingStart = existing.startPosition()
            val existingEnd = existing.endPosition()
            val leftRange = if (existingStart < targetStart) {
                resolveTrimmedSubRange(existingStart, targetStart, source)
            } else {
                null
            }
            val rightRange = if (targetEnd < existingEnd) {
                resolveTrimmedSubRange(targetEnd, existingEnd, source)
            } else {
                null
            }

            val kept = listOfNotNull(leftRange, rightRange)
            if (kept.isEmpty()) {
                removedIds.add(existing.id)
                existing.noteId?.let(consumedNoteIds::add)
            } else {
                existing.noteId?.let(preservedNoteIds::add)
            }
            // The first part keeps the ID of the mark.
            kept.forEachIndexed { index, range ->
                upserts.add(
                    buildHighlight(
                        id = if (index == 0) existing.id else idGenerator(),
                        originalMarkId = existing.originalMarkId,
                        bookId = bookId,
                        range = range,
                        markerId = existing.markerId,
                        noteId = existing.noteId,
                        createdAtMillis = existing.createdAtMillis,
                        updatedAtMillis = maxOf(nowMillis, existing.createdAtMillis),
                        categoryId = existing.categoryId,
                    ),
                )
            }
        }

        val unpreservedConsumedNotes = consumedNoteIds - preservedNoteIds
        val carriedNoteId = unpreservedConsumedNotes.singleOrNull()
        val newMarkId = idGenerator()
        upserts.add(
            buildHighlight(
                id = newMarkId,
                originalMarkId = newMarkId,
                bookId = bookId,
                range = selection.range,
                markerId = normalizedMarker,
                noteId = carriedNoteId,
                createdAtMillis = nowMillis,
                updatedAtMillis = nowMillis,
                categoryId = categoryId,
            ),
        )

        return HighlightPlanResult.Ready(
            HighlightMutationPlan(
                bookId = bookId,
                selectionRange = selection.range,
                markerId = normalizedMarker,
                requiresConfirmation = true,
                overlappingHighlights = overlapping,
                removedIds = removedIds,
                upsertedHighlights = upserts,
                categoryId = categoryId,
                carriedNoteId = carriedNoteId,
            ),
        )
    }

    internal fun resolveTrimmedSubRange(
        start: TextSourcePosition,
        endExclusive: TextSourcePosition,
        source: ImmutableBookSource,
    ): TextSourceRange? {
        if (start >= endExclusive) return null
        val blocks = source.blocksBetween(start, endExclusive)
        if (blocks.isEmpty()) return null

        val slices = ArrayList<BlockSlice>()
        for (block in blocks) {
            val blockStart = if (block.chapterIndex == start.chapterIndex && block.blockIndex == start.blockIndex) {
                start.charOffset
            } else {
                0
            }
            val blockEnd = if (block.chapterIndex == endExclusive.chapterIndex && block.blockIndex == endExclusive.blockIndex) {
                endExclusive.charOffset
            } else {
                block.text.length
            }
            if (blockStart < 0 || blockEnd > block.text.length || blockStart >= blockEnd) continue
            slices.add(BlockSlice(block, blockStart, blockEnd))
        }
        if (slices.isEmpty()) return null

        while (slices.isNotEmpty()) {
            val first = slices.first()
            var s = first.charStart
            while (s < first.charEndExclusive && first.block.text[s].isWhitespace()) s++
            if (s == first.charEndExclusive) {
                slices.removeAt(0)
            } else {
                slices[0] = first.copy(charStart = s)
                break
            }
        }
        while (slices.isNotEmpty()) {
            val lastIdx = slices.lastIndex
            val last = slices[lastIdx]
            var e = last.charEndExclusive
            while (e > last.charStart && last.block.text[e - 1].isWhitespace()) e--
            if (e == last.charStart) {
                slices.removeAt(lastIdx)
            } else {
                slices[lastIdx] = last.copy(charEndExclusive = e)
                break
            }
        }
        if (slices.isEmpty()) return null

        val first = slices.first()
        val last = slices.last()
        if (!TextSourceMapper.isValidUtf16Boundary(first.block.text, first.charStart) ||
            !TextSourceMapper.isValidUtf16Boundary(last.block.text, last.charEndExclusive)
        ) {
            return null
        }

        val trimmedStart = TextSourcePosition(first.block.chapterIndex, first.block.blockIndex, first.charStart)
        val trimmedEnd = TextSourcePosition(last.block.chapterIndex, last.block.blockIndex, last.charEndExclusive)
        if (trimmedStart >= trimmedEnd) return null

        val wordRange = resolveEnclosingWordRange(slices, source.bookWordCount) ?: return null
        return TextSourceRange(trimmedStart, trimmedEnd, wordRange)
    }

    private fun resolveEnclosingWordRange(slices: List<BlockSlice>, bookWordCount: Int): WordRange? {
        var minWord = Int.MAX_VALUE
        var maxWord = Int.MIN_VALUE
        for (slice in slices) {
            for (word in slice.block.words) {
                if (word.charEndExclusive > slice.charStart && word.charStart < slice.charEndExclusive) {
                    if (word.wordIndex < minWord) minWord = word.wordIndex
                    if (word.wordIndex > maxWord) maxWord = word.wordIndex
                }
            }
        }
        val range = if (minWord <= maxWord) {
            WordRange(minWord, maxWord + 1)
        } else {
            val first = slices.first()
            val last = slices.last()
            val startAnchor = nearestWordIndex(first.block.words, first.charStart)
                ?: nearestWordIndex(last.block.words, last.charEndExclusive)
                ?: return null
            val endAnchor = nearestWordIndex(last.block.words, last.charEndExclusive) ?: startAnchor
            WordRange(minOf(startAnchor, endAnchor), maxOf(startAnchor, endAnchor) + 1)
        }
        if (range.startWord < 0 || range.endWordExclusive > bookWordCount || range.startWord >= range.endWordExclusive) {
            return null
        }
        return range
    }

    private fun nearestWordIndex(words: List<SourceWordSpan>, charOffset: Int): Int? {
        if (words.isEmpty()) return null
        val preceding = words.lastOrNull { it.charEndExclusive <= charOffset }
        return preceding?.wordIndex ?: words.first().wordIndex
    }

    private fun buildHighlight(
        id: String,
        originalMarkId: String,
        bookId: String,
        range: TextSourceRange,
        markerId: String,
        noteId: String?,
        createdAtMillis: Long,
        updatedAtMillis: Long,
        categoryId: String?,
    ): HighlightEntity = HighlightEntity(
        id = id,
        originalMarkId = originalMarkId,
        bookId = bookId,
        startWord = range.wordRange.startWord,
        endWordExclusive = range.wordRange.endWordExclusive,
        startChapterIndex = range.start.chapterIndex,
        startBlockIndex = range.start.blockIndex,
        startCharOffset = range.start.charOffset,
        endChapterIndex = range.endExclusive.chapterIndex,
        endBlockIndex = range.endExclusive.blockIndex,
        endCharOffset = range.endExclusive.charOffset,
        markerId = markerId,
        noteId = noteId,
        createdAtMillis = createdAtMillis,
        updatedAtMillis = updatedAtMillis,
        categoryId = categoryId,
    )

    private data class BlockSlice(
        val block: ImmutableSourceBlock,
        val charStart: Int,
        val charEndExclusive: Int,
    )
}
