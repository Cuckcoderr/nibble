package dev.readonmob.reader.text

import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.WheelGeometry
import dev.readonmob.reader.data.AnnotationStore
import dev.readonmob.reader.data.BookCategoryStore
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.HighlightMutationStore
import dev.readonmob.reader.data.ImmutableBookSource
import dev.readonmob.reader.data.NoteSaveRequest
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.lookup.DictionaryLookupOutcome
import dev.readonmob.reader.lookup.DictionaryLookupResult
import dev.readonmob.reader.notes.ReaderNoteRequest
import dev.readonmob.reader.readerColorScheme
import dev.readonmob.reader.textEpub
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReaderHighlightsAndLookupAnchorTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val testId = "reader-highlights-${UUID.randomUUID()}"
    private lateinit var context: Context
    private lateinit var directory: File
    private lateinit var database: ReaderDatabase
    private lateinit var importer: EpubImporter
    private lateinit var annotationStore: AnnotationStore
    private lateinit var mutationStore: HighlightMutationStore
    private lateinit var categoryStore: BookCategoryStore
    private lateinit var controllerScope: CoroutineScope

    private val repeatedBody =
        "<p>The silver lantern lit the dark harbor quay. The silver lantern lit the wide harbor pier.</p>"

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        directory = File(context.cacheDir, testId).apply { check(mkdirs()) }
        database = ReaderDatabase.open(context, "$testId.db")
        importer = EpubImporter(context, database.readerDao(), File(directory, "library"))
        annotationStore = AnnotationStore(database)
        mutationStore = HighlightMutationStore(database)
        categoryStore = BookCategoryStore(database)
        controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }

    @After
    fun tearDown() {
        controllerScope.cancel()
        database.close()
        context.deleteDatabase("$testId.db")
        directory.deleteRecursively()
    }

    @Test
    fun marksTheSecondOccurrenceAndATapOnItOpensTheSamePanel() {
        val fixture = importBook(repeatedBody)
        val slide = fixture.slides50.single()
        val paragraphText = slide.paragraphs.single().text
        val firstStart = paragraphText.indexOf("silver lantern")
        val secondStart = paragraphText.indexOf("silver lantern", startIndex = firstStart + 1)
        val secondLanternStart = paragraphText.indexOf("lantern", startIndex = secondStart)

        val controller = buildController(fixture)
        val menu = AndroidMenu()
        var capturedQuote: Triple<String, String, String?>? = null
        var capturedNoteRequest: ReaderNoteRequest? = null
        var nextTurns = 0

        composeRule.setContent {
            run {
                Rows(menu) {
                    TextReaderScreen(
                        state = readyState(fixture, slide),
                        onClose = {},
                        onPrevious = {},
                        onNext = { nextTurns++ },
                        onChapter = {},
                        onSettings = {},
                        onResumeHere = {},
                        onReturnToPlace = {},
                        highlightController = controller,
                        onOpenQuoteComposer = { excerpt, title, author ->
                            capturedQuote = Triple(excerpt, title, author)
                        },
                        readerNoteEditor = { req, dismiss ->
                            capturedNoteRequest = req
                            Surface { TextButton(onClick = dismiss) { Text("Dismiss test editor") } }
                        },
                    )
                }
            }
        }

        val node = composeRule.onNodeWithText(paragraphText)
        val layout = node.textLayoutResult()
        node.performTouchInput {
            longPressAndDrag(
                layout.getBoundingBox(secondStart + 2).center,
                layout.getBoundingBox(secondLanternStart + 3).center,
            )
        }

        // One panel has every action, with the book's own categories.
        for (name in listOf("Ideas", "Habits", "People", "Style", "Funny", "+ New", "Note", "Look up", "Copy", "More")) {
            composeRule.onNodeWithText(name).assertExists()
        }
        assertEquals("Android's menu must stay closed", 0, menu.asked)
        press("Habits")
        composeRule.waitUntil(5_000) { controller.state.value.highlights.size == 1 }

        val created = controller.state.value.highlights.single()
        assertEquals(HighlightMarker.SAGE.id, created.markerId)
        assertEquals(secondStart, created.startCharOffset)
        assertEquals(9, created.startWord)
        assertEquals(11, created.endWordExclusive)

        leaveTheWords()

        // A tap on the mark opens the same panel for it and never turns the page.
        composeRule.waitForIdle()
        node.performTouchInput {
            click(layout.getBoundingBox(secondStart + 2).center)
        }
        composeRule.onNodeWithText("Remove highlight").assertExists()
        composeRule.onNodeWithText("Habits").assertIsSelected()
        assertEquals(0, nextTurns)

        // A quote picture gets only the words, the title and the author.
        press("More")
        press("Quote picture")
        composeRule.waitForIdle()
        assertEquals(Triple("silver lantern", "Harbor Notes", "Fixture Author"), capturedQuote)

        // The page of the slide lists its marks.
        composeRule.runOnUiThread { controller.leaveMark() }
        composeRule.onNodeWithText("Chapters").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Notes").performClick()
        composeRule.onNodeWithText("silver lantern").assertIsDisplayed()
        composeRule.onNodeWithText("Notes").performClick()
        composeRule.waitForIdle()
        // Change highlight, on the panel of the slip, leads here. PassageNotesPanelTest taps it.
        composeRule.runOnUiThread { controller.chooseMark(created.id) }
        composeRule.waitForIdle()
        press("Note")
        composeRule.waitForIdle()

        assertEquals(
            ReaderNoteRequest(
                bookId = fixture.bookId,
                startWord = 9,
                endWordExclusive = 11,
                initialExcerpt = "silver lantern",
                initialIsQuote = false,
                noteId = null,
                highlightId = created.id,
            ),
            capturedNoteRequest,
        )
        composeRule.onNodeWithText("Dismiss test editor").performClick()

        // Remove and Undo restores it.
        val passageBounds = node.fetchSemanticsNode().boundsInRoot
        node.performTouchInput {
            advanceEventTime(viewConfiguration.doubleTapTimeoutMillis + 100L)
            click(layout.getBoundingBox(secondStart + 2).center)
        }
        press("Remove highlight")
        composeRule.waitUntil(5_000) { controller.state.value.highlights.isEmpty() }

        val undo = composeRule.onNodeWithText("Undo").assertIsDisplayed()
        val lookup = composeRule.onNodeWithText("Look up").assertIsDisplayed()
        assertEquals(passageBounds, node.fetchSemanticsNode().boundsInRoot)
        assertTrue(undo.fetchSemanticsNode().boundsInRoot.right < lookup.fetchSemanticsNode().boundsInRoot.right)
        undo.performClick()
        composeRule.waitUntil(5_000) { controller.state.value.highlights.size == 1 }
        assertEquals(secondStart, controller.state.value.highlights.single().startCharOffset)
    }

    /** The name field takes the keyboard from the page, and Compose then lets the chosen words go. */
    @Test
    fun theWordsStayChosenWhileACategoryIsNamed() {
        val fixture = importBook(repeatedBody)
        val slide = fixture.slides50.single()
        val controller = buildController(fixture)
        composeRule.setContent {
            Rows {
                TextReaderScreen(
                    state = readyState(fixture, slide), onClose = {}, onPrevious = {}, onNext = {}, onChapter = {}, onSettings = {},
                    onResumeHere = {}, onReturnToPlace = {}, highlightController = controller,
                    onAddCategory = { categoryStore.add(fixture.bookId, it) }, onRenameCategory = { id, name -> categoryStore.rename(fixture.bookId, id, name) },
                )
            }
        }
        val text = slide.paragraphs.single().text
        val second = text.lastIndexOf("silver lantern")
        val node = composeRule.onNodeWithText(text)
        val layout = node.textLayoutResult()
        node.performTouchInput { longPressAndDrag(layout.getBoundingBox(second + 2).center, layout.getBoundingBox(second + 10).center) }

        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Rename Habits").performScrollTo().performClick()
        composeRule.onNode(hasSetTextAction()).performTextReplacement("Customs")
        composeRule.onNodeWithText("Save").performClick()
        composeRule.waitUntil(5_000) { controller.state.value.categories.any { it.name == "Customs" } }
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("Save").fetchSemanticsNodes().isEmpty() }
        assertTrue("A new name marks nothing", controller.state.value.highlights.isEmpty())

        press("+ New")
        composeRule.onNodeWithContentDescription("Name").performTextReplacement("The sea")
        composeRule.onNodeWithText("Add").performClick()
        composeRule.waitUntil(5_000) { controller.state.value.highlights.size == 1 }
        val mark = controller.state.value.highlights.single()
        assertEquals(second to second + "silver lantern".length, mark.startCharOffset to mark.endCharOffset)
        assertEquals("The sea", controller.state.value.categories.single { it.id == mark.categoryId }.name)
        leaveTheWords()
    }

    /** The fan opens on the first word of a hold. It must mark the words that are chosen when the reader taps it. */
    @Test
    fun theFanMarksEveryWordChosenAfterItOpened() {
        val fixture = importBook(repeatedBody)
        val slide = fixture.slides50.single()
        val controller = buildController(fixture)
        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                TextReaderScreen(
                    state = readyState(fixture, slide), onClose = {}, onPrevious = {}, onNext = {}, onChapter = {}, onSettings = {},
                    onResumeHere = {}, onReturnToPlace = {}, highlightController = controller,
                )
            }
        }
        val text = slide.paragraphs.single().text
        val start = text.lastIndexOf("silver lantern")
        val node = composeRule.onNodeWithText(text)
        val layout = node.textLayoutResult()
        val from = layout.getBoundingBox(start + 2).center
        val to = layout.getBoundingBox(start + 11).center
        node.performTouchInput { down(from); moveTo(from, delayMillis = viewConfiguration.longPressTimeoutMillis + 100L) }
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithTag("category_fan").fetchSemanticsNodes().isNotEmpty() }
        node.performTouchInput { for (step in 1..8) moveTo(from + (to - from) * (step / 8f), delayMillis = 16L); up() }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("category_fan").performTouchInput {
            val (x, y) = WheelGeometry.point(FanGeometry.WORD, FanGeometry.ring(6).middle(1), leftHanded = false)
            click(Offset(width + x * density, height - (FanGeometry.lift(0f) - y) * density))
        }
        composeRule.waitUntil(5_000) { controller.state.value.highlights.isNotEmpty() }
        val mark = controller.state.value.highlights.single()
        assertEquals("silver lantern", text.substring(mark.startCharOffset, mark.endCharOffset))
    }

    @Test
    fun partialOverlapRequiresConfirmationSplitsPreservingNoteAndUndoesAtomically() {
        val fixture = importBook(repeatedBody)
        val slide = fixture.slides50.single()
        val paragraphText = slide.paragraphs.single().text
        val firstStart = paragraphText.indexOf("silver lantern")
        val secondStart = paragraphText.indexOf("silver lantern", startIndex = firstStart + 1)
        val secondLanternStart = paragraphText.indexOf("lantern", startIndex = secondStart)
        val litStart = paragraphText.indexOf("lit", startIndex = secondLanternStart)

        val controller = buildController(fixture)
        val linkedNoteId = UUID.randomUUID().toString()
        runBlocking {
            val selection = ExactTextSelection(
                text = "silver lantern",
                range = TextSourceRange(
                    start = TextSourcePosition(0, 0, secondStart),
                    endExclusive = TextSourcePosition(0, 0, secondStart + "silver lantern".length),
                    wordRange = WordRange(9, 11),
                ),
            )
            val plan = (
                mutationStore.planHighlight(fixture.bookId, selection, HighlightMarker.SAGE.id, fixture.chapterSource, 1_000L)
                    as dev.readonmob.reader.data.HighlightPlanResult.Ready
                ).plan
            val applied = mutationStore.commitHighlightPlan(plan) as dev.readonmob.reader.data.HighlightCommitResult.Applied
            annotationStore.saveNote(
                NoteSaveRequest(
                    noteId = linkedNoteId,
                    bookId = fixture.bookId,
                    startWord = 9,
                    endWordExclusive = 11,
                    excerpt = "silver lantern",
                    body = "Keep this linked note intact",
                    linkedHighlightIds = listOf(applied.highlights.single().id),
                    nowMillis = 1_100L,
                ),
            )
        }

        composeRule.setContent {
            Rows {
                TextReaderScreen(
                    state = readyState(fixture, slide),
                    onClose = {},
                    onPrevious = {},
                    onNext = {},
                    onChapter = {},
                    onSettings = {},
                    onResumeHere = {},
                    onReturnToPlace = {},
                    highlightController = controller,
                )
            }
        }
        composeRule.waitUntil(5_000) { controller.state.value.highlights.size == 1 }

        // Reverse drag across "lantern lit" (partial overlap).
        val node = composeRule.onNodeWithText(paragraphText)
        val layout = node.textLayoutResult()
        node.performTouchInput {
            longPressAndDrag(
                layout.getBoundingBox(litStart + 1).center,
                layout.getBoundingBox(secondLanternStart + 2).center,
            )
        }

        press("Style")
        composeRule.onNodeWithText("Some of these words are already marked. Change them to Style?").assertIsDisplayed()

        // Cancel preserves the original highlight unchanged.
        composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).performSemanticsAction(SemanticsActions.Dismiss)
        composeRule.waitForIdle()
        assertEquals(1, controller.state.value.highlights.size)

        // Confirm splits into unaffected Sage (keeping linkedNoteId) + new Rose highlight.
        press("Style")
        composeRule.onNodeWithText("Change").performClick()
        composeRule.waitUntil(5_000) { controller.state.value.highlights.size == 2 }

        val sagePiece = controller.state.value.highlights.single { it.markerId == HighlightMarker.SAGE.id }
        assertEquals(linkedNoteId, sagePiece.noteId)
        // The mark is saved a moment before the question closes, and Back belongs to the question until then.
        composeRule.waitUntil(5_000) { controller.state.value.pendingOverlap == null }
        composeRule.waitForIdle()

        leaveTheWords()
        // Undo restores the single original Sage mark with its linked note.
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.waitUntil(5_000) { controller.state.value.highlights.size == 1 }
        assertEquals(linkedNoteId, controller.state.value.highlights.single().noteId)
    }

    @Test
    fun aNoteTakesExactlyTheChosenWordsAndAPointNoteTakesNone() {
        val fixture = importBook(repeatedBody)
        val slide = fixture.slides50.single()
        val paragraphText = slide.paragraphs.single().text
        val firstStart = paragraphText.indexOf("silver lantern")
        val secondStart = paragraphText.indexOf("silver lantern", startIndex = firstStart + 1)
        val secondLanternStart = paragraphText.indexOf("lantern", startIndex = secondStart)

        val menu = AndroidMenu()
        val receivedRequests = mutableListOf<ReaderNoteRequest>()

        composeRule.setContent {
            run {
                Rows(menu) {
                    TextReaderScreen(
                        state = readyState(fixture, slide),
                        onClose = {},
                        onPrevious = {},
                        onNext = {},
                        onChapter = {},
                        onSettings = {},
                        onResumeHere = {},
                        onReturnToPlace = {},
                        readerNoteEditor = { req, dismiss ->
                            receivedRequests.add(req)
                            Surface { TextButton(onClick = dismiss) { Text("Close editor") } }
                        },
                    )
                }
            }
        }

        val node = composeRule.onNodeWithText(paragraphText)
        val layout = node.textLayoutResult()
        node.performTouchInput {
            longPressAndDrag(
                layout.getBoundingBox(secondStart + 2).center,
                layout.getBoundingBox(secondLanternStart + 3).center,
            )
        }
        press("Note")
        composeRule.onNodeWithText("Close editor").performClick()

        // Exact 2nd occurrence word bounds [9, 11), NOT whole slide [0, 16).
        val selectionRequest = receivedRequests.last()
        assertEquals(9, selectionRequest.startWord)
        assertEquals(11, selectionRequest.endWordExclusive)
        assertEquals("silver lantern", selectionRequest.initialExcerpt)

    }

    @Test
    fun lookUpFromChosenWordsKeepsThePassageAndSavesTheirPlace() {
        val fixture = importBook(repeatedBody)
        val slide = fixture.slides50.single()
        val paragraphText = slide.paragraphs.single().text
        val firstStart = paragraphText.indexOf("lantern")
        val secondLanternStart = paragraphText.indexOf("lantern", startIndex = firstStart + 1)

        val menu = AndroidMenu()
        var savedVocabStartWord: Int? = null

        composeRule.setContent {
            run {
                Rows(menu) {
                    TextReaderScreen(
                        state = readyState(fixture, slide),
                        onClose = {},
                        onPrevious = {},
                        onNext = {},
                        onChapter = {},
                        onSettings = {},
                        onResumeHere = {},
                        onReturnToPlace = {},
                        onLookupDetailed = { query, _ ->
                            DictionaryLookupOutcome(
                                rawQuery = query,
                                normalizedQuery = query.trim().lowercase(),
                                editionIds = listOf("builtin-en"),
                                results = listOf(
                                    DictionaryLookupResult(
                                        headword = "lantern",
                                        language = "en",
                                        languageName = "English",
                                        pronunciation = "/ˈlæntərn/",
                                        meanings = listOf("A portable lamp with a protective glass casing."),
                                        editionId = "builtin-en",
                                        editionName = "English",
                                    ),
                                ),
                            )
                        },
                        onSaveVocabularyAtWord = { _, _, _, _, startWord ->
                            savedVocabStartWord = startWord
                        },
                    )
                }
            }
        }

        val node = composeRule.onNodeWithText(paragraphText)
        val layout = node.textLayoutResult()
        node.performTouchInput {
            longPressAndDrag(
                layout.getBoundingBox(secondLanternStart + 1).center,
                layout.getBoundingBox(secondLanternStart + 5).center,
            )
        }
        press("Look up")
        assertEquals("Android's menu must stay closed", 0, menu.asked)

        val definition = "A portable lamp with a protective glass casing."
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText(definition).fetchSemanticsNodes().isNotEmpty() }
        // The passage stays above the panel.
        composeRule.onAllNodesWithText(paragraphText).assertCountEquals(1)
        composeRule.onNodeWithText(definition).performClick()
        composeRule.onNodeWithText("Save").performClick()
        composeRule.waitForIdle()
        assertEquals(10, savedVocabStartWord)
    }

    @Test
    fun saveFailureRetainsSelectionForRetryAndPreservesPreviewStateUnderneath() {
        val fixture = importBook(repeatedBody)
        val slide = fixture.slides50.single()
        val paragraphText = slide.paragraphs.single().text
        val firstStart = paragraphText.indexOf("silver lantern")
        val secondStart = paragraphText.indexOf("silver lantern", startIndex = firstStart + 1)
        val secondLanternStart = paragraphText.indexOf("lantern", startIndex = secondStart)

        var failSource = true
        val controller = ReaderHighlightController(
            bookId = fixture.bookId,
            scope = controllerScope,
            annotationStore = annotationStore,
            mutationStore = mutationStore,
            categoryStore = categoryStore,
            loadChapterSource = {
                if (failSource) throw IOException("Simulated failure")
                fixture.chapterSource
            },
            clock = { 5_000L },
        )

        composeRule.setContent {
            Rows {
                TextReaderScreen(
                    state = readyState(fixture, slide).copy(
                        isPreview = true,
                        savedChapterIndex = 0,
                    ),
                    bookSearchQuery = "silver lantern",
                    onClose = {},
                    onPrevious = {},
                    onNext = {},
                    onChapter = {},
                    onSettings = {},
                    onResumeHere = {},
                    onReturnToPlace = {},
                    highlightController = controller,
                )
            }
        }

        composeRule.onNodeWithText("Back to your place").assertIsDisplayed()

        val node = composeRule.onNodeWithText(paragraphText)
        val layout = node.textLayoutResult()
        assertEquals(listOf(firstStart, secondStart), layout.layoutInput.text.spanStyles.map { it.start })
        node.performTouchInput {
            longPressAndDrag(
                layout.getBoundingBox(secondStart + 2).center,
                layout.getBoundingBox(secondLanternStart + 3).center,
            )
        }

        // A failed save keeps the words chosen and offers another try.
        press("Ideas")
        composeRule.onNodeWithText("Try again").assertIsDisplayed()
        assertTrue(controller.state.value.highlights.isEmpty())

        // Retry succeeds, and Back from the words reveals PreviewReturnPanel intact underneath.
        failSource = false
        composeRule.onNodeWithText("Try again").performClick()
        composeRule.waitUntil(5_000) { controller.state.value.highlights.size == 1 }
        leaveTheWords()
        composeRule.onNodeWithText("Back to your place").assertIsDisplayed()
    }

    private fun buildController(fixture: ImportedFixture): ReaderHighlightController =
        ReaderHighlightController(
            bookId = fixture.bookId,
            scope = controllerScope,
            annotationStore = annotationStore,
            mutationStore = mutationStore,
            categoryStore = categoryStore,
            loadChapterSource = { fixture.chapterSource },
            clock = { 3_000L },
        )

    private fun readyState(fixture: ImportedFixture, slide: TextSlide): TextReaderState.Ready =
        TextReaderState.Ready(
            bookTitle = "Harbor Notes",
            bookAuthor = "Fixture Author",
            bookId = fixture.bookId,
            chapters = listOf(fixture.chapter),
            chapterIndex = fixture.chapter.index,
            previous = null,
            current = slide,
            next = null,
            canGoBack = false,
            canGoForward = true,
            settings = ReaderSettings(),
            isPreview = false,
            isFinished = false,
        )

    private fun importBook(body: String): ImportedFixture = runBlocking {
        val epub = textEpub(directory, "hl-${UUID.randomUUID()}.epub", "Harbor Notes", listOf("Harbor" to body))
        importer.importBook(Uri.fromFile(epub)) {}
        val book = database.readerDao().observeBooks().first().single()
        val index = TextBookIndex(importer.indexDirectory(book.id))
        val chapter = index.chapters().single()
        ImportedFixture(
            bookId = book.id,
            chapter = chapter,
            slides50 = index.slides(chapter, wordLimit = 50),
            chapterSource = index.immutableChapterSource(chapter, book.wordCount),
        )
    }

    private fun SemanticsNodeInteraction.textLayoutResult(): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        val action = fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        assertTrue("Expected GetTextLayoutResult action", action != null && action(layouts))
        return layouts.single()
    }

    private fun TouchInjectionScope.longPressAndDrag(start: Offset, end: Offset) {
        down(start)
        moveTo(start, delayMillis = viewConfiguration.longPressTimeoutMillis + 100L)
        val steps = 8
        for (step in 1..steps) {
            val t = step / steps.toFloat()
            moveTo(Offset(start.x + (end.x - start.x) * t, start.y + (end.y - start.y) * t), delayMillis = 16L)
        }
        up()
    }

    private data class ImportedFixture(
        val bookId: String,
        val chapter: TextChapter,
        val slides50: List<TextSlide>,
        val chapterSource: ImmutableBookSource,
    )

    /** Android's own menu. The reader's panel holds the actions, so nothing may ask for this one. */
    private class AndroidMenu : TextContextMenuProvider {
        var asked = 0

        override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
            asked++
            awaitCancellation()
        }
    }

    /** Large text shows the fan as rows with names, which a test can press. */
    @Composable
    private fun Rows(menu: AndroidMenu = AndroidMenu(), content: @Composable () -> Unit) {
        val large = Configuration(LocalConfiguration.current).apply { fontScale = 1.6f }
        CompositionLocalProvider(LocalConfiguration provides large, LocalTextContextMenuToolbarProvider provides menu) {
            MaterialTheme(colorScheme = readerColorScheme(dark = false), content = content)
        }
    }

    /** Marked words stay chosen for a note. Back leaves them. */
    private fun leaveTheWords() {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("Copy").fetchSemanticsNodes().isEmpty() }
    }

    private fun press(name: String) = composeRule.onNodeWithText(name).performScrollTo().performClick()
}
