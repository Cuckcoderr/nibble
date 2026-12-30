package dev.readonmob.reader.text

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.readerColorScheme
import dev.readonmob.reader.textEpub
import java.io.File
import java.util.UUID
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PassageSelectionMappingTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val testId = "passage-selection-${UUID.randomUUID()}"
    private lateinit var context: Context
    private lateinit var directory: File
    private lateinit var database: ReaderDatabase
    private lateinit var importer: EpubImporter

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        directory = File(context.cacheDir, testId).apply { check(mkdirs()) }
        database = ReaderDatabase.open(context, "$testId.db")
        importer = EpubImporter(context, database.readerDao(), File(directory, "library"))
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase("$testId.db")
        directory.deleteRecursively()
    }

    @Test
    fun selectsSecondOccurrenceOfRepeatedPhraseAndSurvivesRepagination() {
        val body = "<p>The silver lantern lit the dark harbor quay. The silver lantern lit the wide harbor pier.</p>"
        val (index, chapter, slides50) = importChapterSlides(body, wordLimit = 50)
        val slide = slides50.single()
        val paragraphText = slide.paragraphs.single().text

        val firstStart = paragraphText.indexOf("silver lantern")
        val secondStart = paragraphText.indexOf("silver lantern", startIndex = firstStart + 1)
        val secondLanternStart = paragraphText.indexOf("lantern", startIndex = secondStart)
        val secondEnd = secondStart + "silver lantern".length
        assertTrue(secondStart > firstStart)

        val harness = SelectionHarness()
        composeRule.setContent {
            harness.Render(slide = slide, chapter = chapter)
        }

        val node = composeRule.onNodeWithText(paragraphText)
        val layout = node.textLayoutResult()
        val startOffset = layout.getBoundingBox(secondStart + 2).center
        val endOffset = layout.getBoundingBox(secondLanternStart + 3).center

        node.performTouchInput {
            longPressAndDrag(startOffset, endOffset)
        }

        composeRule.waitUntil(5_000) { harness.latestSelection != null && harness.settled }
        val selected = requireNotNull(harness.latestSelection)
        assertEquals("silver lantern", selected.text)
        assertEquals(TextSourcePosition(0, 0, secondStart), selected.range.start)
        assertEquals(TextSourcePosition(0, 0, secondEnd), selected.range.endExclusive)
        assertEquals(WordRange(9, 11), selected.range.wordRange)

        assertEquals("Android's menu must stay closed", 0, harness.androidMenus)

        // Select all takes every word of the passage.
        composeRule.runOnIdle { harness.selectAll++ }
        composeRule.waitUntil(5_000) { harness.latestSelection?.text == paragraphText }

        // Repaginating to 10 words (splitting sentences) and 100 words matches ONLY the second occurrence.
        for (limit in listOf(10, 100)) {
            val repaginated = index.slides(chapter, wordLimit = limit)
            val hits = repaginated.flatMap { repSlide ->
                repSlide.paragraphs.mapNotNull { paragraph ->
                    TextSourceMapper.intersect(selected.range, paragraph)?.let { slice ->
                        paragraph.text to paragraph.text.substring(slice.start, slice.endExclusive)
                    }
                }
            }
            assertEquals("Expected single match at wordLimit=$limit", 1, hits.size)
            assertEquals("silver lantern", hits.single().second)
            assertTrue("Matched wrong occurrence at wordLimit=$limit: ${hits.single().first}", hits.single().first.contains("pier"))
        }
    }

    @Test
    fun mapsReverseDragOnSecondOccurrenceToNormalizedImmutableRange() {
        val body = "<p>The silver lantern lit the dark harbor quay. The silver lantern lit the wide harbor pier.</p>"
        val (_, chapter, slides50) = importChapterSlides(body, wordLimit = 50)
        val slide = slides50.single()
        val paragraphText = slide.paragraphs.single().text

        val firstStart = paragraphText.indexOf("silver lantern")
        val secondStart = paragraphText.indexOf("silver lantern", startIndex = firstStart + 1)
        val secondLanternStart = paragraphText.indexOf("lantern", startIndex = secondStart)
        val secondEnd = secondStart + "silver lantern".length

        val harness = SelectionHarness()
        composeRule.setContent {
            harness.Render(slide = slide, chapter = chapter)
        }

        val node = composeRule.onNodeWithText(paragraphText)
        val layout = node.textLayoutResult()
        // Drag in reverse: start on "lantern" and drag left to "silver".
        val rightOffset = layout.getBoundingBox(secondLanternStart + 3).center
        val leftOffset = layout.getBoundingBox(secondStart + 2).center

        node.performTouchInput {
            longPressAndDrag(rightOffset, leftOffset)
        }

        composeRule.waitUntil(5_000) { harness.latestSelection != null }
        val selected = requireNotNull(harness.latestSelection)
        assertEquals("silver lantern", selected.text)
        assertEquals(TextSourcePosition(0, 0, secondStart), selected.range.start)
        assertEquals(TextSourcePosition(0, 0, secondEnd), selected.range.endExclusive)
        assertEquals(WordRange(9, 11), selected.range.wordRange)
    }

    @Test
    fun mapsAChoiceAcrossParagraphs() {
        val body = """
            <h1>Harbor Watch</h1>
            <p>Calm waves met the granite sea wall.</p>
            <p>Bright bells echoed along the bay.</p>
        """.trimIndent()
        val (_, chapter, slides) = importChapterSlides(body, wordLimit = 50)
        val slide = slides.single()
        val p1Text = slide.paragraphs[1].text
        val p2Text = slide.paragraphs[2].text

        val harness = SelectionHarness()
        composeRule.setContent {
            harness.Render(slide = slide, chapter = chapter)
        }

        val p1Node = composeRule.onNodeWithText(p1Text)
        val p2Node = composeRule.onNodeWithText(p2Text)
        val p1Layout = p1Node.textLayoutResult()
        val p2Layout = p2Node.textLayoutResult()

        val graniteStart = p1Text.indexOf("granite")
        val bellsStart = p2Text.indexOf("bells")
        val bellsEnd = bellsStart + "bells".length

        val p1Root = p1Node.fetchSemanticsNode().positionInRoot
        val p2Root = p2Node.fetchSemanticsNode().positionInRoot
        val dragStart = p1Root + p1Layout.getBoundingBox(graniteStart + 2).center
        val dragEnd = p2Root + p2Layout.getBoundingBox(bellsStart + 2).center

        composeRule.onRoot().performTouchInput {
            longPressAndDrag(dragStart, dragEnd)
        }

        composeRule.waitUntil(5_000) { harness.latestSelection != null && harness.settled }
        val selected = requireNotNull(harness.latestSelection)
        assertEquals("granite sea wall.\n\nBright bells", selected.text)
        assertEquals(TextSourcePosition(0, 1, graniteStart), selected.range.start)
        assertEquals(TextSourcePosition(0, 2, bellsEnd), selected.range.endExclusive)
        // Words: 0=Harbor, 1=Watch | 2=Calm, 3=waves, 4=met, 5=the, 6=granite, 7=sea, 8=wall | 9=Bright, 10=bells
        assertEquals(WordRange(6, 11), selected.range.wordRange)

        assertEquals(0, harness.androidMenus)
    }

    @Test
    fun keepsTheTextOfWordsThatHaveNoPlaceInTheBook() {
        val slide = TextSlide(
            paragraphs = listOf(TextParagraph("Lantern glowed brightly.")),
            startWord = 0,
            endWordExclusive = 3,
        )
        val chapter = TextChapter(0, "Chapter One", wordStart = 0, wordCount = 3, blocksFile = "section-0.json")
        val harness = SelectionHarness()

        composeRule.setContent {
            harness.Render(slide = slide, chapter = chapter)
        }

        val node = composeRule.onNodeWithText("Lantern glowed brightly.")
        val layout = node.textLayoutResult()
        node.performTouchInput {
            longClick(layout.getBoundingBox(2).center)
        }

        composeRule.waitUntil(5_000) { harness.settled }
        assertNull(harness.latestSelection)
        assertEquals("Lantern", harness.latestText)
        assertEquals(0, harness.androidMenus)
    }

    private fun importChapterSlides(body: String, wordLimit: Int): Triple<TextBookIndex, TextChapter, List<TextSlide>> =
        runBlocking {
            val epub = textEpub(directory, "selection-${UUID.randomUUID()}.epub", "Harbor Notes", listOf("Harbor" to body))
            importer.importBook(Uri.fromFile(epub)) {}
            val book = database.readerDao().observeBooks().first().single()
            val index = TextBookIndex(importer.indexDirectory(book.id))
            val chapter = index.chapters().single()
            Triple(index, chapter, index.slides(chapter, wordLimit))
        }

    private fun SemanticsNodeInteraction.textLayoutResult(): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        val action = fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        assertTrue("Expected GetTextLayoutResult action on Text node", action != null && action(layouts))
        return layouts.single()
    }

    private fun TouchInjectionScope.longPressAndDrag(start: Offset, end: Offset) {
        down(start)
        moveTo(start, delayMillis = viewConfiguration.longPressTimeoutMillis + 100L)
        val steps = 8
        for (step in 1..steps) {
            val fraction = step / steps.toFloat()
            moveTo(
                Offset(
                    x = start.x + (end.x - start.x) * fraction,
                    y = start.y + (end.y - start.y) * fraction,
                ),
                delayMillis = 16L,
            )
        }
        up()
    }

    private class SelectionHarness {
        @Volatile
        var latestSelection: ExactTextSelection? = null

        @Volatile
        var latestText: String? = null

        /** The finger is up and the words are chosen, so the reader's own panel may open. */
        var settled by mutableStateOf(false)

        /** Android's own menu may never open beside that panel. */
        var androidMenus = 0
        var selectAll by mutableLongStateOf(0L)

        private val toolbarProvider = object : TextContextMenuProvider {
            override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
                androidMenus++
                awaitCancellation()
            }
        }

        @androidx.compose.runtime.Composable
        fun Render(slide: TextSlide, chapter: TextChapter) {
            CompositionLocalProvider(LocalTextContextMenuToolbarProvider provides toolbarProvider) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    Surface(Modifier.fillMaxSize()) {
                        FocusedPassages(
                            state = TextReaderState.Ready(
                                bookTitle = "Harbor Notes",
                                chapters = listOf(chapter),
                                chapterIndex = chapter.index,
                                previous = null,
                                current = slide,
                                next = null,
                                canGoBack = false,
                                canGoForward = false,
                                settings = ReaderSettings(),
                                isPreview = false,
                                isFinished = false,
                            ),
                            onPrevious = {},
                            onNext = {},
                            onScrollExposure = {},
                            onAttachNote = {},
                            onLookupSelection = {},
                            modifier = Modifier.fillMaxSize(),
                            onSelectionTextChanged = { latestText = it },
                            onSelectionRangeChanged = { latestSelection = it },
                            selectAllToken = selectAll,
                            onSelectionSettled = { settled = it },
                        )
                    }
                }
            }
        }
    }
}
