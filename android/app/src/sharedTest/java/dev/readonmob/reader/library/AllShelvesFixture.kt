package dev.readonmob.reader.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.data.ShelfEntity
import dev.readonmob.reader.readerColorScheme
import java.io.File
import org.junit.Rule

internal abstract class AllShelvesFixture {
    @get:Rule val ui = createComposeRule()

    protected var ready by mutableStateOf(shelves("Trains", "Rain", "Old", "New"))
    protected val moves = ArrayList<Pair<String, String?>>()
    protected val asked = ArrayList<String>()

    protected fun book(id: String) = LibraryBookItem(BookEntity(id, id, null, 80_000, 1L), finishedRunCount = 1, hasActiveRun = false, firstFinishedAtMillis = 1L)

    protected fun shelves(vararg names: String): LibraryUiState.Ready {
        val rows = names.mapIndexed { i, name -> NamedShelf(ShelfEntity(name, name, i, 1L), List(i) { book("$name ${it + 1}") }) }
        return LibraryUiState.Ready(rows.flatMap { it.books }, emptyList(), rows, emptyList())
    }

    protected fun page(content: @Composable () -> Unit) = ui.setContent { MaterialTheme(colorScheme = readerColorScheme(dark = false), content = content) }

    protected fun show() = page {
        val actions = AllShelvesActions(
            { File("/nonexistent") }, { asked += "open $it" }, { id, before -> moves += id to before }, { asked += "actions $it" }, { asked += "delete $it" },
            { asked += "new" }, { asked += "list" },
        )
        AllShelves(ready, actions)
    }

    protected fun row(name: String) = ui.onNode(hasText(name) and hasClickAction())
}
