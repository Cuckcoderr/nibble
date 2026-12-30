package dev.readonmob.reader.profile

import android.app.Application
import android.os.Process
import android.os.SystemClock
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.lifecycle.AndroidViewModel
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.data.BookName
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.library.CurrentBook
import dev.readonmob.reader.text.TextBookIndex
import dev.readonmob.reader.text.WordRange
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** The saved words with their counts. [ready] has the words whose count is complete, and only they show a number. */
internal data class SavedWords(
    val words: List<SavedWord> = emptyList(),
    val counts: Map<String, WordCount> = emptyMap(),
    val ready: Set<String> = emptySet(),
    val counting: Boolean = false,
    val books: Map<String, BookName> = emptyMap(),
    val widths: WordWidths? = null,
) {
    fun word(key: String): SavedWord? = words.firstOrNull { it.key == key }
}

/** A sentence with the word, and the place in the book where it stands. The sentence is null when the book's text is gone. */
internal data class FoundSentence(val place: WordPlace, val book: BookName, val sentence: WordSentence?)

/**
 * Counts how often the reader has met each saved word. [follow] runs only while Profile is in front. Leaving stops it after
 * one section, and the books that are done stay done.
 */
internal class SavedWordsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ReaderApplication
    private val dao = app.database.progressDao()
    private val places = WordPlaces(File(application.cacheDir, "word-places"), app.epubImporter::indexDirectory)
    private val worker = lazy {
        Executors.newSingleThreadExecutor { work ->
            Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                work.run()
            }, "word-places").apply { isDaemon = true }
        }.asCoroutineDispatcher()
    }
    private val widths = WordWidths(createFontFamilyResolver(application))
    private val quiet = QuietTime(CALM_MS, SystemClock::uptimeMillis)
    private val shown = MutableStateFlow(SavedWords())
    val state: StateFlow<SavedWords> = shown.asStateFlow()

    private class Records(val books: Map<String, BookName>, val credit: Map<String, List<WordRange>>, val current: CurrentPlace?)

    /** The reader touches Profile. The search stops after its paragraph and goes on when a swipe has run out. */
    fun touched() = quiet.touched()

    /** The words as they were before one was deleted, for the page in [first]. */
    private var held: Pair<String, SavedWords>? = null

    fun hold(page: String, words: SavedWords) { held = page to words }
    fun held(page: String): SavedWords? = held?.takeIf { it.first == page }?.second

    /** Shows the words with the counts that are known. The rest are counted only with [count]. */
    suspend fun follow(vocabulary: List<VocabularyEntity>, count: Boolean) {
        if (vocabulary.isEmpty()) {
            shown.value = SavedWords()
            return
        }
        val records = withContext(Dispatchers.IO) { records() }
        val words = withContext(Dispatchers.Default) { WordCounts.entries(vocabulary) }
        val searched = LinkedHashSet<String>().apply {
            records.current?.let { add(it.bookId) }
            vocabulary.mapNotNullTo(this) { it.bookId }
            addAll(records.credit.keys)
            retainAll(records.books.keys)
        }
        val known = withContext(Dispatchers.IO) { searched.associateWithTo(LinkedHashMap()) { places.saved(it, words) } }
        val missing = searched.filter { book -> words.any { it.key !in known.getValue(book) } }
        publish(words, known, records, missing)
        if (missing.isEmpty() || !count) return
        // The page draws and settles first.
        delay(SETTLE_MS)
        for (book in missing) withContext(worker.value) { places.find(book, words, quiet::await) }?.let { known[book] = it }
        // The new sizes draw the page again, so they also wait for the end of a swipe.
        quiet.await()
        publish(words, known, records, emptyList())
        withContext(worker.value) { places.forget(except = searched) }
    }

    private suspend fun publish(words: List<SavedWord>, known: Map<String, Map<String, IntArray>>, records: Records, missing: List<String>) {
        shown.value = withContext(Dispatchers.Default) {
            val counts = words.associate { word ->
                val standing = known.mapNotNull { (book, places) -> places[word.key]?.let { book to it } }.toMap()
                word.key to WordCounts.count(word, standing, records.credit, records.current)
            }
            val ready = words.filter { word -> missing.all { word.key in known.getValue(it) } }.mapTo(HashSet()) { it.key }
            for (word in words) widths.of(word.spelling, WordCounts.size(counts.getValue(word.key).weight))
            SavedWords(words, counts, ready, missing.isNotEmpty(), records.books, widths)
        }
    }

    private suspend fun records(): Records {
        val books = dao.bookNames().associateBy { it.bookId }
        val credit = dao.creditRanges().groupBy({ it.bookId }, { WordRange(it.startWord, it.endWordExclusive) })
        val last = app.readerPreferences.getString("last_opened_book", null)
        return Records(books, credit, currentPlace(dao.openReadings(), last))
    }

    /** One sentence for each book, and the book where the word was saved comes first. */
    suspend fun sentences(word: SavedWord, most: Int = Int.MAX_VALUE): List<FoundSentence> = withContext(Dispatchers.IO) {
        // A deleted word has its sentences until its page closes.
        val now = listOfNotNull(shown.value, held?.second).firstOrNull { word.key in it.counts } ?: return@withContext emptyList()
        now.counts[word.key]?.sentences.orEmpty().filter { it.bookId in now.books }.take(most).map { place ->
            FoundSentence(place, now.books.getValue(place.bookId), sentence(place))
        }
    }

    private fun sentence(place: WordPlace): WordSentence? = try {
        places.sentence(place, TextBookIndex(app.epubImporter.indexDirectory(place.bookId)).chapters())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    override fun onCleared() {
        if (worker.isInitialized()) worker.value.close()
    }

    internal companion object {
        const val SETTLE_MS = 700L
        const val CALM_MS = 2_000L

        fun currentPlace(openReadings: List<OpenReading>, lastOpenedId: String?): CurrentPlace? {
            val current = CurrentBook.choose(
                openReadings,
                lastOpenedId,
                idOf = { it.bookId },
                hasPlace = { it.place != null },
                startedAt = { it.startedAtMillis },
            ) ?: openReadings.maxByOrNull { it.startedAtMillis }
            return current?.let { CurrentPlace(it.bookId, it.place ?: 0, it.words) }
        }
    }
}
