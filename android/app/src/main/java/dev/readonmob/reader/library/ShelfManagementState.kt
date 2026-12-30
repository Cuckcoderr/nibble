package dev.readonmob.reader.library

internal data class ShelfSelectionDraft(
    val bookId: String,
    val selectedShelfIds: Set<String>,
) {
    fun toggle(shelfId: String): ShelfSelectionDraft = copy(
        selectedShelfIds = if (shelfId in selectedShelfIds) {
            selectedShelfIds - shelfId
        } else {
            selectedShelfIds + shelfId
        },
    )

    fun isSelected(shelfId: String): Boolean = shelfId in selectedShelfIds

    fun visibleSelectedCount(availableShelfIds: Set<String>): Int =
        selectedShelfIds.count { it in availableShelfIds }

    fun committedSelection(availableShelfIds: Set<String>): Set<String> =
        selectedShelfIds.filterTo(LinkedHashSet()) { it in availableShelfIds }

    companion object {
        fun fromInitial(bookId: String, selectedShelfIds: Set<String>): ShelfSelectionDraft =
            ShelfSelectionDraft(bookId = bookId, selectedShelfIds = LinkedHashSet(selectedShelfIds))
    }
}

internal data class ShelfBookDescriptor(
    val id: String,
    val title: String,
    val author: String?,
    val importedAtMillis: Long,
)

internal data class DistinguishedBookLabel(
    val accessibleLabel: String,
    val editionDetail: String?,
    val expandTitleLines: Boolean,
)

internal data class ShelfNameDescriptor(
    val id: String,
    val name: String,
    val createdAtMillis: Long,
)

internal data class ShelfMoveAvailability(
    val canMoveUp: Boolean,
    val canMoveDown: Boolean,
)

internal data class PendingShelfMove(
    val bookId: String,
    val fromIndex: Int,
    val targetIndex: Int,
    val direction: Int,
    val previousFirstVisibleIndex: Int,
    val previousFirstVisibleOffset: Int,
    val previousVisibleIndices: IntRange,
)

internal data class ConfirmedShelfMove(
    val bookId: String,
    val bookLabel: String,
    val position: Int,
    val total: Int,
    val positionText: String,
    val sequence: Int,
)

internal data class ShelfScrollAdjustment(
    val targetFirstVisibleIndex: Int,
    val targetFirstVisibleOffset: Int,
)

internal sealed interface ShelfMoveReconciliation {
    data object StillPending : ShelfMoveReconciliation
    data object Dropped : ShelfMoveReconciliation
    data class Confirmed(
        val move: ConfirmedShelfMove,
        val scrollAdjustment: ShelfScrollAdjustment?,
    ) : ShelfMoveReconciliation
}

internal object ShelfPositionFormatter {
    private val ordinalWords = listOf(
        "First",
        "Second",
        "Third",
        "Fourth",
        "Fifth",
        "Sixth",
        "Seventh",
        "Eighth",
        "Ninth",
        "Tenth",
        "Eleventh",
        "Twelfth",
        "Thirteenth",
        "Fourteenth",
        "Fifteenth",
        "Sixteenth",
        "Seventeenth",
        "Eighteenth",
        "Nineteenth",
        "Twentieth",
    )

    private val cardinalWords = listOf(
        "one",
        "two",
        "three",
        "four",
        "five",
        "six",
        "seven",
        "eight",
        "nine",
        "ten",
        "eleven",
        "twelve",
        "thirteen",
        "fourteen",
        "fifteen",
        "sixteen",
        "seventeen",
        "eighteen",
        "nineteen",
        "twenty",
    )

    fun formatPositionOfTotal(position: Int, total: Int): String {
        require(position >= 1 && total >= position) {
            "Position $position must be within 1..$total"
        }
        return if (total <= ordinalWords.size) {
            "${ordinalWords[position - 1]} of ${cardinalWords[total - 1]}"
        } else {
            "${numericOrdinal(position)} of $total"
        }
    }

    fun formatCompactPosition(position: Int, total: Int): String {
        require(position >= 1 && total >= position) {
            "Position $position must be within 1..$total"
        }
        return "$position of $total"
    }

    private fun numericOrdinal(value: Int): String {
        val mod100 = value % 100
        val suffix = if (mod100 in 11..13) {
            "th"
        } else {
            when (value % 10) {
                1 -> "st"
                2 -> "nd"
                3 -> "rd"
                else -> "th"
            }
        }
        return "$value$suffix"
    }
}

