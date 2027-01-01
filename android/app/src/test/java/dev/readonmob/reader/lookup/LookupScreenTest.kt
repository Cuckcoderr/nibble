package dev.readonmob.reader.lookup

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.notes.BookArt
import dev.readonmob.reader.notes.SearchActions
import dev.readonmob.reader.notes.SearchScreen
import dev.readonmob.reader.notes.SearchStage
import dev.readonmob.reader.notes.SearchState
import dev.readonmob.reader.profile.VocabularySaveKey
import dev.readonmob.reader.profile.VocabularySaveResult
import dev.readonmob.reader.readerColorScheme
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class LookupScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun saveWaitsForAChosenMeaningAndSavesItOnce() {
        val saved = mutableListOf<Pair<String, String>>()
        show(convey, onSave = { word, definition -> saved += word to definition; null })

        composeRule.onNodeWithText("convey").assertIsDisplayed()
        composeRule.onNodeWithText("verb, /kənˈveɪ/").assertIsDisplayed()
        composeRule.onNodeWithText("Save").assertIsNotEnabled()

        composeRule.onNodeWithText("To make known.").performClick()
        composeRule.onNodeWithText("express, relay", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("to convey an impression", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Save").assertIsEnabled()
        // A second tap lets the meaning go.
        composeRule.onNodeWithText("To make known.", substring = true).performClick()
        composeRule.onNodeWithText("Save").assertIsNotEnabled()

        composeRule.onNodeWithText("To make known.").performClick()
        composeRule.onNodeWithText("Save").performClick()
        composeRule.onNodeWithText("Saved", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("See saved words").assertIsDisplayed()
        composeRule.onNodeWithText("Save").assertIsNotEnabled()
        assertEquals(listOf("convey" to "verb · To make known."), saved)
    }

    @Test
    fun oldMeaningsTheOriginAndCreditsOpenFromRows() {
        show(convey)
        composeRule.onNodeWithText("To steal.", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("One older meaning").performScrollTo().performClick()
        composeRule.onNodeWithText("To steal.", substring = true).assertExists()
        composeRule.onNodeWithText("Where the word comes from").performScrollTo().performClick()
        composeRule.onNodeWithText("From Old French conveier.").assertExists()
        composeRule.onNodeWithText("License and attribution").performScrollTo().performClick()
        // The credits show without their Markdown signs. The row behind them has longer words than these.
        composeRule.onNodeWithText("Credits").assertExists()
        composeRule.onNodeWithText("#", substring = true).assertDoesNotExist()
    }

    /** The rows stand 46 dp apart, as in the picture, and each one can be touched over 48 dp. */
    @Test
    fun everyRowIsLargeEnoughToTouchAndStaysWhereItIsDrawn() {
        show(convey)
        val rows = listOf("One older meaning", "Where the word comes from", "Ask AI in another app", "License and attribution").map {
            composeRule.onNode(hasText(it, substring = true) and hasClickAction()).getUnclippedBoundsInRoot()
        }
        rows.forEach { assertTrue("A row can be touched over ${it.height}", it.height >= 47.9.dp) }
        val steps = rows.zipWithNext { above, below -> (below.top + below.height / 2) - (above.top + above.height / 2) }
        steps.take(2).forEach { assertEquals(46f, it.value, 0.6f) }
    }

    @Test
    fun aWholePassageLeavesTheSingleWordsOnTheScreen() {
        val passage = "The lamp burned low while the rain kept on falling over the quiet town. ".repeat(4).trim()
        composeRule.setContent {
            CompositionLocalProvider(LocalReaderMotionScale provides 0f) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    Box(Modifier.requiredSize(390.dp, 844.dp)) {
                        LookupScreen(
                            initialQuery = passage,
                            onLookupDetailed = { words, _ ->
                                DictionaryLookupOutcome(words, words, emptyList(), phraseWordSuggestions = listOf("lamp"))
                            },
                            onSaveVocabulary = { _, _, _, _ -> },
                            onAskAi = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }

        waitForAnswer("lamp")
        val panel = composeRule.onNodeWithTag("look_up_panel").getUnclippedBoundsInRoot()
        val word = composeRule.onNodeWithText("lamp").getUnclippedBoundsInRoot()
        // The dark corner covers the lowest 102 dp of the panel.
        assertTrue("The first word ends at ${word.bottom - panel.top} in the panel", word.bottom <= panel.bottom - 102.dp)
        // TalkBack still gets every word.
        composeRule.onNodeWithText(passage).assertExists()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun theCornerCoversNoWordWhileTheKeyboardIsOpen() {
        val words = "lamp course tomorrow evening lighthouse window garden morning weather table fisherman promise".split(" ")
        var leftHanded by mutableStateOf(false)
        composeRule.setContent {
            val keyboard = with(LocalDensity.current) { 300.dp.roundToPx() }
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard))
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .build()
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets)) {
                CompositionLocalProvider(LocalReaderMotionScale provides 0f) {
                    MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                        Box(Modifier.requiredSize(390.dp, 844.dp)) {
                            LookupScreen(
                                initialQuery = "lamp course",
                                onLookupDetailed = { query, _ ->
                                    DictionaryLookupOutcome(query, query, emptyList(), phraseWordSuggestions = words)
                                },
                                onSaveVocabulary = { _, _, _, _ -> },
                                onAskAi = {},
                                onDismiss = {},
                                leftHanded = leftHanded,
                            )
                        }
                    }
                }
            }
        }

        waitForAnswer(words.last())
        for (left in listOf(false, true)) {
            leftHanded = left
            val corner = composeRule.onNodeWithText("Save").getUnclippedBoundsInRoot()
            words.forEach {
                val word = composeRule.onNodeWithText(it).getUnclippedBoundsInRoot()
                val clear = if (left) word.left >= corner.right else word.right <= corner.left
                assertTrue("The corner covers $it with the ${if (left) "left" else "right"} hand", clear)
            }
        }
    }

    @Test
    fun openCreditsAndTheirLicenseComeBackAfterATurn() {
        val restoration = StateRestorationTester(composeRule)
        show(convey, restoration = restoration)
        openCredits()
        composeRule.onNodeWithText("Show full license text").performClick()

        restoration.emulateSavedInstanceStateRestore()
        waitForAnswer()

        composeRule.onNodeWithText("Credits").assertExists()
        composeRule.onNodeWithText("Hide full license text").assertExists()
    }

    /** The list went back to its top, and the chosen meaning was out of sight. */
    @Test
    fun aLongAnswerStandsWhereItWasAfterATurn() {
        val restoration = StateRestorationTester(composeRule)
        show(convey.copy(senses = List(40) { DictionarySense(it + 1, "Meaning number ${it + 1} of a long answer.") }), restoration = restoration)
        val low = { composeRule.onNodeWithText("Meaning number 30 of a long answer.") }
        low().performScrollTo().performClick()

        restoration.emulateSavedInstanceStateRestore()

        composeRule.waitUntil("The answer stands where it was", 8_000) { runCatching { low().assertIsDisplayed() }.isSuccess }
        composeRule.onNodeWithText("Save").assertIsEnabled()
    }

    @Test
    fun theChosenMeaningStaysChosenAfterATurn() {
        val restoration = StateRestorationTester(composeRule)
        show(convey, restoration = restoration)
        composeRule.onNodeWithText("To make known.").performClick()
        composeRule.onNodeWithText("Save").assertIsEnabled()

        restoration.emulateSavedInstanceStateRestore()
        waitForAnswer()

        composeRule.onNodeWithText("Save").assertIsEnabled()
    }

    @Test
    fun creditsOfAGoneDictionaryStayClosed() {
        val restoration = StateRestorationTester(composeRule)
        var found = convey
        show(convey, restoration = restoration, answer = { found })
        openCredits()

        found = convey.copy(editionId = "other-test", editionName = "Other dictionary")
        restoration.emulateSavedInstanceStateRestore()
        waitForAnswer()
        composeRule.onNodeWithText("License and attribution").assertExists()
        composeRule.onNodeWithText("Credits").assertDoesNotExist()

        // Nor do they open by surprise when the dictionary is back.
        found = convey
        restoration.emulateSavedInstanceStateRestore()
        waitForAnswer()
        composeRule.onNodeWithText("Credits").assertDoesNotExist()
    }

    private fun openCredits() {
        composeRule.onNodeWithText("License and attribution").performScrollTo().performClick()
        composeRule.onNodeWithText("Credits").assertExists()
    }

    @Test
    fun askAiShowsTheWordsAndTheAppBeforeAnythingIsSent() {
        val sent = mutableListOf<String>()
        val apps = listOf(AiTarget.InstalledApp("a", "a", "Helper"), AiTarget.InstalledApp("b", "b", "Other helper"))
        var target by mutableStateOf<AiTarget?>(null)
        show(convey, apps = { AskAiApps(target, { apps }) { target = it } }, onAskAi = { sent += it })

        composeRule.onNodeWithText("Ask AI in another app").performScrollTo().performClick()
        composeRule.onNodeWithText("Only these words are sent. The rest of the book stays on this phone.").assertIsDisplayed()
        composeRule.onNodeWithText("Send").assertIsNotEnabled()
        composeRule.onNodeWithText("Helper").performClick()
        composeRule.onNodeWithText("They go to Helper.").assertIsDisplayed()
        composeRule.onNodeWithText("Choose another app").performClick()
        composeRule.onNodeWithText("Other helper").performClick()
        composeRule.onNodeWithText("They go to Other helper.").assertIsDisplayed()
        assertEquals(emptyList<String>(), sent)
        composeRule.onNodeWithText("Send").performClick()
        assertEquals(listOf("convey"), sent)
    }

    @Test
    fun searchScreenShowsCompactDefineActionForShortQueries() {
        var definedQuery: String? = null
        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                SearchScreen(
                    query = "lantern", state = SearchState("lantern", stage = SearchStage.DONE), art = BookArt({ File("/nonexistent") }, emptyMap()),
                    contentPadding = PaddingValues(), actions = SearchActions(onDefine = { definedQuery = it }),
                )
            }
        }

        composeRule.onNodeWithText("Define “lantern”").assertIsDisplayed().performClick()
        assertEquals("lantern", definedQuery)
    }

    @Test
    fun aMeaningCountsAsSavedOnlyAfterStorageSaysSo() {
        val gate = CompletableDeferred<Unit>()
        var fail = true
        show(convey, onSave = { _, _ -> gate.await(); if (fail) "Storage full" else null })

        composeRule.onNodeWithText("To make known.").performClick()
        composeRule.onNodeWithText("Save").performClick()
        composeRule.onNodeWithText("Saving…", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Save").assertIsNotEnabled()
        gate.complete(Unit)
        composeRule.onNodeWithText("Couldn’t save: Storage full", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("See saved words").assertDoesNotExist()

        fail = false
        composeRule.onNodeWithText("Save").assertIsEnabled().performClick()
        composeRule.onNodeWithText("See saved words").assertIsDisplayed()
    }

    private val convey = DictionaryLookupResult(
        headword = "convey", language = "en", languageName = "English", pronunciation = "/kənˈveɪ/", meanings = emptyList(),
        editionId = "en-test", editionName = "English (Wiktionary Compact)", entryId = 1L, partOfSpeech = "verb",
        senses = listOf(
            DictionarySense(1, "To move from one place to another."),
            DictionarySense(2, "To make known.", synonyms = listOf("express", "relay")),
            DictionarySense(3, "To steal.", usageTags = listOf("obsolete")),
        ),
        etymology = "From Old French conveier.",
    )

    /** [onSave] returns the reason when a save fails. */
    private fun show(
        entry: DictionaryLookupResult,
        apps: () -> AskAiApps? = { null },
        onAskAi: (String) -> Unit = {},
        onSave: suspend (word: String, definition: String) -> String? = { _, _ -> null },
        restoration: StateRestorationTester? = null,
        answer: () -> DictionaryLookupResult = { entry },
    ) {
        val content: @Composable () -> Unit = {
            CompositionLocalProvider(LocalReaderMotionScale provides 0f, LocalAskAi provides apps()) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    LookupScreen(
                        initialQuery = entry.headword,
                        onLookupDetailed = { word, _ -> DictionaryLookupOutcome(word, word, listOf(answer().editionId), listOf(answer())) },
                        onSaveVocabulary = { _, _, _, _ -> },
                        onSaveVocabularyConfirmed = { word, language, _, definition ->
                            val key = VocabularySaveKey.of(word, language, definition, "book-1", 10)
                            onSave(word, definition)?.let { VocabularySaveResult.Failed(key, it) } ?: VocabularySaveResult.Saved(key)
                        },
                        onAskAi = onAskAi,
                        onDismiss = {},
                        sourceBookId = "book-1",
                        sourceStartWord = 10,
                        onReadCredits = { DictionaryCreditsText(it, "# Credits", "CC BY-SA 4.0") },
                        onOpenVocabulary = {},
                    )
                }
            }
        }
        if (restoration == null) composeRule.setContent(content) else restoration.setContent(content)
        waitForAnswer()
    }

    /** The dictionary answers from another thread, and the test rule does not wait for that by itself. */
    private fun waitForAnswer(shows: String = "License and attribution") = composeRule.waitUntil("The answer shows $shows", 8_000) {
        composeRule.onAllNodesWithText(shows).fetchSemanticsNodes().isNotEmpty()
    }
}
