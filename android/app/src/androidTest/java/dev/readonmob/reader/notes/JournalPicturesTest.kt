package dev.readonmob.reader.notes

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AppDestination
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.ReaderBottomNav
import dev.readonmob.reader.ReaderTheme
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.JournalSectionEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.library.ShelfDeleteDialog
import dev.readonmob.reader.navTab
import dev.readonmob.reader.waitForShownFrame
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.awaitCancellation
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/**
 * Run with -e journalPictures true (or -e journalShot NAME) on a cloud phone at 390x844 (wm size 1080x2337,
 * wm density 443) to capture Screens 1 to 3 and their stress states for comparison against docs/design/identity/approved.
 */
class JournalPicturesTest {
    @get:Rule
    val ui = createAndroidComposeRule<ComponentActivity>()

    private enum class Shot {
        SHELF, DRAFTS, INSIDE, READER, WRITE, EMPTY, LONG_NAME, MANY_ENTRIES, ARRANGE,
        DIALOG_SHELF, DIALOG_NOTE, NOTE_CURSOR, SEARCH,
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun savePictures() {
        val args = InstrumentationRegistry.getArguments()
        val runAll = args.getString("journalPictures") == "true"
        val singleShot = args.getString("journalShot")
        assumeTrue(runAll || singleShot != null)

        val approvedBooks = approvedShelfBooks()
        val longBooks = longNameBooks()
        val insideBook = approvedInsideBook()
        val writeText = "I waited like this for the sea once. We drove all night and I kept asking if it was close. I had forgotten that the asking was the good part."
        val writeField = TextFieldState(writeText, TextRange(writeText.length))
        val writePassage = JournalAttachedPassage(
            excerpt = "the wonder to which he had looked forward, for years and years it seemed",
            bookTitle = "To the Lighthouse",
            noteBody = "James has waited years for one day.",
            marker = HighlightMarker.SKY,
        )
        val dec22 = dateMillis(2026, 12, 22)
        val sampleDrafts = listOf(
            JournalDraftCard("d1", "days", "Days", "Walked down to the harbor before rain.", dec22),
        )
        val samplePickNotes = pickNotes(
            mapOf("lighthouse" to "To the Lighthouse", "jane" to "Jane Eyre"),
            listOf(
                pickNote("n1", "lighthouse", "the wonder to which he had looked forward, for years and years it seemed", "James has waited years for one day.", made = 2, word = 60),
                pickNote("n2", "jane", "I am no bird; and no net ensnares me", "Voice of independence.", made = 1, word = 140),
            ),
        )

        var shot by mutableStateOf(Shot.SHELF)
        var theme by mutableStateOf(AppTheme.LIGHT)
        var leftHanded by mutableStateOf(false)
        var writeFocus by mutableStateOf(false)
        var writeKeyboardDp by mutableStateOf(0.dp)

        ui.activity.runOnUiThread { ui.activity.enableEdgeToEdge() }
        ui.setContent {
            ReaderTheme(theme) {
                CompositionLocalProvider(LocalLeftHanded provides leftHanded, LocalReaderMotionScale provides 0f) {
                    val navTabs = AppDestination.entries.map { it.navTab() }
                    when (shot) {
                        Shot.SHELF -> Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            bottomBar = { ReaderBottomNav(navTabs, AppDestination.JOURNAL, {}) },
                        ) { padding ->
                            JournalShelfScreen(
                                books = approvedBooks,
                                drafts = emptyList(),
                                contentPadding = padding,
                                actions = noopShelfActions(),
                            )
                        }
                        Shot.DRAFTS -> Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            bottomBar = { ReaderBottomNav(navTabs, AppDestination.JOURNAL, {}) },
                        ) { padding ->
                            JournalShelfScreen(
                                books = approvedBooks,
                                drafts = sampleDrafts,
                                contentPadding = padding,
                                actions = noopShelfActions(),
                            )
                        }
                        Shot.EMPTY -> Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            bottomBar = { ReaderBottomNav(navTabs, AppDestination.JOURNAL, {}) },
                        ) { padding ->
                            JournalShelfScreen(
                                books = emptyList(),
                                drafts = emptyList(),
                                contentPadding = padding,
                                actions = noopShelfActions(),
                            )
                        }
                        Shot.LONG_NAME -> Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            bottomBar = { ReaderBottomNav(navTabs, AppDestination.JOURNAL, {}) },
                        ) { padding ->
                            JournalShelfScreen(
                                books = longBooks,
                                drafts = emptyList(),
                                contentPadding = padding,
                                actions = noopShelfActions(),
                            )
                        }
                        Shot.INSIDE -> Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            bottomBar = { ReaderBottomNav(navTabs, AppDestination.JOURNAL, {}) },
                        ) { padding ->
                            JournalInsideCoverScreen(
                                book = insideBook,
                                drafts = emptyList(),
                                contentPadding = padding,
                                nowYear = 2026,
                                actions = noopInsideActions(),
                            )
                        }
                        Shot.MANY_ENTRIES -> Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            bottomBar = { ReaderBottomNav(navTabs, AppDestination.JOURNAL, {}) },
                        ) { padding ->
                            JournalInsideCoverScreen(
                                book = manyEntriesBook(),
                                drafts = emptyList(),
                                contentPadding = padding,
                                nowYear = 2026,
                                actions = noopInsideActions(),
                            )
                        }
                        Shot.READER -> Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            bottomBar = { ReaderBottomNav(navTabs, AppDestination.JOURNAL, {}) },
                        ) { padding ->
                            JournalEntryReaderScreen(
                                book = readerSampleBook(),
                                currentIndex = 0,
                                contentPadding = padding,
                                nowYear = 2026,
                                actions = JournalEntryReaderActions({}, {}, {}, {}, { _, _ -> }),
                            )
                        }
                        Shot.WRITE -> {
                            val keyboardPx = with(LocalDensity.current) { writeKeyboardDp.roundToPx() }
                            val content = @androidx.compose.runtime.Composable {
                                JournalWriteScreen(
                                    textFieldState = writeField,
                                    bookName = "Days",
                                    canChangeBook = true,
                                    books = approvedBooks,
                                    dateMillis = dec22,
                                    passage = writePassage,
                                    notes = { samplePickNotes },
                                    status = WritingStatus.READY,
                                    busy = false,
                                    dirty = false,
                                    canSave = true,
                                    autoFocus = writeFocus,
                                    nowYear = 2026,
                                    actions = noopWriteActions(),
                                )
                            }
                            if (keyboardPx > 0) {
                                val ime = WindowInsetsCompat.Builder()
                                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboardPx))
                                    .setVisible(WindowInsetsCompat.Type.ime(), true)
                                    .build()
                                DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(ime)) {
                                    InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) { content() }
                                }
                            } else {
                                content()
                            }
                        }
                        Shot.ARRANGE -> DeleteJournalDialog(approvedBooks[0], approvedBooks.drop(1), {}, {})
                        Shot.SEARCH -> Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            bottomBar = { ReaderBottomNav(navTabs, AppDestination.SEARCH, {}) },
                        ) { padding ->
                            val pages = listOf("12 years since I first read Emma. She has not changed. I have.", "Years later the same line.", "I read for years without a note.", "Ten years, five trains.")
                            val found = approvedBooks.take(4).mapIndexed { i, book ->
                                val entry = JournalEntryEntity("p$i", book.sectionId, bookId = null, startWord = null, reflection = pages[i], position = 0, createdAtMillis = 1, updatedAtMillis = 1)
                                JournalResults(JournalSectionEntity(book.sectionId, book.name, i, 1), listOf(JournalPage(entry, entry.reflection)))
                            }
                            SearchScreen(
                                "years", SearchState("years", emptyList(), found, emptyList(), SearchStage.DONE), BookArt({ File("/nonexistent") }, emptyMap()),
                                padding, SearchActions(), approvedBooks.associate { it.sectionId to JournalBookAppearance.coverFace(it.cloth) },
                            )
                        }
                        Shot.DIALOG_SHELF -> ShelfDeleteDialog(
                            shelfName = "For rainy days",
                            bookCount = 6,
                            onDismiss = {},
                            onConfirm = {},
                        )
                        Shot.DIALOG_NOTE -> {
                            val book = BookEntity("b1", "To the Lighthouse", "Virginia Woolf", 32_000, 1L)
                            val note = NoteEntity("n1", "b1", 60, 74, "the wonder to which he had looked forward", "James has waited years.", 1L, 1L)
                            val item = SlipItem("note:n1", "b1", note, emptyList(), HighlightMarker.SKY, null, journalPages = 1)
                            dev.readonmob.reader.ReaderPanelHost(
                                open = true,
                                title = "Note actions",
                                onClose = {},
                                leftHanded = false,
                                panel = {
                                    SlipPanel(
                                        item = item,
                                        book = book,
                                        categories = emptyList(),
                                        confirming = true,
                                        chapterLabel = { "Chapter 1" },
                                        actions = SlipPanelActions({}, {}, {}, null, null, null, {}, {}),
                                    )
                                },
                            ) { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) }
                        }
                        Shot.NOTE_CURSOR -> {
                            val keyboardPx = with(LocalDensity.current) { 260.dp.roundToPx() }
                            val ime = WindowInsetsCompat.Builder()
                                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboardPx))
                                .setVisible(WindowInsetsCompat.Type.ime(), true)
                                .build()
                            val session = NoteEditorSessionState(
                                bookId = "b1",
                                startWord = 60,
                                endWordExclusive = 74,
                                noteId = null, baseRevisionMillis = null, linkedHighlightIds = emptyList(), draftId = null, draftUpdatedAtMillis = null,
                                includeSelection = true, excerpt = "the wonder to which he had looked forward", starred = false, isQuote = false, paperTone = null,
                                baseline = NoteEditorSnapshot(true, "", "", null, false, false, null),
                                body = "James has waited years for one day. Mrs. Ramsay knows what a promise means to a child.",
                                categoryId = "sky",
                                textsLoaded = 1,
                            )
                            val cats = listOf(BookCategory("sky", "Wonder", HighlightMarker.SKY))
                            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(ime)) {
                                InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) {
                                    NotePanel(
                                        session = session,
                                        categories = cats,
                                        title = "The Window",
                                        dark = false,
                                        leftHanded = false,
                                        asksOverlap = false,
                                        actions = NotePanelActions({}, {}, {}, {}, {}, { dev.readonmob.reader.data.CategoryChange.Missing }, {}, {}),
                                    ) { _, mod -> androidx.compose.foundation.layout.Box(mod) }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (singleShot != null) {
            when (singleShot) {
                "shelf" -> { shot = Shot.SHELF; save("shelf-shape", waitCoverAt = 0.28f to 0.30f) }
                "inside" -> { shot = Shot.INSIDE; save("inside-shape", extraWaitMs = 900) }
                "note" -> { shot = Shot.NOTE_CURSOR; save("note-shape", extraWaitMs = 900) }
                "blank" -> {
                    writeField.edit { replace(0, length, "") }
                    shot = Shot.WRITE; writeFocus = true; save("blank-shape", extraWaitMs = 900)
                }
                "write" -> { shot = Shot.WRITE; writeFocus = true; save("write-shape", extraWaitMs = 900) }
                else -> { shot = Shot.SHELF; save(singleShot, waitCoverAt = 0.28f to 0.30f) }
            }
            return
        }

        // 1. Shelf: light, dark, cream, left-handed, empty, long names, drafts, arrange
        shot = Shot.SHELF
        save("08-journal-shelf", waitCoverAt = 0.28f to 0.30f)
        theme = AppTheme.DARK; save("08-journal-shelf-dark", waitCoverAt = 0.28f to 0.30f)
        theme = AppTheme.CREAM; save("08-journal-shelf-cream", waitCoverAt = 0.28f to 0.30f)
        theme = AppTheme.LIGHT; leftHanded = true; save("08-journal-shelf-left", waitCoverAt = 0.28f to 0.30f); leftHanded = false

        shot = Shot.EMPTY; save("08-journal-empty", extraWaitMs = 600)
        shot = Shot.LONG_NAME; save("08-journal-long-name", waitCoverAt = 0.28f to 0.30f)
        shot = Shot.DRAFTS; save("08-journal-drafts", waitCoverAt = 0.28f to 0.36f)
        shot = Shot.ARRANGE; save("08-journal-delete-move", extraWaitMs = 400)

        // 2. Inside cover: light, dark, cream, left-handed, hundreds of entries, entry reader
        shot = Shot.INSIDE
        save("08-journal-inside-cover", extraWaitMs = 800)
        theme = AppTheme.DARK; save("08-journal-inside-cover-dark", extraWaitMs = 500)
        theme = AppTheme.CREAM; save("08-journal-inside-cover-cream", extraWaitMs = 500)
        theme = AppTheme.LIGHT; leftHanded = true; save("08-journal-inside-cover-left", extraWaitMs = 400); leftHanded = false
        shot = Shot.MANY_ENTRIES; save("08-journal-many-entries", extraWaitMs = 600)
        shot = Shot.READER; save("08-journal-entry-reader", extraWaitMs = 500)

        // 3. Writing: light (with open 260 dp keyboard matching KY=584 in approved/09-journal-write.jpg), dark, cream, left-handed, extra panels
        shot = Shot.WRITE
        writeFocus = true
        writeKeyboardDp = 260.dp
        save("09-journal-write", extraWaitMs = 1000)
        theme = AppTheme.DARK; save("09-journal-write-dark", extraWaitMs = 500)
        theme = AppTheme.CREAM; save("09-journal-write-cream", extraWaitMs = 500)
        theme = AppTheme.LIGHT; leftHanded = true; save("09-journal-write-left", extraWaitMs = 500); leftHanded = false
        writeKeyboardDp = 0.dp
        ui.onNodeWithText("Add from Notes").performClick()
        save("09-journal-note-picker", extraWaitMs = 500)
        ui.activity.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.waitForIdle()
        ui.onNodeWithText("Days").performClick()
        save("09-journal-book-picker", extraWaitMs = 500)

        // 4. Rubik typography delete dialogs (journal book already saved as 08-journal-delete-move) + NotePanel cursor
        shot = Shot.DIALOG_SHELF; save("dialog-delete-shelf", extraWaitMs = 500)
        shot = Shot.DIALOG_NOTE; save("dialog-delete-note", extraWaitMs = 500)
        shot = Shot.NOTE_CURSOR; save("05-note-panel-cursor", extraWaitMs = 900)
        shot = Shot.SEARCH; save("12-search-journal-books", extraWaitMs = 1500)
    }

    private fun save(
        name: String,
        extraWaitMs: Long = 350L,
        waitCoverAt: Pair<Float, Float>? = null,
    ) {
        ui.waitForIdle()
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        var bitmap: Bitmap? = null
        if (waitCoverAt != null) {
            val deadline = System.currentTimeMillis() + 10_000L
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(300L)
                ui.waitForIdle()
                val shot = automation.takeScreenshot()
                if (shot != null) {
                    val px = shot.getPixel((shot.width * waitCoverAt.first).toInt(), (shot.height * waitCoverAt.second).toInt())
                    val isPlaceholder = px == 0xFFE4E3DC.toInt() || px == 0xFF34373C.toInt() || px == 0xFFE5D8BB.toInt() ||
                        (AndroidColor.red(px) == AndroidColor.green(px) && AndroidColor.green(px) == AndroidColor.blue(px))
                    if (!isPlaceholder) {
                        Thread.sleep(400L)
                        ui.waitForIdle()
                        shot.recycle()
                        bitmap = automation.takeScreenshot()
                        break
                    }
                    bitmap?.recycle()
                    bitmap = shot
                }
            }
        } else {
            Thread.sleep(extraWaitMs)
            ui.waitForShownFrame()
            bitmap = automation.takeScreenshot()
        }
        val finalBitmap = requireNotNull(bitmap) { "Screenshot failed for $name" }
        val dir = File(ui.activity.getExternalFilesDir(null), "journal-pictures").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { out ->
            finalBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        finalBitmap.recycle()
    }

    private fun dateMillis(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun approvedShelfBooks(): List<JournalBookCard> = listOf(
        JournalBookCard("days", "Days", "navy", totalEntries = 42, totalWords = 6000, sizeWeight = 1.0f, thicknessWords = 120_000),
        JournalBookCard("maya", "For Maya", "chestnut", totalEntries = 9, totalWords = 1425, sizeWeight = 0.60f, thicknessWords = 34_000),
        JournalBookCard("lines", "Lines I keep", "sand", totalEntries = 24, totalWords = 3093, sizeWeight = 0.78f, thicknessWords = 60_000),
        JournalBookCard("why", "Why I read", "forest", totalEntries = 11, totalWords = 1579, sizeWeight = 0.62f, thicknessWords = 26_000),
        JournalBookCard("trips", "Trips", "oxblood", totalEntries = 5, totalWords = 773, sizeWeight = 0.50f, thicknessWords = 16_000),
    )

    private fun approvedInsideBook(): JournalBookCard = JournalBookCard(
        sectionId = "days",
        name = "Days",
        cloth = "navy",
        entries = listOf(
            JournalEntryCard("e1", "days", "Walked home the long way", dateMillis(2026, 12, 19)),
            JournalEntryCard("e2", "days", "What James wants", dateMillis(2026, 12, 16)),
            JournalEntryCard("e3", "days", "A quiet Friday", dateMillis(2026, 12, 11)),
        ),
        totalEntries = 42,
        firstEntryMillis = dateMillis(2026, 1, 3),
    )

    private fun longNameBooks(): List<JournalBookCard> = listOf(
        JournalBookCard(
            "long1",
            "Notes on Long Winter Walks Along the Northern Coastline",
            "forest",
            totalEntries = 30,
            totalWords = 4000,
        ),
        JournalBookCard(
            "long2",
            "UnbrokenTitleWithoutSpacesForOverflowTestingOnSmallScreens",
            "chestnut",
            totalEntries = 10,
            totalWords = 1200,
        ),
    )

    private fun manyEntriesBook(): JournalBookCard {
        val entries = (1..200).map { i ->
            JournalEntryCard(
                id = "many-$i",
                sectionId = "many",
                reflection = "Entry number $i from a full year of reading and daily reflections",
                createdAtMillis = dateMillis(2026, 12, 22) - i * 86_400_000L,
            )
        }
        return approvedInsideBook().copy(
            sectionId = "many",
            name = "A Very Long Notebook Name Kept Over Many Seasons",
            entries = entries,
            totalEntries = 200,
        )
    }

    private fun readerSampleBook(): JournalBookCard = approvedInsideBook().copy(
        entries = listOf(
            JournalEntryCard(
                id = "r1",
                sectionId = "days",
                reflection = "I waited like this for the sea once. We drove all night and I kept asking if it was close. I had forgotten that the asking was the good part.",
                createdAtMillis = dateMillis(2026, 12, 22),
                bookId = "lighthouse",
                bookTitle = "To the Lighthouse",
                startWord = 60,
                excerpt = "the wonder to which he had looked forward, for years and years it seemed",
                linkedNoteBody = "James has waited years for one day.",
                marker = HighlightMarker.SKY,
            ),
            JournalEntryCard("r2", "days", "Walked home the long way", dateMillis(2026, 12, 19)),
        ),
    )

    private fun noopShelfActions() = JournalShelfActions({}, {}, {}, {})
    private fun noopInsideActions() = JournalInsideCoverActions({}, {}, onOpenEntry = {}, onWrite = {})
    private fun noopWriteActions() = JournalWriteActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {})
}