internal object ShelfReorderScrollPlanner {
    fun planAfterMove(
        previousFirstVisibleIndex: Int,
        previousFirstVisibleOffset: Int,
        previousVisibleIndices: IntRange,
        movedToIndex: Int,
        totalCount: Int,
    ): ShelfScrollAdjustment? {
        if (totalCount <= 0 || movedToIndex !in 0 until totalCount) return null
        if (previousVisibleIndices.isEmpty()) {
            return ShelfScrollAdjustment(
                targetFirstVisibleIndex = previousFirstVisibleIndex.coerceIn(0, totalCount - 1),
                targetFirstVisibleOffset = previousFirstVisibleOffset.coerceAtLeast(0),
            )
        }
        return when {
            movedToIndex < previousVisibleIndices.first -> ShelfScrollAdjustment(
                targetFirstVisibleIndex = movedToIndex,
                targetFirstVisibleOffset = 0,
            )
            movedToIndex > previousVisibleIndices.last -> {
                val visibleCount = (previousVisibleIndices.last - previousVisibleIndices.first + 1).coerceAtLeast(1)
                val targetFirst = (movedToIndex - visibleCount + 1).coerceIn(0, totalCount - 1)
                ShelfScrollAdjustment(
                    targetFirstVisibleIndex = targetFirst,
                    targetFirstVisibleOffset = 0,
                )
            }
            else -> ShelfScrollAdjustment(
                targetFirstVisibleIndex = previousFirstVisibleIndex.coerceIn(0, totalCount - 1),
                targetFirstVisibleOffset = previousFirstVisibleOffset.coerceAtLeast(0),
            )
        }
    }
}

internal object ShelfReorderState {
    fun moveAvailability(index: Int, totalCount: Int): ShelfMoveAvailability {
        if (totalCount <= 1 || index !in 0 until totalCount) {
            return ShelfMoveAvailability(canMoveUp = false, canMoveDown = false)
        }
        return ShelfMoveAvailability(
            canMoveUp = index > 0,
            canMoveDown = index < totalCount - 1,
        )
    }

    fun requestMove(
        books: List<ShelfBookDescriptor>,
        bookId: String,
        direction: Int,
        firstVisibleIndex: Int,
        firstVisibleOffset: Int,
        visibleIndices: IntRange,
    ): PendingShelfMove? {
        if (direction == 0) return null
        val fromIndex = books.indexOfFirst { it.id == bookId }
        if (fromIndex < 0) return null
        val step = if (direction > 0) 1 else -1
        val targetIndex = fromIndex + step
        if (targetIndex !in books.indices) return null
        return PendingShelfMove(
            bookId = bookId,
            fromIndex = fromIndex,
            targetIndex = targetIndex,
            direction = step,
            previousFirstVisibleIndex = firstVisibleIndex.coerceAtLeast(0),
            previousFirstVisibleOffset = firstVisibleOffset.coerceAtLeast(0),
            previousVisibleIndices = visibleIndices,
        )
    }

    fun reconcileMove(
        pending: PendingShelfMove,
        updatedBooks: List<ShelfBookDescriptor>,
        labelsByBookId: Map<String, DistinguishedBookLabel>,
        nextSequence: Int,
    ): ShelfMoveReconciliation {
        val currentIndex = updatedBooks.indexOfFirst { it.id == pending.bookId }
        if (currentIndex < 0) return ShelfMoveReconciliation.Dropped
        if (currentIndex == pending.fromIndex) return ShelfMoveReconciliation.StillPending

        val position = currentIndex + 1
        val total = updatedBooks.size
        val bookLabel = labelsByBookId[pending.bookId]?.accessibleLabel
            ?: updatedBooks[currentIndex].title.trim()
        val confirmed = ConfirmedShelfMove(
            bookId = pending.bookId,
            bookLabel = bookLabel,
            position = position,
            total = total,
            positionText = ShelfPositionFormatter.formatPositionOfTotal(position, total),
            sequence = nextSequence,
        )
        val scrollAdjustment = ShelfReorderScrollPlanner.planAfterMove(
            previousFirstVisibleIndex = pending.previousFirstVisibleIndex,
            previousFirstVisibleOffset = pending.previousFirstVisibleOffset,
            previousVisibleIndices = pending.previousVisibleIndices,
            movedToIndex = currentIndex,
            totalCount = total,
        )
        return ShelfMoveReconciliation.Confirmed(confirmed, scrollAdjustment)
    }
}

internal object ShelfBookDisambiguator {
    private const val SIMILAR_PREFIX_THRESHOLD = 20
    private val whitespaceRegex = Regex("\\s+")

