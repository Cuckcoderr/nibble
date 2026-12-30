package dev.readonmob.reader.epub

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Counts the files added for books that are already in the library, by the reader or by a restore. No table changes then,
 * so the screens that read a book's files listen here.
 */
internal object AddedFiles {
    private val mutableCount = MutableStateFlow(0)
    val count: StateFlow<Int> = mutableCount.asStateFlow()

    fun added() = mutableCount.update { it + 1 }
}
