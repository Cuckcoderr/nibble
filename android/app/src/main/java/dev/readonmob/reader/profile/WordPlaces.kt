package dev.readonmob.reader.profile

import dev.readonmob.reader.text.TextChapter
import java.io.File
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Where the saved words stand in the books. A book never changes, so each is searched once for a word and the places stay in
 * one small file in [folder], in the app's cache. Android may clear it, and then the book is searched again.
 */
internal class WordPlaces(private val folder: File, private val indexDirectory: (String) -> File) {
    /**
     * The places found before for [words], by their keys. A word counts only if it was searched as it is now, with or
     * without the English forms. A file that was cut off or made by another rule counts as none.
     */
    fun saved(bookId: String, words: List<SavedWord>): Map<String, IntArray> {
        val entries = try {
            file(bookId).takeIf { it.isFile }?.let { WordPlaceFile.decode(it.readText()) }.orEmpty()
        } catch (_: IOException) {
            emptyMap()
        }
        return words.mapNotNull { word -> entries[entry(word)]?.let { word.key to it } }.toMap()
    }

    /**
     * The places of [words], after a search for the ones that [saved] does not have. Null when the book's text is not here.
     * A damaged section is left out, and then nothing is saved, so that a repaired book is searched again.
     * [pause] can hold the search back. It is asked before each file and each paragraph, so a swipe never waits for
     * the rest of a long section.
     */
    suspend fun find(bookId: String, words: List<SavedWord>, pause: suspend () -> Unit = {}): Map<String, IntArray>? {
        val known = saved(bookId, words)
        val missing = words.filter { it.key !in known }
        if (missing.isEmpty()) return known
        val sections = sections(bookId) ?: return null
        val finder = WordFinder(missing)
        val found = missing.associateTo(LinkedHashMap()) { it.key to ArrayList<Int>() }
        var damaged = false
        for (section in sections) {
            pause()
            currentCoroutineContext().ensureActive()
            val before = found.values.map { it.size }
            // Only these three: a stopped search throws a RuntimeException too, and it must pass.
            val read = try {
                search(section, finder, found, pause)
                true
            } catch (_: IOException) {
                false
            } catch (_: IllegalArgumentException) {
                false
            } catch (_: IndexOutOfBoundsException) {
                false
            }
            if (!read) {
                found.values.forEachIndexed { i, places -> places.subList(before[i], places.size).clear() }
                damaged = true
            }
        }
        val places = known + found.mapValues { it.value.toIntArray() }
        // Words that were deleted leave the file here, so it cannot grow without end.
        if (!damaged) save(bookId, words.mapNotNull { word -> places[word.key]?.let { entry(word) to it } }.toMap())
        return places
    }

    private suspend fun search(section: File, finder: WordFinder, found: Map<String, MutableList<Int>>, pause: suspend () -> Unit) {
        val source = SectionText(section.readText())
        source.requireWhole()
        for (paragraph in source.paragraphs()) {
            pause()
            val hits = finder.find(paragraph.text)
            if (hits.isNotEmpty()) {
                val sorted = hits.sortedBy { it.start }
                source.words(paragraph.after, sorted.map { it.start }).forEachIndexed { i, word -> found.getValue(sorted[i].key) += word }
            }
        }
    }

    /** Null when the text is gone or the word is not in it. */
    fun sentence(place: WordPlace, chapters: List<TextChapter>): WordSentence? {
        val chapter = chapters.lastOrNull { it.wordStart <= place.word } ?: return null
        val file = File(indexDirectory(place.bookId), chapter.blocksFile)
        return if (file.isFile) SectionText(file.readText()).sentence(place.word) else null
    }

    fun forget(except: Set<String>) {
        folder.listFiles()?.forEach { if (it.name.substringBefore('.') !in except) it.delete() }
    }

    private fun sections(bookId: String): List<File>? =
        indexDirectory(bookId).listFiles { file -> file.name.startsWith("section-") && file.name.endsWith(".json") }
            ?.takeIf { it.isNotEmpty() }
            ?.sortedBy { it.name.removePrefix("section-").removeSuffix(".json").toIntOrNull() ?: Int.MAX_VALUE }

    /** A full file replaces the old one in one step. Without room on the phone the places are only used this time. */
    private fun save(bookId: String, places: Map<String, IntArray>) {
        try {
            folder.mkdirs()
            val part = File(folder, "$bookId.part")
            part.writeText(WordPlaceFile.encode(places))
            if (!part.renameTo(file(bookId))) part.delete()
        } catch (_: IOException) {
            // The next visit searches this book again.
        }
    }

    /** The name of a word in the file. A search with the English forms has a mark that no key has. */
    private fun entry(word: SavedWord) = if (word.english) "${word.key}\u0001" else word.key

    private fun file(bookId: String) = File(folder, "$bookId.txt")
}
