package dev.readonmob.reader.profile

import dev.readonmob.reader.lookup.normalizeLookupKey
import java.text.Normalizer

/** One place in a text where a saved word stands. */
internal data class FoundWord(val key: String, val start: Int, val end: Int)

/** The regular forms of an English word. A word in another language has only itself. */
internal object WordForms {
    /** Goes up when a rule here changes. A cache file made with another number is thrown away. */
    const val RULE = 3

    private const val VOWELS = "aeiou"
    private const val NEVER_DOUBLED = "wxy"
    private const val SHORTEST_WITH_FORMS = 3

    fun forms(word: String, english: Boolean): Set<String> {
        if (!english) return setOf(word)
        val names = linkedSetOf(word)
        if (word.length >= SHORTEST_WITH_FORMS && word.all { it.isLetter() }) {
            names += plurals(word)
            names += pasts(word)
            names += word.stems().map { it + "ing" }
        }
        return names.flatMapTo(LinkedHashSet()) { if (it.endsWith('s')) listOf(it, "$it's", "$it'") else listOf(it, "$it's") }
    }

    private fun plurals(word: String): List<String> = when {
        word.endsWithConsonantY() -> listOf(word.dropLast(1) + "ies")
        word.last() in "sxz" || word.endsWith("ch") || word.endsWith("sh") -> listOf(word + "es")
        word.endsWith('o') -> listOf(word + "s", word + "es")
        else -> listOf(word + "s")
    }

    private fun pasts(word: String): List<String> = when {
        word.endsWithConsonantY() -> listOf(word.dropLast(1) + "ied")
        // "Seed" is not a form of "see".
        word.endsWith("ee") && word.length == SHORTEST_WITH_FORMS -> emptyList()
        word.endsWith('e') -> listOf(word + "d")
        else -> word.stems().map { it + "ed" }
    }

    /** What stands before -ing, and before -ed when the word has no final e. */
    private fun String.stems(): List<String> = when {
        endsWith("ie") -> listOf(dropLast(2) + "y")
        endsWith("ee") || endsWith("oe") || endsWith("ye") -> listOf(this)
        endsWith('e') -> listOf(dropLast(1))
        endsWith('c') -> listOf(this + "k")
        doubles() -> if (syllables() == 1) listOf(this + last()) else listOf(this, this + last())
        else -> listOf(this)
    }

    private fun String.endsWithConsonantY() = endsWith('y') && this[length - 2] !in VOWELS
    private fun String.doubles() =
        last() !in VOWELS && last() !in NEVER_DOUBLED && this[length - 2] in VOWELS && this[length - 3] !in VOWELS
    private fun String.syllables() = indices.count { this[it] in VOWELS && (it == 0 || this[it - 1] !in VOWELS) }
}

/** Finds saved words and phrases in plain text. A phrase matches the same words in the same order. */
internal class WordFinder(words: List<SavedWord>) {
    private class Phrase(val key: String, val rest: List<String>)

    private val single = HashMap<String, MutableList<String>>()
    private val phrases = HashMap<String, MutableList<Phrase>>()

    /** For each first letter, the lengths that can match. It turns most words of a book away before they are copied. */
    private val lengths = LongArray(LETTERS)

    init {
        for (word in words) {
            val tokens = ArrayList<String>()
            eachToken(word.key) { start, end -> tokens += plain(word.key, start, end) }
            if (tokens.isEmpty()) continue
            if (tokens.size == 1) {
                WordForms.forms(tokens[0], word.english).forEach { form -> single.getOrPut(form) { ArrayList(1) } += word.key; note(form) }
            } else {
                phrases.getOrPut(tokens[0]) { ArrayList(1) } += Phrase(word.key, tokens.drop(1))
                note(tokens[0])
            }
        }
    }

    /** A book can store an accent as a mark of its own, and then its word is longer and can start with a plain letter. */
    private fun note(form: String) {
        val apart = if (form.all { it.code < LETTERS }) form else Normalizer.normalize(form, Normalizer.Form.NFD)
        val letter = apart[0].code
        if (letter >= LETTERS) return
        // A word that starts with a plain letter only for its mark is at least one longer.
        val shortest = if (apart[0] == form[0]) form.length else form.length + 1
        for (length in shortest.coerceAtMost(LONGEST)..apart.length.coerceAtMost(LONGEST)) {
            lengths[letter] = lengths[letter] or (1L shl length)
        }
    }

    private fun mayMatch(text: String, start: Int, end: Int): Boolean {
        val letter = text[start].lowercaseChar().code
        return letter >= LETTERS || lengths[letter] ushr (end - start).coerceAtMost(LONGEST) and 1L == 1L
    }

    fun find(text: String): List<FoundWord> {
        val found = ArrayList<FoundWord>(2)
        eachToken(text) { start, end ->
            if (mayMatch(text, start, end)) {
                val token = plain(text, start, end)
                single[token]?.forEach { found += FoundWord(it, start, end) }
                phrases[token]?.forEach { phrase -> phraseEnd(text, end, phrase.rest)?.let { found += FoundWord(phrase.key, start, it) } }
            }
        }
        return found
    }

    private fun phraseEnd(text: String, after: Int, rest: List<String>): Int? {
        var at = after
        for (word in rest) {
            val gap = at
            while (at < text.length && (text[at].isWhitespace() || text[at] == '-' || text[at] == '\u2010')) at++
            if (at == gap) return null
            val end = tokenEnd(text, at)
            if (end == at || plain(text, at, end) != word) return null
            at = end
        }
        return at
    }

    private companion object {
        const val LETTERS = 128
        const val LONGEST = 63

        inline fun eachToken(text: String, use: (Int, Int) -> Unit) {
            var at = 0
            while (at < text.length) {
                val end = tokenEnd(text, at)
                if (end > at) { use(at, end); at = end } else at++
            }
        }

        /**
         * Letters, digits and their marks, as in Hindi. An apostrophe or a joiner counts only between two parts of a word.
         * A spacing or enclosing mark does not start a word.
         */
        fun tokenEnd(text: String, start: Int): Int {
            var at = start
            while (at < text.length) {
                val here = text[at]
                val inside = here.isLetterOrDigit() || when (Character.getType(here)) {
                    Character.NON_SPACING_MARK.toInt() -> true
                    Character.COMBINING_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt() -> at > start
                    else -> (here == '\'' || here == '\u2019' || here == '\u200c' || here == '\u200d') &&
                        at > start && at + 1 < text.length && text[at + 1].isLetterOrDigit()
                }
                if (!inside) break
                at++
            }
            return at
        }

        fun plain(text: String, start: Int, end: Int): String {
            // Books and dictionaries differ in where they put a joiner, so a word is the same with and without it.
            for (at in start until end) if (text[at].code >= LETTERS) {
                return normalizeLookupKey(text.substring(start, end)).replace("\u200c", "").replace("\u200d", "")
            }
            return text.substring(start, end).lowercase()
        }
    }
}
