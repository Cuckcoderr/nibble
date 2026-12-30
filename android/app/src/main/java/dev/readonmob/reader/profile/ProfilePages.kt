package dev.readonmob.reader.profile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * The pages open on top of Profile, the newest last. MainActivity reads it, because two of them cover the bottom bar. Every
 * page that opens gets the next number, so it never finds what a closed page left behind.
 */
@Stable
internal class ProfilePages private constructor(private var next: Int, open: List<String>) {
    constructor() : this(0, emptyList())

    private var open by mutableStateOf(open)
    val top: String? get() = key?.substringAfter(' ')

    /** The number and name of the top page. What a page keeps is saved under it. */
    val key: String? get() = open.lastOrNull()
    val coversTheBar: Boolean get() = top in FULL

    fun open(page: String) {
        if (top != page) open = open + "${next++} $page"
    }

    /** Opens [page], or goes back to it when it is already open under others. */
    fun show(page: String) {
        val at = open.indexOfLast { it.substringAfter(' ') == page }
        if (at >= 0) open = open.take(at + 1) else open(page)
    }

    /** The number of the top page. It stays when a swipe puts the next word or book in its place. */
    val number: String? get() = key?.substringBefore(' ')

    /** The [key] that [page] has or would have in the place of the top page. */
    fun visitOf(page: String): String = "${number.orEmpty()} $page"

    /** Puts [page] in the place of the top page, so Back still leads to the page under it. */
    fun turnTo(page: String) {
        open = open.dropLast(1) + visitOf(page)
    }

    fun back() {
        open = open.dropLast(1)
    }

    companion object {
        const val GOALS = "goals"
        const val WORDS = "words"
        private const val WORD = "word:"
        private const val BOOK = "book:"
        private val FULL = setOf(GOALS, WORDS)

        fun word(key: String) = WORD + key
        fun wordKey(page: String): String? = if (page.startsWith(WORD)) page.removePrefix(WORD) else null

        fun book(id: String) = BOOK + id
        fun bookId(page: String): String? = if (page.startsWith(BOOK)) page.removePrefix(BOOK) else null

        val Saver: Saver<ProfilePages, Any> = listSaver<ProfilePages, String>({ listOf(it.next.toString()) + it.open }, { ProfilePages(it[0].toInt(), it.drop(1)) })
    }
}

@Composable
internal fun rememberProfilePages(): ProfilePages = rememberSaveable(saver = ProfilePages.Saver) { ProfilePages() }
