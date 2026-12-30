package dev.readonmob.reader.profile

import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.lookup.foldLookupKey
import dev.readonmob.reader.lookup.normalizeLookupKey
import dev.readonmob.reader.text.WordRange
import java.util.Locale
import kotlin.math.ln

/** One spelling with every record saved for it, oldest first. */
internal data class SavedWord(val key: String, val spelling: String, val english: Boolean, val records: List<VocabularyEntity>)

internal data class Meaning(val kind: String?, val text: String)

/** The book Books shows first, with the saved place in it. */
internal data class CurrentPlace(val bookId: String, val word: Int, val words: Int)

internal data class WordPlace(val bookId: String, val word: Int)

/** A number stands only where it comes from two books or more. From one book it would hint at which parts earned credit. */
internal sealed interface Met {
    data object Nowhere : Met
    data class InOneBook(val bookId: String) : Met
    data class Times(val times: Int, val books: Int) : Met
}

internal data class Ahead(val bookId: String, val places: Int, val nearTheEnd: Boolean)

/** [weight] only sets the size of the word. [sentences] has one place for each book, and the saved one comes first. */
internal data class WordCount(val weight: Int, val met: Met, val ahead: Ahead?, val sentences: List<WordPlace>)

internal object WordCounts {
    private const val SMALLEST = 23f
    private const val LARGEST = 48f

    /** Older saves hold the start of the passage. The word is then the first one of its kind after it. */
    private const val PASSAGE = 150
    private val KIND = Regex("([a-z][a-z .]{1,19}) \u00b7 (.+)", RegexOption.DOT_MATCHES_ALL)

    /** Each different word once, in alphabetical order without regard to accents. */
    fun entries(vocabulary: List<VocabularyEntity>): List<SavedWord> =
        vocabulary.groupBy { normalizeLookupKey(it.word).ifEmpty { it.word.trim().lowercase(Locale.ROOT) } }
            .map { (key, saved) ->
                val records = saved.sortedWith(compareBy({ it.createdAtMillis }, { it.id }))
                SavedWord(key, records[0].word.trim(), records.any { it.language.trim().lowercase(Locale.ROOT).startsWith("en") }, records)
            }
            .map { foldLookupKey(it.key) to it }
            .sortedWith(compareBy({ it.first }, { it.second.key }))
            .map { it.second }

    /** The app saves a meaning as "noun · A small bag". */
    fun meaning(definition: String): Meaning =
        KIND.matchEntire(definition.trim())?.let { Meaning(it.groupValues[1], it.groupValues[2].trim()) } ?: Meaning(null, definition.trim())

    /** The drawn sizes: 23 at two times or fewer and 48 at 85 or more. The scale is fixed, so a new word moves no other. */
    fun size(weight: Int): Float =
        SMALLEST + (LARGEST - SMALLEST) * (ln(weight.coerceAtLeast(2) / 2f) / ln(42.5f)).coerceAtMost(1f)

    fun matching(words: List<SavedWord>, query: String): List<SavedWord> {
        val letters = foldLookupKey(normalizeLookupKey(query))
        if (letters.isEmpty()) return words
        return words.filter { word ->
            letters in foldLookupKey(word.key) || word.records.any { letters in foldLookupKey(normalizeLookupKey(meaning(it.definition).text)) }
        }
    }

    /**
     * A word is met where its text earned credit in any reading, and where it was saved. [places] holds where it stands in
     * each book. What is still ahead follows the saved place only.
     */
    fun count(word: SavedWord, places: Map<String, IntArray>, credit: Map<String, List<WordRange>>, current: CurrentPlace?): WordCount {
        val saved = word.records.filter { it.bookId != null && it.startWord != null }.map { record ->
            val start = requireNotNull(record.startWord)
            val at = places[record.bookId]?.firstOrNull { it >= start && it < start + PASSAGE } ?: start
            WordPlace(requireNotNull(record.bookId), at)
        }
        val met = saved.mapTo(LinkedHashSet()) { it }
        for ((book, standing) in places) {
            val ranges = credit[book] ?: continue
            standing.forEach { at -> if (ranges.any { at >= it.startWord && at < it.endWordExclusive }) met += WordPlace(book, at) }
        }
        // The book that is being read comes last, next to what is still ahead in it.
        val savedIn = saved.mapTo(HashSet()) { it.bookId }
        val books = met.map { it.bookId }.distinct().sortedBy { it == current?.bookId && it !in savedIn }
        return WordCount(
            weight = met.size,
            met = when (books.size) {
                0 -> Met.Nowhere
                1 -> Met.InOneBook(books.first())
                else -> Met.Times(met.size, books.size)
            },
            ahead = current?.let { ahead(it, places[it.bookId] ?: return@let null, saved) },
            sentences = books.map { book -> saved.firstOrNull { it.bookId == book } ?: met.filter { it.bookId == book }.minBy { it.word } },
        )
    }

    private fun ahead(current: CurrentPlace, standing: IntArray, saved: List<WordPlace>): Ahead? {
        val left = standing.filter { at -> at >= current.word && saved.none { it.bookId == current.bookId && it.word == at } }
        return if (left.isEmpty()) null else Ahead(current.bookId, left.size, left.size == 1 && left[0] * 10L >= current.words * 9L)
    }
}

/** The text of one book's cache file: the rule number, then one line for each word that was looked for. */
internal object WordPlaceFile {
    private const val END = "end"

    fun encode(places: Map<String, IntArray>): String = buildString {
        append(WordForms.RULE).append('\n')
        places.forEach { (key, at) -> append(key).append('\t').append(at.joinToString(",")).append('\n') }
        append(END).append('\n')
    }

    /** Null for a file of another rule, or one that was cut off. */
    fun decode(text: String): Map<String, IntArray>? {
        val lines = text.split('\n')
        if (lines.size < 3 || lines[0] != WordForms.RULE.toString() || lines[lines.size - 2] != END || lines.last().isNotEmpty()) return null
        return lines.subList(1, lines.size - 2).associate { line ->
            val key = line.substringBefore('\t')
            val at = line.substringAfter('\t', "")
            key to if (at.isEmpty()) IntArray(0) else at.split(',').map { it.toIntOrNull() ?: return null }.toIntArray()
        }
    }
}