    fun distinguish(
        books: List<ShelfBookDescriptor>,
        unknownAuthorLabel: String,
        editionLabel: (Int) -> String,
    ): Map<String, DistinguishedBookLabel> {
        if (books.isEmpty()) return emptyMap()
        val normalizedTitles = books.associate { it.id to normalize(it.title) }
        val normalizedAuthors = books.associate { it.id to normalize(it.author.orEmpty()) }
        val titleGroups = books.groupBy { normalizedTitles.getValue(it.id) }
        val similarPeers = findSimilarPeers(books, normalizedTitles)
        val result = LinkedHashMap<String, DistinguishedBookLabel>(books.size)

        titleGroups.forEach { (_, group) ->
            if (group.size == 1) {
                val book = group.single()
                val peers = similarPeers[book.id].orEmpty()
                val isSimilar = peers.isNotEmpty()
                val cleanTitle = book.title.trim()
                val cleanAuthor = book.author?.trim()?.takeIf { it.isNotEmpty() }
                val ownAuthorNorm = normalizedAuthors.getValue(book.id)
                val differsInAuthor = isSimilar && cleanAuthor != null && peers.any { peerId ->
                    normalizedAuthors.getValue(peerId) != ownAuthorNorm
                }
                result[book.id] = DistinguishedBookLabel(
                    accessibleLabel = if (differsInAuthor) "$cleanTitle, $cleanAuthor" else cleanTitle,
                    editionDetail = null,
                    expandTitleLines = isSimilar,
                )
            } else {
                val authorGroups = group.groupBy { normalizedAuthors.getValue(it.id) }
                authorGroups.forEach { (normAuthor, sameAuthorBooks) ->
                    if (sameAuthorBooks.size == 1) {
                        val book = sameAuthorBooks.single()
                        val cleanTitle = book.title.trim()
                        val cleanAuthor = book.author?.trim()?.takeIf { it.isNotEmpty() }
                        val detail = if (normAuthor.isEmpty()) unknownAuthorLabel else null
                        val label = if (cleanAuthor != null) {
                            "$cleanTitle, $cleanAuthor"
                        } else {
                            "$cleanTitle, $unknownAuthorLabel"
                        }
                        result[book.id] = DistinguishedBookLabel(
                            accessibleLabel = label,
                            editionDetail = detail,
                            expandTitleLines = true,
                        )
                    } else {
                        val ordered = sameAuthorBooks.sortedWith(
                            compareBy<ShelfBookDescriptor>({ it.importedAtMillis }, { it.id }),
                        )
                        ordered.forEachIndexed { idx, book ->
                            val cleanTitle = book.title.trim()
                            val cleanAuthor = book.author?.trim()?.takeIf { it.isNotEmpty() }
                            val edition = editionLabel(idx + 1)
                            val label = if (cleanAuthor != null) {
                                "$cleanTitle, $cleanAuthor, $edition"
                            } else {
                                "$cleanTitle, $edition"
                            }
                            result[book.id] = DistinguishedBookLabel(
                                accessibleLabel = label,
                                editionDetail = edition,
                                expandTitleLines = true,
                            )
                        }
                    }
                }
            }
        }
        return result
    }

    private fun findSimilarPeers(
        books: List<ShelfBookDescriptor>,
        normalizedTitles: Map<String, String>,
    ): Map<String, Set<String>> {
        val peers = HashMap<String, MutableSet<String>>()
        for (i in books.indices) {
            val a = books[i]
            val titleA = normalizedTitles.getValue(a.id)
            for (j in (i + 1) until books.size) {
                val b = books[j]
                val titleB = normalizedTitles.getValue(b.id)
                if (titleA == titleB) continue
                if (areSimilarTitles(titleA, titleB)) {
                    peers.getOrPut(a.id) { LinkedHashSet() }.add(b.id)
                    peers.getOrPut(b.id) { LinkedHashSet() }.add(a.id)
                }
            }
        }
        return peers
    }

    private fun areSimilarTitles(first: String, second: String): Boolean {
        if (first.isEmpty() || second.isEmpty()) return false
        val shorter = if (first.length <= second.length) first else second
        val longer = if (first.length <= second.length) second else first
        if (longer.startsWith(shorter) && longer.length > shorter.length) {
            val nextChar = longer[shorter.length]
            if (!nextChar.isLetterOrDigit()) return true
        }
        var prefix = 0
        val limit = minOf(first.length, second.length)
        while (prefix < limit && first[prefix] == second[prefix]) {
            prefix++
        }
        return prefix >= SIMILAR_PREFIX_THRESHOLD
    }

    private fun normalize(text: String): String =
        text.trim().replace(whitespaceRegex, " ").lowercase()
}

internal object ShelfNameDisambiguator {
    private val whitespaceRegex = Regex("\\s+")

    fun distinguish(
        shelves: List<ShelfNameDescriptor>,
        duplicateDetail: (Int) -> String,
    ): Map<String, String> {
        if (shelves.isEmpty()) return emptyMap()
        val groups = shelves.groupBy { it.name.trim().replace(whitespaceRegex, " ").lowercase() }
        val result = LinkedHashMap<String, String>(shelves.size)
        groups.forEach { (_, group) ->
            if (group.size == 1) {
                val shelf = group.single()
                result[shelf.id] = shelf.name
            } else {
                val ordered = group.sortedWith(
                    compareBy<ShelfNameDescriptor>({ it.createdAtMillis }, { it.id }),
                )
                ordered.forEachIndexed { index, shelf ->
                    result[shelf.id] = "${shelf.name.trim()} (${duplicateDetail(index + 1)})"
                }
            }
        }
        return result
    }
}
