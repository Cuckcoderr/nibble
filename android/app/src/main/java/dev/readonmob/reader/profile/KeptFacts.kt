package dev.readonmob.reader.profile


/** A marked passage, before its text is read. [madeOn] is the local day of the mark. */
internal data class KeptMark(val id: String, val bookId: String, val startWord: Int, val madeOn: Long)

internal data class FinishedBook(
    val bookId: String, val title: String, val author: String?, val words: Int, val times: Int, val lastFinishedAtMillis: Long,
)

internal object KeptFacts {
    private const val MOST_STILL_TO_COME = 3

    /**
     * The passage of the day. Each day moves on to the next mark. [places] holds every book that was never finished, with
     * its saved place, and a mark after that place is never shown. A mark made today waits for tomorrow, so the choice
     * stays the same all day.
     */
    fun passage(marks: List<KeptMark>, places: Map<String, Int?>, today: Long): KeptMark? {
        val passed = marks.filter { it.bookId !in places || it.startWord < (places[it.bookId] ?: 0) }
        val turn = passed.filter { it.madeOn < today }.ifEmpty { passed }.sortedBy { it.id }
        return if (turn.isEmpty()) null else turn[Math.floorMod(today, turn.size.toLong()).toInt()]
    }

    fun finishedBooks(finishes: List<ClassifiedFinish>): List<FinishedBook> =
        finishes.map { it.run }.groupBy { it.bookId }.values
            .map { runs -> FinishedBook(runs[0].bookId, runs[0].title, runs[0].author, runs[0].wordCount, runs.size, runs.maxOf { it.finishedAtMillis }) }
            .sortedWith(compareByDescending<FinishedBook> { it.lastFinishedAtMillis }.thenBy { it.bookId })

    /** Saved words that stand after the saved place in the current book, newest saved first. */
    fun stillToCome(words: List<SavedWord>, counts: Map<String, WordCount>): List<SavedWord> =
        words.filter { counts[it.key]?.ahead != null }
            .sortedWith(compareByDescending<SavedWord> { word -> word.records.maxOf { it.createdAtMillis } }.thenBy { it.key })
            .take(MOST_STILL_TO_COME)
}
