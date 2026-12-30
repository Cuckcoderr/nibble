package dev.readonmob.reader.text

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.FeltVibrations
import dev.readonmob.reader.data.BookmarkEntity
import dev.readonmob.reader.lookup.DictionaryLookupOutcome
import dev.readonmob.reader.lookup.DictionaryLookupResult
import dev.readonmob.reader.notes.ReaderNoteRequest
import dev.readonmob.reader.openReadingSettings
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReaderTouchTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun twoFingersChangeTheTextAndItIsStoredOnceWhenTheyLeave() {
        val words = List(60) { "lantern$it" }.joinToString(" ")
        val stored = mutableListOf<ReaderSettings>()
        var turned = 0
        var settings by mutableStateOf(ReaderSettings())
        val felt = FeltVibrations()
        composeRule.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides felt) { MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                TextReaderScreen(
                    state = sampleState(
                        previous = null, current = TextSlide(listOf(TextParagraph(words)), 0, 60), next = null,
                        canGoBack = true, canGoForward = true, settings = settings,
                    ),
                    onClose = {}, onPrevious = { turned++ }, onNext = { turned++ }, onChapter = {},
                    onSettings = { stored += it; settings = it }, onResumeHere = {}, onReturnToPlace = {},
                )
            } }
        }
        fun pinch(from: Float, to: Float) {
            composeRule.onNodeWithText(words).performTouchInput {
                pinch(center - Offset(0f, from), center - Offset(0f, to), center + Offset(0f, from), center + Offset(0f, to), 600)
            }
            composeRule.waitForIdle()
        }
        val before = settings.fontSize
        pinch(60f, 90f)
        assertEquals("Stored once", 1, stored.size)
        assertTrue("From $before to ${settings.fontSize}", settings.fontSize > before)
        val large = settings.fontSize
        pinch(90f, 60f)
        assertTrue(settings.fontSize < large)
        assertEquals(2, stored.size)
        assertEquals("No passage turns", 0, turned)
        assertEquals("Only the light ticks of the steps", setOf(HapticFeedbackType.SegmentFrequentTick), felt.kinds.toSet())
        felt.kinds.clear()
        composeRule.onRoot().performTouchInput { click(Offset(width * 0.9f, height * 0.7f)) }
        composeRule.waitForIdle()
        assertEquals(1, turned)
        assertTrue("Turning a passage is never felt: ${felt.kinds}", felt.kinds.isEmpty())
    }

    @Test
    fun aHoldOnTheBookmarkSignOpensTheBookmarksAndATapStillKeepsThePlace() {
        var kept = 0
        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                TextReaderScreen(
                    state = sampleState(
                        previous = null, current = TextSlide(listOf(TextParagraph("The quay is quiet.")), 0, 4), next = null,
                        canGoBack = true, canGoForward = true, settings = ReaderSettings(),
                    ),
                    onClose = {}, onPrevious = {}, onNext = {}, onChapter = {}, onSettings = {}, onResumeHere = {}, onReturnToPlace = {},
                    onToggleBookmark = { kept++ },
                )
            }
        }
        composeRule.onNodeWithContentDescription("Bookmark").performTouchInput { longClick() }
        composeRule.waitForIdle()
        assertEquals(0, kept)
        composeRule.onNodeWithText("Back to your place").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Close").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Bookmark").performClick()
        assertEquals(1, kept)
        // Chapters itself still opens at the chapters.
        composeRule.onNodeWithText("Chapters").performClick()
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText("Back to your place").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun rightHandedTapZonesNavigateForwardAndBackAcrossChapterBreak() {
        var previousCount = 0
        var nextCount = 0

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                TextReaderScreen(
                    state = sampleState(
                        previous = null,
                        current = TextSlide.BLANK,
                        next = null,
                        canGoBack = true,
                        canGoForward = true,
                        settings = ReaderSettings(leftHanded = false),
                    ),
                    onClose = {},
                    onPrevious = { previousCount++ },
                    onNext = { nextCount++ },
                    onChapter = {},
                    onSettings = {},
                    onResumeHere = {},
                    onReturnToPlace = {},
                )
            }
        }

        // Left side is outside the right-handed tap zone.
        composeRule.onRoot().performTouchInput {
            click(Offset(width * 0.15f, height * 0.70f))
            click(Offset(width * 0.15f, height * 0.35f))
        }
        composeRule.waitForIdle()
        assertEquals(0, previousCount)
        assertEquals(0, nextCount)

        // Lower-right advances; upper-right goes back (below top bar).
        composeRule.onRoot().performTouchInput {
            click(Offset(width * 0.85f, height * 0.70f))
            click(Offset(width * 0.85f, height * 0.35f))
        }
        composeRule.waitForIdle()
        assertEquals(1, nextCount)
        assertEquals(1, previousCount)
    }

    @Test
    fun leftHandedTapZonesMirrorNavigationToTheLeftEdge() {
        var previousCount = 0
        var nextCount = 0

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                TextReaderScreen(
                    state = sampleState(
                        previous = null,
                        current = TextSlide(
                            paragraphs = listOf(TextParagraph("Second chapter opening.")),
                            startWord = 10,
                            endWordExclusive = 13,
                        ),
                        next = null,
                        canGoBack = true,
                        canGoForward = true,
                        settings = ReaderSettings(leftHanded = true),
                    ),
                    onClose = {},
                    onPrevious = { previousCount++ },
                    onNext = { nextCount++ },
                    onChapter = {},
                    onSettings = {},
                    onResumeHere = {},
                    onReturnToPlace = {},
                )
            }
        }

        // Right side is outside the left-handed tap zone.
        composeRule.onRoot().performTouchInput {
            click(Offset(width * 0.85f, height * 0.70f))
            click(Offset(width * 0.85f, height * 0.35f))
        }
        composeRule.waitForIdle()
        assertEquals(0, previousCount)
        assertEquals(0, nextCount)

        // Lower-left advances; upper-left goes back.
        composeRule.onRoot().performTouchInput {
            click(Offset(width * 0.15f, height * 0.70f))
            click(Offset(width * 0.15f, height * 0.35f))
        }
        composeRule.waitForIdle()
        assertEquals(1, nextCount)
        assertEquals(1, previousCount)
    }

    @Test
    fun readingSettingsApplyTheSizeFromTheWheel() {
        var applied: ReaderSettings? = null

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                TextReaderScreen(
                    state = sampleState(
                        previous = null,
                        current = TextSlide(
                            paragraphs = listOf(TextParagraph("Sample passage.")),
                            startWord = 0,
                            endWordExclusive = 2,
                        ),
                        next = null,
                        canGoBack = false,
                        canGoForward = false,
                        settings = ReaderSettings(
                            fontSize = 20,
                            wordLimit = 50,
                            dark = false,
                            leftHanded = false,
                            alignment = TextAlignment.LEFT,
                        ),
                    ),
                    onClose = {},
                    onPrevious = {},
                    onNext = {},
                    onChapter = {},
                    onSettings = { applied = it },
                    onResumeHere = {},
                    onReturnToPlace = {},
                )
            }
        }

        composeRule.openReadingSettings()
        composeRule.onNodeWithText("Apply").assertIsDisplayed()
        composeRule.onNodeWithText("23").assertDoesNotExist()
        composeRule.onNodeWithText("20").assertIsDisplayed()
        val wheel = composeRule.onNodeWithContentDescription("Size, 20")
        wheel.performTouchInput {
            // The high end of the slider stands above the thumb corner.
            down(Offset(width - 45.dp.toPx(), height - 302.dp.toPx()))
            up()
        }
        composeRule.onNodeWithText("Apply").performClick()
        assertEquals(36, applied?.fontSize)
        assertEquals(50, applied?.wordLimit)
    }

    /** The bookmark of the book hangs over a bookmarked slide. It is as long as the room above the words allows. */
    @Test
    fun theBookmarkHangsOverABookmarkedSlideButNeverOverWords() {
        val here = TextSlide(listOf(TextParagraph("The quay is quiet.")), 40, 44)
        val long = TextSlide(listOf(TextParagraph(List(300) { "lantern" }.joinToString(" "))), 0, 40)
        var previous by mutableStateOf<TextSlide?>(null)
        var kept by mutableStateOf(emptyList<BookmarkEntity>())
        var taps = 0
        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                TextReaderScreen(
                    state = sampleState(previous = previous, current = here, next = null, canGoBack = true, canGoForward = true, settings = ReaderSettings()),
                    onClose = {}, onPrevious = {}, onNext = {}, onChapter = {}, onSettings = {}, onResumeHere = {}, onReturnToPlace = {},
                    bookmarks = kept, onToggleBookmark = { taps++ },
                )
            }
        }
        // The rows of the screen where the red of the silk shows, in dp.
        fun red(): List<Float> {
            composeRule.waitForIdle()
            val shot = composeRule.onRoot().captureToImage().asAndroidBitmap()
            val scale = composeRule.density.density
            val x = shot.width - (35 * scale).toInt() - (6 * scale).toInt()
            val silk = dev.readonmob.reader.ReaderTokens.Bookmark.toArgb()
            return (0 until shot.height).filter { shot.getPixel(x, it) == silk }.map { it / scale }
        }
        assertTrue("No bookmark yet", red().isEmpty())
        composeRule.runOnIdle { kept = listOf(BookmarkEntity("m1", "b1", 40, "Quay", 1)) }
        val button = composeRule.onNodeWithContentDescription("Bookmarked").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("With room it hangs far below its button: ${red().last()}", red().last() > button.bottom.value + 40)
        composeRule.runOnIdle { previous = long }
        assertTrue("Words reach up to the bar, so it ends above them: ${red().last()}", red().last() < button.bottom.value + 17)
        composeRule.onNodeWithContentDescription("Bookmarked").performClick()
        assertEquals(1, taps)
    }

    @Test
    fun showsChapterNumberFallbackAndCustomLongPressActionsForNoteAndLookup() {
        var lookedUpQueries = mutableListOf<String>()
        val requests = mutableListOf<ReaderNoteRequest>()
        composeRule.setContent {
            run {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    TextReaderScreen(
                        state = sampleState(
                            previous = null,
                            current = TextSlide(listOf(TextParagraph("Lantern glowed brightly.")), 0, 3),
                            next = null,
                            canGoBack = false,
                            canGoForward = false,
                            settings = ReaderSettings(),
                            chapters = listOf(
                                TextChapter(0, null, wordStart = 0, wordCount = 3, blocksFile = "section-0.json"),
                            ),
                            chapterIndex = 0,
                        ),
                        onClose = {},
                        onPrevious = {},
                        onNext = {},
                        onChapter = {},
                        onSettings = {},
                        onResumeHere = {},
                        onReturnToPlace = {},
                        readerNoteEditor = { request, close ->
                            Button(onClick = { requests += request; close() }) { Text("Leave the note") }
                        },
                        onLookupDetailed = { query, _ ->
                            lookedUpQueries.add(query)
                            DictionaryLookupOutcome(query, query, emptyList(), listOf(
                                DictionaryLookupResult(
                                    headword = "lantern",
                                    language = "en",
                                    languageName = "English",
                                    pronunciation = "/ˈlæntərn/",
                                    meanings = listOf("A portable lamp."),
                                ),
                            ))
                        },
                    )
                }
            }
        }

        // Chapter without an explicit title falls back to "Chapter 1".
        composeRule.onNodeWithContentDescription("Chapter 1", substring = true).assertIsDisplayed()

        // Long pressing selects a word and opens the panel with its actions.
        composeRule.onNodeWithText("Lantern glowed brightly.").performTouchInput {
            longClick(Offset(width * 0.1f, height * 0.5f))
        }
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("Copy").fetchSemanticsNodes().isNotEmpty() }
        for (name in listOf("Look up", "Copy", "More", "Note")) composeRule.onNodeWithText(name).assertIsDisplayed()

        // Note opens the editor with the chosen word.
        composeRule.onNodeWithText("Note").performClick()
        composeRule.onNodeWithText("Leave the note").performClick()
        assertEquals(listOf("Lantern"), requests.map { it.initialExcerpt })

        // Long pressing again and invoking "Look up" looks up the selected word.
        composeRule.onNodeWithText("Lantern glowed brightly.").performTouchInput {
            longClick(Offset(width * 0.1f, height * 0.5f))
        }
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("Look up").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Look up").performClick()
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("A portable lamp", substring = true).fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Ask AI in another app").assertExists()
        assertTrue(lookedUpQueries.any { it.equals("Lantern", ignoreCase = true) })
    }

    @Test
    fun backLetsTheChosenWordsGoAndKeepsTheBookOpen() {
        var closed = 0
        var back: OnBackPressedDispatcher? = null
        composeRule.setContent {
            back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                TextReaderScreen(
                    state = sampleState(
                        previous = null, current = TextSlide(listOf(TextParagraph("Lantern glowed brightly.")), 0, 3), next = null,
                        canGoBack = false, canGoForward = false, settings = ReaderSettings(),
                    ),
                    onClose = { closed++ }, onPrevious = {}, onNext = {}, onChapter = {}, onSettings = {}, onResumeHere = {}, onReturnToPlace = {},
                )
            }
        }
        composeRule.onNodeWithText("Lantern glowed brightly.").performTouchInput { longClick(Offset(width * 0.1f, height * 0.5f)) }
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("Copy").fetchSemanticsNodes().isNotEmpty() }
        composeRule.runOnUiThread { requireNotNull(back).onBackPressed() }
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("Copy").fetchSemanticsNodes().isEmpty() }
        assertEquals("The book closed with the words", 0, closed)
        composeRule.runOnUiThread { requireNotNull(back).onBackPressed() }
        composeRule.runOnIdle { assertEquals("The next Back leaves the book", 1, closed) }
    }

    private fun sampleState(
        previous: TextSlide?,
        current: TextSlide,
        next: TextSlide?,
        canGoBack: Boolean,
        canGoForward: Boolean,
        settings: ReaderSettings,
        isFinished: Boolean = false,
        completionFeedback: CompletionFeedback? = null,
        chapters: List<TextChapter> = listOf(
            TextChapter(0, "Chapter One", wordStart = 0, wordCount = 10, blocksFile = "section-0.json"),
            TextChapter(1, "Chapter Two", wordStart = 10, wordCount = 10, blocksFile = "section-1.json"),
        ),
        chapterIndex: Int = 1,
    ): TextReaderState.Ready = TextReaderState.Ready(
        bookTitle = "River Notes",
        chapters = chapters,
        chapterIndex = chapterIndex,
        previous = previous,
        current = current,
        next = next,
        canGoBack = canGoBack,
        canGoForward = canGoForward,
        settings = settings,
        isPreview = false,
        isFinished = isFinished,
        completionFeedback = completionFeedback,
    )
}
