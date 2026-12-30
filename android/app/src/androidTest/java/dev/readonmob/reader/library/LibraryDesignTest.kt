package dev.readonmob.reader.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.R
import dev.readonmob.reader.RoadmapBaselineArtifacts
import dev.readonmob.reader.RoadmapBaselineFixtures
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.epub.EpubImportState
import dev.readonmob.reader.readerColorScheme
import dev.readonmob.reader.showBooksAsList
import dev.readonmob.reader.text.SavedPlaceSnippet
import java.io.File
import org.junit.Rule
import org.junit.Test

class LibraryDesignTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun reviewLibrary() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val run = InstrumentationRegistry.getArguments().getString("designRun")
        val evidence = run?.let {
            require(it.matches(Regex("[a-f0-9]{32}")))
            RoadmapBaselineArtifacts(instrumentation, File(checkNotNull(context.getExternalFilesDir(null)), it))
        }
        val covers = File(context.cacheDir, "design-${System.nanoTime()}")
        check(covers.mkdir())
        try {
            val books = List(100) { index ->
                val id = index.toString().padStart(64, '0')
                if (index % 3 != 2) {
                    val art = RoadmapBaselineFixtures.syntheticCoverPng(
                        240, if (index % 2 == 0) 360 else 245,
                        if (index % 2 == 0) 0xff164449.toInt() else 0xff913e28.toInt(),
                        0xffeed8aa.toInt(), 0xffdaa974.toInt(),
                    )
                    File(covers, id).writeBytes(art)
                }
                val title = when (index) {
                    0 -> RoadmapBaselineFixtures.REPEATED_BOOK_TITLE
                    2 -> RoadmapBaselineFixtures.LONG_BOOK_TITLE
                    else -> "Harbor studies, volume $index"
                }
                LibraryBookItem(
                    BookEntity(id, title, "Clara Vermeer", wordCount = 500, importedAtMillis = index.toLong()),
                    finishedRunCount = 0, hasActiveRun = true, firstFinishedAtMillis = null,
                    activeResumeWord = index + 1,
                )
            }
            var state by mutableStateOf<LibraryUiState>(LibraryUiState.Loading)
            var theme by mutableStateOf(AppTheme.LIGHT)
            var scale by mutableStateOf(1f)
            var expanded by mutableStateOf<String?>(null)
            var opened: String? = null
            val first = books.first().book
            ui.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                    MaterialTheme(colorScheme = readerColorScheme(theme)) {
                        Scaffold { padding ->
                            LibraryScreen(
                                state, EpubImportState.Idle, { File(covers, it) },
                                onImport = {}, onCancelImport = {}, onDismissImport = {},
                                onOpenBook = { opened = it }, onOpenDetails = {}, onRereadBook = {},
                                outerPadding = padding,
                                expandedBookId = expanded,
                                expandedSnippet = expanded?.let {
                                    ExpandedPlace(it, SavedPlaceSnippet(it, 1, "The Bell Buoy", "Nora kept the amber glass compass.", 1))
                                },
                                onToggleExpandBook = { expanded = if (expanded == it) null else it },
                                onCreateShelf = {}, onRenameShelf = { _, _ -> }, onDeleteShelf = {},
                                onMoveShelf = { _, _ -> }, onSetBookShelves = { _, _ -> },
                                onMoveBookOnShelf = { _, _, _ -> },
                            )
                        }
                    }
                }
            }
            fun capture(name: String) {
                ui.waitForIdle()
                evidence?.capture(name)
            }
            val spinner = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
            ui.waitUntil(5_000) { ui.onAllNodes(spinner).fetchSemanticsNodes().isNotEmpty() }
            capture("loading")
            state = LibraryUiState.Ready(emptyList(), emptyList(), emptyList(), emptyList())
            ui.onNodeWithText("Choose a file").assertIsDisplayed()
            capture("empty")
            state = LibraryUiState.Unavailable
            ui.onNodeWithText(context.getString(R.string.library_unavailable_message)).assertIsDisplayed()
            capture("error")
            state = LibraryUiState.Ready(books, books, emptyList(), emptyList())
            ui.onNodeWithContentDescription("${first.title}, Clara Vermeer").assertIsDisplayed()
            capture("light")
            ui.showBooksAsList()
            ui.onNodeWithText("Show covers").assertIsDisplayed()
            capture("list")
            ui.onNodeWithContentDescription("Show saved place for ${first.title}").performClick()
            ui.onNodeWithText("Resume").assertIsDisplayed()
            capture("preview")
            ui.onNodeWithText("Resume").performClick()
            ui.runOnIdle {
                check(opened == first.id)
                expanded = null
            }
            ui.onNodeWithText("Show covers").performClick()
            ui.onNodeWithContentDescription("${first.title}, Clara Vermeer").assertIsDisplayed()
            capture("return")
            scale = 1.3f
            capture("large")
            scale = 1f
            for (palette in listOf(AppTheme.DARK, AppTheme.CREAM)) {
                theme = palette
                capture(palette.name.lowercase())
            }
            evidence?.writeEvidenceJson(evidence.collectEnvironmentMetadata())
        } finally {
            covers.deleteRecursively()
        }
    }
}
