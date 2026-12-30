package dev.readonmob.reader.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import dev.readonmob.reader.ListScrollAnchor
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.JournalSectionEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.readerColorScheme
import dev.readonmob.reader.text.FoundPassage
import java.io.File
import org.junit.Rule

internal abstract class SearchScreenFixture {
    @get:Rule
    val compose = createComposeRule()

    protected val sea = BookEntity("5ea", "The sea wall", "Ada Moss", 90_000, 2)
    protected val hill = BookEntity("411", "The hill road", null, 60_000, 1)
    protected val note = NoteEntity("n1", sea.id, 30, 38, "A lantern by the pier", "The lantern is hope.", 10, 10)
    protected val slip = SlipItem("note:n1", sea.id, note, emptyList(), HighlightMarker.SKY, null)
    protected val linked = JournalEntryEntity("j1", "s1", bookId = sea.id, startWord = 30, reflection = "A lantern for the road.", position = 0, createdAtMillis = 1, updatedAtMillis = 1)
    private val free = linked.copy(id = "j2", bookId = null, startWord = null, reflection = "Free words about a lantern.")
    protected val did = ArrayList<String>()
    protected var state by mutableStateOf(SearchState("lantern", stage = SearchStage.RUNNING))
    protected val everything = SearchState(
        "lantern",
        listOf(
            BookResults(sea, listOf(FoundPassage(0, 12, "a lantern glowed over the harbour")), listOf(slip)),
            BookResults(hill, List(3) { FoundPassage(1, it * 40, "lantern number $it on the hill road") }, emptyList(), more = true),
        ),
        listOf(JournalResults(JournalSectionEntity("s1", "Days", 0, 1), listOf(linked, free).map { JournalPage(it, it.reflection) })),
        listOf("Lost Folio"), SearchStage.DONE,
    )

    protected fun show(textSize: Float = 1f, anchor: ListScrollAnchor = ListScrollAnchor(), missing: String? = null, leftHanded: Boolean = false, query: String = "lantern", modifier: Modifier = Modifier) {
        val actions = SearchActions(
            onRetry = { did += "retry" }, onShowAll = { did += "all $it" }, onPassage = { did += it.id }, onSlip = { did += it.id },
            onHoldSlip = { did += "hold ${it.id}" }, onPage = { did += it.id }, onHoldPage = { did += "hold ${it.id}" }, onDefine = { did += "define $it" },
            onDismissMissing = { did += "dismiss" },
        )
        compose.setContent {
            MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                CompositionLocalProvider(LocalReaderMotionScale provides 0f, LocalLeftHanded provides leftHanded, LocalDensity provides Density(LocalDensity.current.density, textSize)) {
                    Box(modifier.background(MaterialTheme.colorScheme.background)) {
                        SearchScreen(query, state, BookArt({ File("/nonexistent") }, emptyMap()), PaddingValues(), actions, listAnchor = anchor, missing = missing)
                    }
                }
            }
        }
    }
}
