package dev.readonmob.reader.lookup

import java.text.BreakIterator

/** A sentence with this many looked up letters stays at about two lines at 390 dp. */
private const val SENTENCE_LIMIT = 40
private const val END_MARKS = " .,;:!?…。．！？，、；："
private val DOTTED_ABBREVIATION = Regex("(\\p{L}\\.){2,}$")

/** The looked up words as a sentence quotes them: on one line, without a second full stop, and not too long. */
internal fun sentenceWords(words: String): String {
    val line = words.map { if (it.isWhitespace()) ' ' else it }.joinToString("").split(' ').filter { it.isNotEmpty() }.joinToString(" ")
    var kept = line.trimEnd { it in END_MARKS }
    // "e.g." and "U.S." are wrong without their last stop. "Mr" without it is still right.
    if (line.startsWith(".", kept.length) && DOTTED_ABBREVIATION.containsMatchIn("$kept.")) kept = "$kept."
    if (kept.length <= SENTENCE_LIMIT) return kept.ifEmpty { line }
    val space = kept.lastIndexOf(' ', SENTENCE_LIMIT)
    // Languages without spaces are cut between two whole letters.
    val end = if (space > SENTENCE_LIMIT / 2) space else BreakIterator.getCharacterInstance().run { setText(kept); preceding(SENTENCE_LIMIT + 1) }
    return kept.take(end).trimEnd { it in END_MARKS } + "…"
}
