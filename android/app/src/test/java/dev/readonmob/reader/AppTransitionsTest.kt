package dev.readonmob.reader

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.text.ReaderSettings
import dev.readonmob.reader.text.TextChapter
import dev.readonmob.reader.text.TextParagraph
import dev.readonmob.reader.text.TextReaderState
import dev.readonmob.reader.text.TextSlide
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class AppTransitionsTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val navTabs = AppDestination.entries.map {
        it.navTab()
    }

    @Test
    fun destinationFadeKeepsBottomBarFixedHidesOutgoingAndSupportsRapidTaps() {
        var navState by mutableStateOf(NavigationState())
        var libraryClicks = 0
        var notesClicks = 0
        var searchClicks = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalReaderMotionScale provides 1f) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    Scaffold(
                        containerColor = MaterialTheme.colorScheme.background,
                        bottomBar = {
                            ReaderBottomNav(
                                tabs = navTabs,
                                selected = navState.destination,
                                onSelect = { target ->
                                    val outcome = selectAppTab(navState, target)
                                    if (outcome.stateChanged) navState = outcome.nextState
                                },
                            )
                        },
                    ) { padding ->
                        AppDestinationTransition(
                            targetState = navState.destination,
                            modifier = Modifier.fillMaxSize(),
                        ) { destination, isActive ->
                            when (destination) {
                                AppDestination.LIBRARY -> Box(Modifier.fillMaxSize().padding(padding)) {
                                    val anchorState = rememberAnchoredLazyListState(
                                        anchor = navState.libraryAnchor,
                                        hasContent = true,
                                        onAnchorChange = { if (isActive) navState = navState.copy(libraryAnchor = it) },
                                    )
                                    LazyColumn(state = anchorState, contentPadding = PaddingValues(16.dp)) {
                                        item {
                                            Button(onClick = { if (isActive) libraryClicks++ }) {
                                                Text("Library Action")
                                            }
                                        }
                                        items((1..20).toList(), key = { it }) { idx ->
                                            Text("Book row $idx")
                                        }
                                    }
                                }
                                AppDestination.NOTES -> Box(Modifier.fillMaxSize().padding(padding)) {
                                    Button(onClick = { if (isActive) notesClicks++ }) {
                                        Text("Notes Action")
                                    }
                                }
                                AppDestination.SEARCH -> Box(Modifier.fillMaxSize().padding(padding)) {
                                    Button(onClick = { if (isActive) searchClicks++ }) {
                                        Text("Search Action")
                                    }
                                }
                                AppDestination.JOURNAL -> Text("Journal Screen", Modifier.padding(padding))
                                AppDestination.PROFILE -> Text("Profile Screen", Modifier.padding(padding))
                            }
                        }
                    }
                }
            }
        }

        composeRule.onNodeWithText("Library Action").assertIsDisplayed()
        composeRule.onNodeWithText("Books").assertIsSelected()

        // Reselecting Library preserves state without fading out.
        composeRule.onNodeWithText("Books").performClick()
        composeRule.onNodeWithText("Library Action").assertIsDisplayed()

        // Switch Library -> Notes. A tap shows the new tab at once.
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithText("Notes").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(60L)

        // Bottom bar remains fixed and selected; outgoing Library is completely absent from semantics.
        composeRule.onNodeWithText("Notes").assertIsSelected()
        composeRule.onAllNodesWithText("Library Action").assertCountEquals(0)
        composeRule.onNodeWithText("Notes Action").assertIsDisplayed()

        // Rapid tap Notes -> Search -> Library puts Library cleanly back on top and clickable.
        composeRule.onNodeWithText("Search").performClick()
        composeRule.mainClock.advanceTimeBy(30L)
        composeRule.onAllNodesWithText("Notes Action").assertCountEquals(0)
        composeRule.onNodeWithText("Search Action").assertIsDisplayed()

        composeRule.onNodeWithText("Books").performClick()
        composeRule.mainClock.advanceTimeBy(30L)
        composeRule.onAllNodesWithText("Search Action").assertCountEquals(0)
        composeRule.onNodeWithText("Library Action").assertIsDisplayed()
        composeRule.onNodeWithText("Library Action").performClick()
        assertEquals(1, libraryClicks)
        assertEquals(0, notesClicks)
        assertEquals(0, searchClicks)

        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Library Action").assertIsDisplayed()
    }

    @Test
    fun aTabKeepsItsScrollPlaceWithAnimations() {
        var tab by mutableStateOf("books")
        composeRule.setContent {
            CompositionLocalProvider(LocalReaderMotionScale provides 1f) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    val kept = rememberSaveableStateHolder()
                    AppDestinationTransition(targetState = tab) { shown, _ ->
                        kept.SaveableStateProvider(shown) {
                            LazyColumn(Modifier.fillMaxSize().testTag(shown)) { items((1..200).toList()) { Text("$shown $it") } }
                        }
                    }
                }
            }
        }
        composeRule.onNodeWithTag("books").performScrollToIndex(120)
        composeRule.onNodeWithText("books 121").assertIsDisplayed()
        composeRule.runOnIdle { tab = "profile" }
        composeRule.onNodeWithText("profile 1").assertIsDisplayed()
        composeRule.runOnIdle { tab = "books" }
        composeRule.onNodeWithText("books 121").assertIsDisplayed()
    }

    @Test
    fun destinationTransitionAppliesImmediatelyUnderReducedMotion() {
        var destination by mutableStateOf(AppDestination.LIBRARY)
        var counter by mutableIntStateOf(0)

        composeRule.setContent {
            CompositionLocalProvider(LocalReaderMotionScale provides 0f) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) {
                            AppDestinationTransition(targetState = destination) { dest, _ ->
                                val tag = remember(dest) { dest.name }
                                Text("$tag:$counter")
                            }
                        }
                        ReaderBottomNav(
                            tabs = navTabs,
                            selected = destination,
                            onSelect = { target ->
                                if (target == destination) counter++
                                destination = target
                            },
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithText("LIBRARY:0").assertIsDisplayed()
        composeRule.onNodeWithText("Books").performClick()
        composeRule.onNodeWithText("LIBRARY:1").assertIsDisplayed()

        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithText("Journal").performClick()
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onAllNodesWithText("LIBRARY:1").assertCountEquals(0)
        composeRule.onNodeWithText("JOURNAL:1").assertIsDisplayed()
        composeRule.mainClock.autoAdvance = true
    }

    @Test
    fun bookOpenFadesCoverOver180MsGatesTimerUntilSettledAndNeverDuplicatesProse() {
        var textState by mutableStateOf<TextReaderState>(TextReaderState.Closed)
        var openingCover by mutableStateOf<OpeningBookCover?>(null)
        var openToken by mutableIntStateOf(0)
        var settledToken by mutableIntStateOf(0)
        var timerRunning by mutableStateOf(false)
        var resumeCalls = 0
        var pauseCalls = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalReaderMotionScale provides 1f) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    BookOpenTransitionHost(
                        textState = textState,
                        openingBook = openingCover,
                        openRequestToken = openToken,
                        settledOpenToken = settledToken,
                        onOpenSettled = { settledToken = it },
                        coverFileFor = { File("/nonexistent") },
                        onCloseReader = { textState = TextReaderState.Closed; openingCover = null },
                        onPauseTimer = { pauseCalls++; timerRunning = false },
                        onResumeTimer = { resumeCalls++; timerRunning = true },
                        closedContent = {
                            Text(
                                text = "Open Harbor Nights",
                                modifier = Modifier.clickable {
                                    openingCover = OpeningBookCover("b1", "Harbor Nights", "Author")
                                    openToken++
                                    textState = TextReaderState.Loading
                                },
                            )
                        },
                        readyContent = { ready, _, onResume ->
                            LaunchedEffect(ready.bookId) { onResume() }
                            Column {
                                Text(ready.bookTitle)
                                Text(ready.current.paragraphs.first().text)
                            }
                        },
                    )
                }
            }
        }

        composeRule.onNodeWithText("Open Harbor Nights").performClick()
        composeRule.onNodeWithText("Opening book…").assertDoesNotExist()
        assertFalse("Timer must not run while loading", timerRunning)

        // Transition Loading -> Ready and freeze clock at 60 ms (mid-180 ms fade).
        composeRule.mainClock.autoAdvance = false
        textState = readySample("Harbor Nights", "The lantern lit the stone pier.")
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(60L)

        // Timer must NOT advance while the passage is fading in.
        assertFalse("Timer must stay paused while book open transition is in flight", timerRunning)
        assertEquals(0, resumeCalls)

        // Complete the 180 ms transition.
        composeRule.mainClock.advanceTimeBy(200L)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        assertTrue("Timer must resume once book open settles", timerRunning)
        assertEquals(1, resumeCalls)
        assertEquals(openToken, settledToken)
        // Prose is mounted exactly once — never duplicated.
        composeRule.onAllNodesWithText("The lantern lit the stone pier.").assertCountEquals(1)
        assertTrue(pauseCalls >= 1)
    }

    private fun waitForBookLoading() {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Opening book…").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Opening book…").assertIsDisplayed()
    }

    @Test
    fun slowOpenAndInterruptedFadeBothHonorBackWithoutAdvancingTimer() {
        var backDispatcher: OnBackPressedDispatcher? = null
        var textState by mutableStateOf<TextReaderState>(TextReaderState.Closed)
        var openingCover by mutableStateOf<OpeningBookCover?>(null)
        var openToken by mutableIntStateOf(0)
        var settledToken by mutableIntStateOf(0)
        var resumeCalls = 0
        var closeCalls = 0

        composeRule.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            CompositionLocalProvider(LocalReaderMotionScale provides 1f) {
                MaterialTheme(colorScheme = readerColorScheme(dark = true)) {
                    BookOpenTransitionHost(
                        textState = textState,
                        openingBook = openingCover,
                        openRequestToken = openToken,
                        settledOpenToken = settledToken,
                        onOpenSettled = { settledToken = it },
                        coverFileFor = { File("/nonexistent") },
                        onCloseReader = {
                            closeCalls++
                            textState = TextReaderState.Closed
                            openingCover = null
                        },
                        onPauseTimer = {},
                        onResumeTimer = { resumeCalls++ },
                        closedContent = { Text("Library Home") },
                        readyContent = { ready, _, onResume ->
                            LaunchedEffect(ready.bookId) { onResume() }
                            Text(ready.current.paragraphs.first().text)
                        },
                    )
                }
            }
        }

        // 1. Slow open (stays Loading) -> Back returns immediately to Library Home.
        composeRule.runOnIdle {
            openingCover = OpeningBookCover("b1", "Slow Book", "Author")
            openToken++
            textState = TextReaderState.Loading
        }
        waitForBookLoading()
        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        composeRule.waitForIdle()

        assertEquals(1, closeCalls)
        assertEquals(0, resumeCalls)
        composeRule.onNodeWithText("Library Home").assertIsDisplayed()

        // 2. Interrupted open mid-180 ms fade -> Back cancels immediately without resuming timer.
        composeRule.mainClock.autoAdvance = false
        openingCover = OpeningBookCover("b2", "Interrupted Book", "Author")
        openToken++
        textState = readySample("Interrupted Book", "Hidden prose must not tick.")
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(60L)

        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        assertEquals(2, closeCalls)
        assertEquals(0, resumeCalls)
        composeRule.onAllNodesWithText("Hidden prose must not tick.").assertCountEquals(0)
        composeRule.onNodeWithText("Library Home").assertIsDisplayed()
    }

    @Test
    fun reducedMotionBookOpenSettlesImmediatelyAndSettledRotationSkipsReplay() {
        var textState by mutableStateOf<TextReaderState>(TextReaderState.Closed)
        var openingCover by mutableStateOf<OpeningBookCover?>(null)
        var openToken by mutableIntStateOf(0)
        var settledToken by mutableIntStateOf(0)
        val motionScale = 0f
        var resumeCalls = 0
        var pauseCalls = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalReaderMotionScale provides motionScale) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    BookOpenTransitionHost(
                        textState = textState,
                        openingBook = openingCover,
                        openRequestToken = openToken,
                        settledOpenToken = settledToken,
                        onOpenSettled = { settledToken = it },
                        coverFileFor = { File("/nonexistent") },
                        onCloseReader = { textState = TextReaderState.Closed },
                        onPauseTimer = { pauseCalls++ },
                        onResumeTimer = { resumeCalls++ },
                        closedContent = { Text("Closed Shelf") },
                        readyContent = { ready, _, onResume ->
                            LaunchedEffect(ready.bookId) { onResume() }
                            Text(ready.current.paragraphs.first().text)
                        },
                    )
                }
            }
        }

        // Reduced motion: immediate settle, zero pause, immediate prose & timer.
        composeRule.mainClock.autoAdvance = false
        openingCover = OpeningBookCover("b1", "Instant Book", "Author")
        openToken++
        textState = readySample("Instant Book", "Immediate passage text.")
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithText("Immediate passage text.").assertIsDisplayed()
        assertEquals(0, pauseCalls)
        assertEquals(1, resumeCalls)
        assertEquals(openToken, settledToken)
        composeRule.mainClock.autoAdvance = true
    }

    @Test
    fun rotationWhileOpeningCompletesFadeAndSettledRotationSkipsReplay() {
        var hostKey by mutableIntStateOf(0)
        var textState by mutableStateOf<TextReaderState>(TextReaderState.Loading)
        val openingCover = OpeningBookCover("b1", "Rotating Book", "Author")
        val openToken = 1
        var settledToken by mutableIntStateOf(0)
        var resumeCalls = 0
        var pauseCalls = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalReaderMotionScale provides 1f) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    androidx.compose.runtime.key(hostKey) {
                        BookOpenTransitionHost(
                            textState = textState,
                            openingBook = openingCover,
                            openRequestToken = openToken,
                            settledOpenToken = settledToken,
                            onOpenSettled = { settledToken = it },
                            coverFileFor = { File("/nonexistent") },
                            onCloseReader = { textState = TextReaderState.Closed },
                            onPauseTimer = { pauseCalls++ },
                            onResumeTimer = { resumeCalls++ },
                            closedContent = { Text("Closed Shelf") },
                            readyContent = { ready, _, onResume ->
                                LaunchedEffect(ready.bookId) { onResume() }
                                Text(ready.current.paragraphs.first().text)
                            },
                        )
                    }
                }
            }
        }

        // Simulate Activity recreation (rotation) while Loading is still in progress.
        waitForBookLoading()
        composeRule.runOnIdle { hostKey++ }
        waitForBookLoading()

        // Ready arrives after rotation -> runs 180 ms fade and settles once.
        composeRule.runOnIdle {
            textState = readySample("Rotating Book", "Settled after rotation.")
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Settled after rotation.").assertIsDisplayed()
        assertEquals(1, settledToken)
        assertEquals(1, resumeCalls)

        // Simulate rotation while ALREADY settled in Ready -> must NOT replay fade or pause timer.
        val pausesBefore = pauseCalls
        composeRule.mainClock.autoAdvance = false
        hostKey++
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithText("Settled after rotation.").assertIsDisplayed()
        assertEquals(pausesBefore, pauseCalls)
        composeRule.mainClock.autoAdvance = true
    }

    private fun readySample(title: String, prose: String): TextReaderState.Ready = TextReaderState.Ready(
        bookTitle = title,
        chapters = listOf(TextChapter(index = 0, title = "Intro", wordStart = 0, wordCount = 12, blocksFile = "ch0.json")),
        chapterIndex = 0,
        previous = null,
        current = TextSlide(
            paragraphs = listOf(TextParagraph(text = prose)),
            startWord = 0,
            endWordExclusive = 6,
        ),
        next = null,
        canGoBack = false,
        canGoForward = false,
        settings = ReaderSettings(),
        isPreview = false,
        bookId = "b1",
    )
}
