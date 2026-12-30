package dev.readonmob.reader.notes

import dev.readonmob.reader.AndroidHostTest
import org.junit.experimental.categories.Category
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.readerColorScheme
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
class JournalScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val dec19 = LocalDate.of(2026, 12, 19).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private val dec16 = LocalDate.of(2026, 12, 16).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private val dec22 = LocalDate.of(2026, 12, 22).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    @Test
    fun shelfOpensBookDressesCoverAndAddsAJournal() {
        var opened: String? = null
        var dressed: String? = null
        var created = 0
        val books = listOf(
            JournalBookCard("s1", "Days", "navy", totalEntries = 42, totalWords = 6000),
            JournalBookCard("s2", "Trips", "oxblood", totalEntries = 5, totalWords = 773),
        )
        compose.setContent {
            MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                JournalShelfScreen(
                    books = books,
                    drafts = emptyList(),
                    actions = JournalShelfActions(
                        onOpenBook = { opened = it },
                        onDressBook = { dressed = it },
                        onWrite = {},
                        onCreateBook = { created++ },
                    ),
                )
            }
        }
        compose.onNodeWithContentDescription("Days").performClick()
        assertEquals("s1", opened)

        // TalkBack custom action dresses the cover without needing long-press.
        val dressAction = compose.onNodeWithContentDescription("Days").fetchSemanticsNode()
            .config.getOrNull(SemanticsActions.CustomActions)
            ?.firstOrNull { it.label == "Change cover" }
        assertTrue("Change cover custom action must exist for TalkBack", dressAction != null)
        compose.runOnIdle { dressAction!!.action() }
        assertEquals("s1", dressed)

        compose.onNodeWithContentDescription("New journal").performClick()
        assertEquals(1, created)
        compose.onNodeWithText("Arrange").assertDoesNotExist()
    }

    @Test
    fun deletingAnEmptyBookWritesItsNameOnce() {
        compose.setContent {
            MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                DeleteJournalDialog(JournalBookCard("s1", "harbor"), emptyList(), {}, {})
            }
        }
        fun named() = compose.onAllNodesWithText("harbor", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size
        compose.onNodeWithText("Delete “harbor”?").assertIsDisplayed()
        compose.onNodeWithText("It has no entries.").assertIsDisplayed()
        assertEquals("The window names the book in its title only", 1, named())
    }

    /** In the picture the word stands nearer to the edges here, because the corner stands on the bottom bar. */
    @Test
    fun writeStandsInAnOpenJournalOnly() {
        var leftHanded by mutableStateOf(false)
        var inside by mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalLeftHanded provides leftHanded) {
                MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                    val book = JournalBookCard("s1", "Days", totalEntries = 1, totalWords = 10)
                    if (inside) JournalInsideCoverScreen(book, emptyList(), JournalInsideCoverActions({}, {}, onOpenEntry = {}, onWrite = {}))
                    else JournalShelfScreen(listOf(book), emptyList(), JournalShelfActions({}, {}, {}, {}))
                }
            }
        }
        // On the shelf there are only the journals and the plus.
        compose.onNodeWithText("Write").assertDoesNotExist()
        compose.onNodeWithContentDescription("New journal").assertIsDisplayed()
        inside = true
        for (left in listOf(false, true)) {
            compose.runOnIdle { leftHanded = left }
            val corner = compose.onNodeWithText("Write").getUnclippedBoundsInRoot()
            val screen = compose.onRoot().getUnclippedBoundsInRoot()
            assertEquals("Above the bar", 16f, (screen.bottom - corner.bottom).value, 0.6f)
            assertEquals("From the side", 20f, (if (left) corner.left else screen.right - corner.right).value, 0.6f)
        }
    }

    @Test
    fun emptyShelfOffersWriteFirstEntryAndNewBook() {
        var started = false
        compose.setContent {
            MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                JournalShelfScreen(
                    books = emptyList(),
                    drafts = emptyList(),
                    actions = JournalShelfActions(
                        onOpenBook = {},
                        onDressBook = {},
                        onWrite = { started = true },
                        onCreateBook = {},
                    ),
                )
            }
        }
        compose.onNodeWithText("Start a journal").assertIsDisplayed()
        compose.onNodeWithText("Write your first entry").performClick()
        assertTrue(started)
    }

    @Test
    fun aDraftOnTheShelfHasTheWordDraftAndTheNameOfItsJournal() {
        showEmptyJournal(listOf(JournalDraftCard("d2", "s1", "Journal", "The sea was loud", 0)))
        // The row is one node, so its texts are its words, the sign and the journal.
        compose.onNodeWithText("The sea was loud").assertTextEquals("The sea was loud", "Draft", "Journal")
    }

    @Test
    fun writingTheFirstEntryStandsAboveManyDraftsWithoutAScroll() {
        showEmptyJournal(List(5) { JournalDraftCard("d$it", "s1", "Journal", "Draft line $it", dec19) })

        val write = compose.onNodeWithText("Write your first entry").assertIsDisplayed().getUnclippedBoundsInRoot()
        val word = compose.onNodeWithText("+ New book").getUnclippedBoundsInRoot()
        val first = compose.onNodeWithText("Draft line 0").getUnclippedBoundsInRoot()
        assertTrue("Write ends at ${write.bottom}, below the screen", write.bottom <= 700.dp)
        assertTrue("New book stands under Write", word.top >= write.bottom)
        assertEquals("Space above the first draft", 14f, (first.top - word.bottom).value, 0.6f)
    }

    /** The distances of the screen without drafts, which a change for drafts must leave alone. */
    @Test
    fun anEmptyJournalWithoutDraftsKeepsItsDistances() {
        showEmptyJournal(emptyList())

        val body = compose.onNodeWithText("Keep journal entries", substring = true).getUnclippedBoundsInRoot()
        val write = compose.onNodeWithText("Write your first entry").getUnclippedBoundsInRoot()
        val word = compose.onNodeWithText("+ New book").getUnclippedBoundsInRoot()
        assertEquals("Above Write", 32f, (write.top - body.bottom).value, 0.6f)
        assertEquals("Write at the right edge", 390f, write.right.value, 0.6f)
        assertEquals("Above New book", 12f, (word.top - write.bottom).value, 0.6f)
        assertEquals("Beside New book", 28f, word.left.value, 0.6f)
        assertEquals("Height of New book", 48f, (word.bottom - word.top).value, 0.6f)
    }

    private fun showEmptyJournal(drafts: List<JournalDraftCard>) {
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(390.dp, 700.dp))) {
                MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                    JournalShelfScreen(
                        books = emptyList(),
                        drafts = drafts,
                        actions = JournalShelfActions({}, {}, {}, {}),
                    )
                }
            }
        }
    }

    @Test
    fun insideCoverAndEntryReaderSupportSwipeButtonsAndOrphanedSource() {
        val entries = listOf(
            JournalEntryCard(
                id = "e1",
                sectionId = "s1",
                reflection = "Walked home the long way\nThinking about the bay.",
                createdAtMillis = dec19,
                bookId = "b1",
                bookTitle = "To the Lighthouse",
                startWord = 60,
                excerpt = "the wonder to which he had looked forward",
                isOrphanedLink = true,
            ),
            JournalEntryCard(
                id = "e2",
                sectionId = "s1",
                reflection = "What James wants",
                createdAtMillis = dec16,
            ),
        )
        val book = JournalBookCard("s1", "Days", "navy", entries = entries)
        var screen by mutableStateOf("inside")
        var index by mutableIntStateOf(0)
        var openedSource: Pair<String, Int>? = null

        compose.setContent {
            MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                if (screen == "inside") {
                    JournalInsideCoverScreen(
                        book = book,
                        drafts = emptyList(),
                        nowYear = 2026,
                        actions = JournalInsideCoverActions(
                            onShut = {},
                            onDressCover = {},
                            onOpenEntry = { id ->
                                index = entries.indexOfFirst { it.id == id }
                                screen = "reader"
                            },
                            onWrite = {},
                        ),
                    )
                } else {
                    JournalEntryReaderScreen(
                        book = book,
                        currentIndex = index,
                        nowYear = 2026,
                        actions = JournalEntryReaderActions(
                            onBack = { screen = "inside" },
                            onSelectEntry = { index = it },
                            onEdit = {},
                            onDelete = {},
                            onOpenSource = { b, w -> openedSource = b to w },
                        ),
                    )
                }
            }
        }

        compose.onNodeWithText("Walked home the long way").performClick()
        compose.onNodeWithText("Original note removed").assertIsDisplayed()
        compose.onNode(hasClickLabel("Open in the book")).performClick()
        assertEquals("b1" to 60, openedSource)

        compose.onNodeWithContentDescription("Previous entry").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Next entry").assertIsEnabled()
        compose.onNodeWithText("Walked home the long way", substring = true).performTouchInput { swipeLeft() }
        compose.onNodeWithContentDescription("Previous entry").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Next entry").performClick()
        compose.onNodeWithText("What James wants").assertIsDisplayed()
        compose.onNodeWithContentDescription("Previous entry").assertIsEnabled()
        compose.onNodeWithContentDescription("Next entry").assertIsNotEnabled()
    }

    @Test
    fun aQuoteWithoutANoteOfItsOwnIsNotCalledRemoved() {
        var passage by mutableStateOf(JournalAttachedPassage(excerpt = "The wall is wet.", bookTitle = "The sea wall", noteBody = ""))
        compose.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) { WriteSourceDialog(passage, onRemove = {}, onDismiss = {}) }
        }
        compose.onNodeWithText("The wall is wet.").assertIsDisplayed()
        compose.onNodeWithText("Original note removed").assertDoesNotExist()
        compose.runOnIdle { passage = passage.copy(noteBody = null, isOrphaned = true) }
        compose.onNodeWithText("Original note removed").assertIsDisplayed()
    }

    @Test
    fun writeScreenAttachesNoteFromPickerAndSupportsLeftHanded() {
        var attached by mutableStateOf<JournalAttachedPassage?>(null)
        val notes = pickNotes(
            mapOf("b1" to "To the Lighthouse"),
            listOf(pickNote("n1", "b1", "the wonder to which he had looked forward", "James waited years.", made = 1, word = 60)),
        )
        compose.setContent {
            MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                CompositionLocalProvider(LocalLeftHanded provides true) {
                    JournalWriteScreen(
                        textFieldState = rememberTextFieldState(),
                        bookName = "Days",
                        canChangeBook = true,
                        books = listOf(JournalBookCard("s1", "Days")),
                        currentJournalId = "s1",
                        dateMillis = dec22,
                        passage = attached,
                        notes = { notes },
                        status = WritingStatus.READY,
                        busy = false,
                        dirty = false,
                        canSave = attached != null,
                        autoFocus = false,
                        nowYear = 2026,
                        actions = JournalWriteActions(
                            onSave = {},
                            onKeepDraft = {},
                            onDiscard = {},
                            onFlushDraft = {},
                            onSelectBook = {},
                            onCreateBook = {},
                            onAttachNote = { picked ->
                                attached = JournalAttachedPassage(
                                    picked.note?.excerpt, "To the Lighthouse", picked.note?.body,
                                    source = picked.note?.asSource(),
                                )
                            },
                            onRemovePassage = { attached = null },
                            onSaveCopyToBook = {},
                            onCloseConflict = {},
                        ),
                    )
                }
            }
        }
        compose.onNodeWithText("Tuesday 22 December").assertIsDisplayed()
        compose.onNodeWithText("Days").performClick()
        compose.onNodeWithText("Choose a journal").assertIsDisplayed()
        compose.onNode(androidx.compose.ui.test.isSelected() and hasText("Days")).performClick()
        compose.onNodeWithText("Add from Notes").performClick()
        compose.onNodeWithText("To the Lighthouse").performClick()
        compose.onNodeWithText("the wonder to which he had looked forward").assertIsDisplayed()
        compose.onNodeWithText("James waited years.").assertIsDisplayed()
        compose.onNodeWithText("Add from Notes").performClick()
        compose.onNode(androidx.compose.ui.test.isSelected() and hasText("the wonder to which he had looked forward")).assertIsDisplayed()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun writeScreenPlacesAddFromNotesAndSaveDirectlyAboveOpenKeyboard() {
        var leftHanded by mutableStateOf(false)
        var arrived = false
        var keyboardTop = 0.dp
        var screenWidth = 0.dp
        val keyboardHeight = 260.dp

        compose.setContent {
            BoxWithConstraints {
                val density = LocalDensity.current
                val imePx = with(density) { keyboardHeight.roundToPx() }
                keyboardTop = maxHeight - keyboardHeight
                screenWidth = maxWidth
                val insets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imePx))
                    .setVisible(WindowInsetsCompat.Type.ime(), true)
                    .build()
                DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets)) {
                    CompositionLocalProvider(
                        LocalLeftHanded provides leftHanded,
                        LocalReaderMotionScale provides 0f,
                    ) {
                        MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                            arrived = WindowInsets.ime.getBottom(density) == imePx
                            InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) {
                                JournalWriteScreen(
                                    textFieldState = rememberTextFieldState("I waited like this."),
                                    bookName = "Days",
                                    canChangeBook = true,
                                    books = listOf(JournalBookCard("s1", "Days")),
                                    dateMillis = dec22,
                                    passage = null,
                                    notes = { pickNotes() },
                                    status = WritingStatus.READY,
                                    busy = false,
                                    dirty = false,
                                    canSave = true,
                                    autoFocus = true,
                                    nowYear = 2026,
                                    actions = JournalWriteActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}),
                                )
                            }
                        }
                    }
                }
            }
        }
        compose.waitUntil(5_000) { arrived }
        compose.waitForIdle()

        val notesBounds = compose.onNodeWithText("Add from Notes").getUnclippedBoundsInRoot()
        val saveBounds = compose.onNodeWithText("Save").getUnclippedBoundsInRoot()
        assertEquals((saveBounds.top + saveBounds.bottom).value / 2, (notesBounds.top + notesBounds.bottom).value / 2, 1f)
        assertTrue("Save bottom ${saveBounds.bottom} must stand 12 above keyboardTop $keyboardTop", (keyboardTop - saveBounds.bottom).value in 11f..13f)
        assertTrue("Right-handed Save must sit on right half", saveBounds.left > screenWidth / 2)

        leftHanded = true
        compose.waitForIdle()
        val leftNotes = compose.onNodeWithText("Add from Notes").getUnclippedBoundsInRoot()
        val leftSave = compose.onNodeWithText("Save").getUnclippedBoundsInRoot()
        assertEquals((leftSave.top + leftSave.bottom).value / 2, (leftNotes.top + leftNotes.bottom).value / 2, 1f)
        assertTrue("Left-handed Save must stand 12 above keyboardTop", (keyboardTop - leftSave.bottom).value in 11f..13f)
        assertTrue("Left-handed Save must sit on left half", leftSave.right < screenWidth / 2)
    }

    /** The shelf add button and Write follow the chosen hand. The Journal label stays in place. */
    @Test
    fun topAddAndWriteFollowTheChosenHand() {
        var leftHanded by mutableStateOf(false)
        var inside by mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalLeftHanded provides leftHanded, LocalReaderMotionScale provides 0f) {
                MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                    val book = JournalBookCard("s1", "Days")
                    if (inside) JournalInsideCoverScreen(book, emptyList(), JournalInsideCoverActions({}, {}, onOpenEntry = {}, onWrite = {}))
                    else JournalShelfScreen(listOf(book), emptyList(), JournalShelfActions({}, {}, {}, {}))
                }
            }
        }
        for ((page, find) in listOf(false to hasContentDescription("New journal"), true to hasText("Journal"))) {
            inside = page
            leftHanded = false
            val atTop = compose.onNode(find).getUnclippedBoundsInRoot()
            val corner = if (page) compose.onNodeWithText("Write").getUnclippedBoundsInRoot() else null
            leftHanded = true
            val leftTop = compose.onNode(find).getUnclippedBoundsInRoot()
            if (page) assertEquals(atTop, leftTop)
            else assertTrue("New journal moves left", leftTop.right < atTop.left)
            if (corner != null) assertTrue("Write moves", compose.onNodeWithText("Write").getUnclippedBoundsInRoot().right < corner.left)
        }
    }
}

internal fun hasClickLabel(label: String) = androidx.compose.ui.test.SemanticsMatcher("a tap on it is called $label") { node ->
    SemanticsActions.OnClick in node.config && node.config[SemanticsActions.OnClick].label == label
}
