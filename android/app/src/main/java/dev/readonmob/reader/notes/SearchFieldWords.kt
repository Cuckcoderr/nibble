package dev.readonmob.reader.notes

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd

/**
 * The words in the search field. The field keeps them, because the query comes back from the search a moment late and
 * would undo the letters typed since. A query replaces them only when something other than the field changed it.
 */
internal class SearchFieldWords(query: String) {
    val field = TextFieldState(query)

    /** What the field sent and has not heard back yet, oldest first. */
    private val sent = ArrayDeque<String>()
    private var lastSent = query
    private var heard = query

    fun send(words: String, onQueryChange: (String) -> Unit) {
        if (words == lastSent) return
        lastSent = words
        sent += words
        onQueryChange(words)
    }

    fun hear(query: String) {
        if (query == heard) return
        heard = query
        val own = sent.indexOf(query)
        if (own >= 0) {
            repeat(own + 1) { sent.removeFirst() }
        } else {
            sent.clear()
            lastSent = query
            field.setTextAndPlaceCursorAtEnd(query)
        }
    }
}
