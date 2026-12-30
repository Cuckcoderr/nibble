package dev.readonmob.reader.profile

import dev.readonmob.reader.text.keepSentenceEnds

/** A piece of a book with the saved word inside it, from [start] to [end]. */
internal data class WordSentence(val text: String, val start: Int, val end: Int)

/**
 * Reads the paragraphs of one `section-N.json` file. EpubIndexer writes each as "text", "wordStart", "wordOffsets" and
 * "sentenceEnds" in this order. Quotes inside the text are escaped, so a key can never appear in it. The word positions
 * are most of the file, and a paragraph without a saved word skips them.
 */
internal class SectionText(private val json: String) {
    private companion object {
        const val TEXT = "\"text\":\""
        const val WORD_START = "\"wordStart\":"
        const val OFFSETS = "\"wordOffsets\":["
        const val ENDS = "\"sentenceEnds\":["
        const val LONGEST = 110
        const val BREAKS = ",;:\u2014\u2013"
    }

    /** [after] is the place in the file behind the text, where its word positions follow. */
    class Paragraph(val text: String, val after: Int)

    /** A cut file can stop between two paragraphs, where nothing else would notice. A whole one ends its last paragraph and list. */
    fun requireWhole() = require(json == "[]" || json.endsWith("}]")) { "Cut EPUB block index" }

    fun paragraphs(): Sequence<Paragraph> = generateSequence(paragraph(0)) { paragraph(it.after) }

    private fun paragraph(from: Int): Paragraph? {
        val key = json.indexOf(TEXT, from)
        if (key < 0) return null
        val end = textEnd(key + TEXT.length)
        return Paragraph(plain(key + TEXT.length, end), end + 1)
    }

    /** The number in the whole book of the word that covers each place in [chars], which must rise. */
    fun words(after: Int, chars: List<Int>): List<Int> {
        val first = number(behind(WORD_START, after))
        var at = behind(OFFSETS, after)
        var word = 0
        var from = 0
        val found = ArrayList<Int>(chars.size)
        while (from < chars.size && json[at] == '[') {
            val comma = json.indexOf(',', at)
            val close = json.indexOf(']', comma)
            val end = number(comma + 1)
            while (from < chars.size && chars[from] < end) {
                found += first + word
                from++
            }
            word++
            at = if (json[close + 1] == ',') close + 2 else close + 1
        }
        return found
    }

    /** The sentence with this word of the book, or the part around the word when the sentence is long. */
    fun sentence(word: Int, length: Int = LONGEST): WordSentence? {
        for (paragraph in paragraphs()) {
            val text = paragraph.text
            val after = paragraph.after
            val first = number(behind(WORD_START, after))
            if (word < first) return null
            val spans = numbers(behind(OFFSETS, after))
            val at = (word - first) * 2
            if (at + 1 < spans.size) {
                val ends = keepSentenceEnds(text, numbers(behind(ENDS, after)))
                val start = ends.lastOrNull { it <= spans[at] } ?: 0
                val end = ends.firstOrNull { it >= spans[at + 1] } ?: text.length
                return shorten(text, start, end, spans[at], spans[at + 1], length)
            }
        }
        return null
    }

    /** Whole parts between commas and dashes join while they fit, first after the word and then before it. */
    private fun shorten(text: String, first: Int, last: Int, wordStart: Int, wordEnd: Int, length: Int): WordSentence {
        fun isBreak(at: Int) = text[at] in BREAKS && (text[at] != ',' || at + 1 >= last || !text[at + 1].isDigit())
        var start = first
        var end = last
        if (last - first > length) {
            val breaks = (first until last).filter(::isBreak)
            start = breaks.lastOrNull { it < wordStart }?.plus(1) ?: first
            end = breaks.firstOrNull { it >= wordEnd } ?: last
            while (end < last) {
                val next = breaks.firstOrNull { it > end } ?: last
                if (next - start > length) break
                end = next
            }
            while (start > first) {
                val next = breaks.lastOrNull { it < start - 1 }?.plus(1) ?: first
                if (end - next > length) break
                start = next
            }
        }
        var before = ""
        var behind = ""
        if (end - start > length) {
            val spare = (length - (wordEnd - wordStart)) / 2
            if (wordStart - start > spare) {
                start = text.indexOf(' ', wordStart - spare).takeIf { it in start until wordStart } ?: wordStart
                before = "\u2026"
            }
            if (end - wordEnd > spare) {
                end = text.lastIndexOf(' ', wordEnd + spare).takeIf { it >= wordEnd } ?: wordEnd
                behind = "\u2026"
            }
        }
        while (start < wordStart && text[start].isWhitespace()) start++
        while (end > wordEnd && text[end - 1].isWhitespace()) end--
        return WordSentence(before + text.substring(start, end) + behind, wordStart - start + before.length, wordEnd - start + before.length)
    }

    /** The place behind the next [key]. Without one the file is damaged, and its start must not be read instead. */
    private fun behind(key: String, from: Int): Int {
        val at = json.indexOf(key, from)
        require(at >= 0) { "Invalid EPUB block index" }
        return at + key.length
    }

    private fun textEnd(start: Int): Int {
        var at = json.indexOf('"', start)
        while (escaped(at, start)) at = json.indexOf('"', at + 1)
        return at
    }

    /** A quote is escaped when an odd number of backslashes stands before it. */
    private fun escaped(quote: Int, start: Int): Boolean {
        var at = quote
        while (at > start && json[at - 1] == '\\') at--
        return (quote - at) % 2 == 1
    }

    private fun plain(start: Int, end: Int): String {
        val slash = json.indexOf('\\', start)
        if (slash !in start until end) return json.substring(start, end)
        return buildString(end - start) {
            var at = start
            while (at < end) {
                val letter = json[at++]
                if (letter != '\\') {
                    append(letter)
                    continue
                }
                when (val mark = json[at++]) {
                    'n' -> append('\n')
                    't' -> append('\t')
                    'r' -> append('\r')
                    'b' -> append('\b')
                    'f' -> append('\u000C')
                    'u' -> { append(json.substring(at, at + 4).toInt(16).toChar()); at += 4 }
                    else -> append(mark)
                }
            }
        }
    }

    private fun number(start: Int): Int {
        var at = start
        var value = 0
        while (at < json.length && json[at] in '0'..'9') value = value * 10 + (json[at++] - '0')
        require(at > start) { "Invalid EPUB block index" }
        return value
    }

    /** Every number from [start] to the end of the list there, whether it holds numbers or pairs. */
    private fun numbers(start: Int): List<Int> {
        val found = ArrayList<Int>()
        var depth = 1
        var at = start
        while (depth > 0) {
            when (json[at]) {
                '[' -> depth++
                ']' -> depth--
                in '0'..'9' -> {
                    found += number(at)
                    while (json[at + 1] in '0'..'9') at++
                }
            }
            at++
        }
        return found
    }
}
