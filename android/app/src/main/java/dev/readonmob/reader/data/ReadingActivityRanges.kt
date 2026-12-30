package dev.readonmob.reader.data

data class WordRangeInput(
    val startWord: Int,
    val endWordExclusive: Int,
) {
    val wordCount: Int get() = (endWordExclusive - startWord).coerceAtLeast(0)
}

data class ReadingVisitCommit(
    val newlyCreditedWords: Int,
    val runActiveDeltaMillis: Long,
    val dailyActiveDeltaMillis: Long,
    val dailyWordActivityDelta: Int,
    val dayEpoch: Long?,
) {
    val hasChanges: Boolean
        get() = newlyCreditedWords > 0 || runActiveDeltaMillis > 0L || dailyActiveDeltaMillis > 0L || dailyWordActivityDelta > 0

    companion object {
        val EMPTY = ReadingVisitCommit(
            newlyCreditedWords = 0,
            runActiveDeltaMillis = 0L,
            dailyActiveDeltaMillis = 0L,
            dailyWordActivityDelta = 0,
            dayEpoch = null,
        )
    }
}

internal data class CoalescedRangeDelta(
    val mergedStart: Int,
    val mergedEnd: Int,
    val newlyCredited: Int,
)

internal object ReadingActivityRanges {
    fun normalizeAndValidate(ranges: List<WordRangeInput>, bookWordCount: Int): List<WordRangeInput> {
        require(bookWordCount > 0) { "A book needs readable words." }
        for (range in ranges) {
            require(range.startWord >= 0 && range.startWord < range.endWordExclusive && range.endWordExclusive <= bookWordCount) {
                "Reading credit needs a nonempty word range inside the book."
            }
        }
        if (ranges.size <= 1) return ranges
        val sorted = ranges.sortedWith(compareBy<WordRangeInput> { it.startWord }.thenBy { it.endWordExclusive })
        val merged = ArrayList<WordRangeInput>(sorted.size)
        var current = sorted.first()
        for (index in 1 until sorted.size) {
            val next = sorted[index]
            if (next.startWord <= current.endWordExclusive) {
                current = WordRangeInput(current.startWord, maxOf(current.endWordExclusive, next.endWordExclusive))
            } else {
                merged.add(current)
                current = next
            }
        }
        merged.add(current)
        return merged
    }

    fun coalesceWithTouching(
        startWord: Int,
        endWordExclusive: Int,
        touching: List<ReadWordRangeEntity>,
    ): CoalescedRangeDelta {
        val mergedStart = minOf(startWord, touching.minOfOrNull { it.startWord } ?: startWord)
        val mergedEnd = maxOf(endWordExclusive, touching.maxOfOrNull { it.endWordExclusive } ?: endWordExclusive)
        val existingWords = touching.sumOf { it.endWordExclusive - it.startWord }
        val newlyCredited = (mergedEnd - mergedStart - existingWords).coerceAtLeast(0)
        return CoalescedRangeDelta(mergedStart, mergedEnd, newlyCredited)
    }

    fun addDayActivity(
        existing: ReadingActivityDayEntity?,
        dayEpoch: Long,
        activeMillis: Long,
        creditedWords: Int,
    ): ReadingActivityDayEntity = ReadingActivityDayEntity(
        dayEpoch = dayEpoch,
        activeMillis = (existing?.activeMillis ?: 0L) + activeMillis.coerceAtLeast(0L),
        creditedWords = (existing?.creditedWords ?: 0) + creditedWords.coerceAtLeast(0),
    )

    fun mergeDayActivity(
        existing: ReadingActivityDayEntity?,
        incoming: ReadingActivityDayEntity,
    ): ReadingActivityDayEntity = ReadingActivityDayEntity(
        dayEpoch = incoming.dayEpoch,
        activeMillis = maxOf(existing?.activeMillis ?: 0L, incoming.activeMillis),
        creditedWords = maxOf(existing?.creditedWords ?: 0, incoming.creditedWords),
    )

    fun buildCommit(
        newlyCredited: Int,
        activeDeltaMillis: Long,
        qualifiedWords: Int,
        dayEpoch: Long,
    ): ReadingVisitCommit = ReadingVisitCommit(
        newlyCreditedWords = newlyCredited,
        runActiveDeltaMillis = activeDeltaMillis,
        dailyActiveDeltaMillis = if (qualifiedWords > 0) activeDeltaMillis else 0L,
        dailyWordActivityDelta = qualifiedWords,
        dayEpoch = if (qualifiedWords > 0) dayEpoch else null,
    )
}
