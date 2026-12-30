package dev.readonmob.reader

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.delete

/** A search looks for this many letters at most. */
internal const val SEARCH_LETTERS = 200

/** The first [SEARCH_LETTERS] letters of [words] after its leading spaces. A letter pair is never cut in half. */
internal fun searchedPart(words: String): String {
    val start = words.trimStart()
    if (start.length <= SEARCH_LETTERS) return start
    return start.take(if (start[SEARCH_LETTERS - 1].isHighSurrogate()) SEARCH_LETTERS - 1 else SEARCH_LETTERS)
}

/** How much of [words] a search field keeps: its leading spaces and the part that is searched. */
internal fun keptInSearchField(words: String): Int =
    if (words.length <= SEARCH_LETTERS) words.length else words.length - words.trimStart().length + searchedPart(words).length

/** For a search field: it keeps only what is searched, so the reader sees it. A longer paste is cut short. */
internal val SearchedLettersOnly = InputTransformation {
    val kept = keptInSearchField(asCharSequence().toString())
    if (kept < length) delete(kept, length)
}
