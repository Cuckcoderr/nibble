package dev.readonmob.reader.text

import java.text.BreakIterator
import java.text.Normalizer
import java.util.Locale

/** A part of a sentence that holds the searched words. [word] is where it opens the book. */
internal data class FoundPassage(val chapterIndex: Int, val word: Int, val text: String)

/** Every place of [rawQuery] in [text], in any letter case. */
internal fun findMatchRanges(text: String, rawQuery: String): List<IntRange> {
    val needle = Normalizer.normalize(rawQuery.trim(), Normalizer.Form.NFC)
    if (needle.isEmpty() || text.isEmpty()) return emptyList()
    val normalized = Normalizer.normalize(text, Normalizer.Form.NFC)
    val matches = literalMatches(normalized, needle)
    if (matches.isEmpty() || normalized == text) return matches

    // Highlights and word anchors use UTF-16 offsets in the original paragraph.
    val characters = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(text) }
    val starts = IntArray(normalized.length)
    val ends = IntArray(normalized.length)
    var start = characters.first()
    var position = 0
    while (start < text.length) {
        val end = characters.next()
        val length = Normalizer.normalize(text.substring(start, end), Normalizer.Form.NFC).length
        if (length > normalized.length - position) return literalMatches(text, rawQuery.trim())
        starts.fill(start, position, position + length)
        ends.fill(end, position, position + length)
        position += length
        start = end
    }
    if (position != normalized.length) return literalMatches(text, rawQuery.trim())
    val ranges = mutableListOf<IntRange>()
    for (match in matches) {
        val range = starts[match.first] until ends[match.last]
        val previous = ranges.lastOrNull()
        if (previous != null && previous.last >= range.first) {
            ranges[ranges.lastIndex] = previous.first..range.last
        } else {
            ranges += range
        }
    }
    return ranges
}

internal fun String.containsSearchQuery(query: String): Boolean =
    Normalizer.normalize(this, Normalizer.Form.NFC)
        .contains(Normalizer.normalize(query.trim(), Normalizer.Form.NFC), ignoreCase = true)

private fun literalMatches(text: String, needle: String): List<IntRange> {
    val ranges = mutableListOf<IntRange>()
    var start = 0
    while (start <= text.length - needle.length) {
        val index = text.indexOf(needle, startIndex = start, ignoreCase = true)
        if (index < 0) break
        ranges.add(index until (index + needle.length))
        start = index + needle.length
    }
    return ranges
}

/**
 * Cuts a paragraph around the searched words. A part starts and ends at a comma, a full stop or a similar mark. Matches in
 * one part make one result.
 */
internal object PassageFinder {
    /** Letters to look for a mark on each side of the words. The longest part in the approved picture needs 63. */
    private const val REACH = 66

    /** A shorter part says too little, so it takes the part before it. */
    private const val SHORT = 24

    /** [start] is the place of [text] in the paragraph, and [hits] are the places of the matches. */
    class Part(val start: Int, val text: String, val hits: List<Int>, val firstHitEnd: Int)

    /** [end] is where the part before a mark ends, and [next] is where the part after it starts. */
    private class Mark(val end: Int, val next: Int)

    fun parts(text: String, query: String): List<Part> {
        val found = findMatchRanges(text, query)
        if (found.isEmpty()) return emptyList()
        val marks = marks(text)
        val parts = ArrayList<Part>()
        var used = 0
        var at = 0
        while (at < found.size) {
            val first = found[at]
            var end = endAfter(text, marks, first.last + 1)
            var start = startBefore(text, marks, first.first)
            if (end - start < SHORT) {
                val wider = wider(text, marks, first, start, end)
                if (wider.first >= used) start = wider.first
                end = wider.last + 1
            }
            start = maxOf(start, used)
            val hits = ArrayList<Int>()
            while (at < found.size && found[at].first < end) {
                hits += found[at].first
                if (found[at].last >= end) end = endAfter(text, marks, found[at].last + 1)
                at++
            }
            parts += Part(start, tidy(text, marks, start, end), hits, first.last + 1)
            used = end
        }
        return parts
    }

    private fun startBefore(text: String, marks: List<Mark>, hit: Int): Int {
        val start = marks.lastOrNull { it.next <= hit }?.next ?: 0
        if (hit - start <= REACH) return start
        val far = hit - REACH
        return (far until hit).firstOrNull { text[it].isWhitespace() }?.plus(1) ?: if (text[far].isLowSurrogate()) far + 1 else far
    }

    private fun endAfter(text: String, marks: List<Mark>, hitEnd: Int): Int {
        val end = marks.firstOrNull { it.end >= hitEnd }?.end ?: text.length
        if (end - hitEnd <= REACH) return end
        val far = hitEnd + REACH
        return (far downTo hitEnd).firstOrNull { text[it].isWhitespace() } ?: if (text[far].isLowSurrogate()) far - 1 else far
    }

    /** Adds the part before a short one, or the part after it at the start of a paragraph. */
    private fun wider(text: String, marks: List<Mark>, hit: IntRange, start: Int, end: Int): IntRange {
        val before = marks.lastOrNull { it.next == start && it.next > 0 }
        if (before != null) {
            val earlier = marks.lastOrNull { it.next < start }?.next ?: 0
            if (hit.first - earlier <= REACH) return earlier until end
        } else if (start == 0) {
            val after = marks.firstOrNull { it.end > end }?.end ?: if (marks.lastOrNull()?.next == text.length) end else text.length
            if (after - hit.last <= REACH) return start until after
        }
        return start until end
    }

    /** Adds "…" where the part is cut between words, and drops an opening quote that never closes. */
    private fun tidy(text: String, marks: List<Mark>, start: Int, end: Int): String {
        val cutStart = start > 0 && marks.none { it.next == start || it.end == start }
        val cutEnd = end < text.length && marks.none { it.end == end }
        var words = text.substring(start, end).replace('\n', ' ').trim()
        val opener = OPENERS.indexOf(words.firstOrNull() ?: ' ')
        if (opener >= 0 && words.indexOf(CLOSERS[opener], startIndex = 1) < 0) words = words.drop(1).trimStart()
        return (if (cutStart) "…" else "") + words + (if (cutEnd) "…" else "")
    }

    private fun marks(text: String): List<Mark> {
        val marks = ArrayList<Mark>()
        var i = 0
        while (i < text.length) {
            if (!text.isMark(i)) {
                i++
                continue
            }
            var after = i + 1
            while (after < text.length && (text[after] in MARKS || text[after] in CLOSERS || text[after] == '-')) after++
            // A question keeps its question mark. A comma or a full stop at the end of a part goes.
            var end = i
            while (end < after && text[end] in KEPT) end++
            while (after < text.length && text[after].isWhitespace()) after++
            marks += Mark(end, after)
            i = after
        }
        return marks
    }

    private fun String.isMark(i: Int): Boolean {
        val next = getOrNull(i + 1)
        return when (this[i]) {
            ',', ';', ':', '–' -> next?.isDigit() != true
            '.' -> (next == null || next.isWhitespace() || next in CLOSERS || next == '—') && keepSentenceEnds(this, listOf(i + 1)).isNotEmpty()
            '-' -> next == '-'
            '!', '?', '—', '…' -> true
            else -> false
        }
    }

    private const val MARKS = ".,;:!?—–…"
    private const val KEPT = "!?…"
    private const val OPENERS = "“‘\"(«["
    private const val CLOSERS = "”’\")»]"
}
