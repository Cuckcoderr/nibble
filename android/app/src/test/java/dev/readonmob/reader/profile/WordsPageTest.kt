package dev.readonmob.reader.profile

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.readerColorScheme
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class WordsPageTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val met = linkedMapOf(
        "approbation" to 26, "ardent" to 41, "convey" to 52, "countenance" to 85, "cupidity" to 5, "inscrutable" to 7, "languid" to 13,
        "perdition" to 7, "physiognomy" to 14, "propitious" to 5, "reticule" to 4, "sagacity" to 2, "sanguine" to 9, "vex" to 39,
    )
    private val state = SavedWords(
        WordCounts.entries(met.keys.mapIndexed { i, word -> VocabularyEntity("id-$i", word, "en", null, "Meaning of $word", null, null, i.toLong()) }),
        met.mapValues { WordCount(it.value, Met.Times(it.value, 2), null, emptyList()) }, met.keys,
    )
    private val actions = WordActions({}, { _, _ -> }, { _, _ -> emptyList() }, { File("/nonexistent") }, { emptyMap() })

    @Test
    fun anOpenedWordNearTheEndComesToItsPlaceWithTheNextWordBelow() {
        composeRule.setContent { MaterialTheme(readerColorScheme(dark = false)) { WordsPage(state, {}, actions) } }
        val header = composeRule.onNodeWithText("Find").getUnclippedBoundsInRoot().top
        composeRule.onNodeWithText("sanguine").performClick()
        composeRule.onNodeWithText("Meaning of sanguine").assertIsDisplayed()
        composeRule.onNodeWithText("sagacity").assertIsDisplayed()
        composeRule.onNodeWithText("vex").assertIsDisplayed()
        // In the picture the word starts 210 dp below the header, whose buttons are 48 dp high with 5 dp under them.
        val top = composeRule.onNodeWithText("sanguine").getUnclippedBoundsInRoot().top - header
        assertEquals(210f, (top - 53.dp).value, 16f)
        composeRule.onNodeWithText("sanguine").performClick()
        composeRule.onNodeWithText("Meaning of sanguine").assertDoesNotExist()
    }

    @Test
    fun theOpenWordStaysThroughRotationAndBackClosesIt() {
        val restoration = StateRestorationTester(composeRule)
        var back: OnBackPressedDispatcher? = null
        restoration.setContent {
            back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            MaterialTheme(readerColorScheme(dark = false)) { WordsPage(state, {}, actions) }
        }
        composeRule.onNodeWithText("ardent").performClick()
        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("Meaning of ardent").assertIsDisplayed()
        composeRule.runOnUiThread { checkNotNull(back).onBackPressed() }
        composeRule.onNodeWithText("Meaning of ardent").assertDoesNotExist()
        composeRule.onNodeWithText("ardent").assertIsDisplayed()
    }

    /** During an import nothing is counted, and the words must still be there. */
    @Test
    fun theWordsShowWhileCountingWaits() = runBlocking {
        val saved = SavedWordsViewModel(ApplicationProvider.getApplicationContext())
        withTimeout(10_000) { saved.follow(listOf(VocabularyEntity("w", "serene", "en", null, "Calm", null, null, 1)), count = false) }
        assertEquals(listOf("serene"), saved.state.value.words.map { it.spelling })
    }

    private fun page(width: Int, text: Float) = composeRule.setContent {
        DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, 780.dp))) {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(text)) {
                MaterialTheme(readerColorScheme(dark = false)) { Box(Modifier.fillMaxSize().testTag("page")) { WordsPage(state, {}, actions) } }
            }
        }
    }

    @Test
    fun atLargeTextTheWholeTitleStandsClearOfBackAndFind() {
        page(360, 2f)
        val title = composeRule.onNodeWithText("14 saved words")
        val drawn = mutableListOf<TextLayoutResult>()
        title.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(drawn)
        val layout = drawn.single()
        // The layout is as wide as the page allows, so the letters say whether they fit.
        assertTrue("The title is cut", !layout.didOverflowHeight && (0 until layout.lineCount).all { layout.getLineRight(it) <= layout.size.width + 1f })
        val words = title.getUnclippedBoundsInRoot()
        for (button in listOf(composeRule.onNodeWithText("Find"), composeRule.onNodeWithContentDescription("Back"))) {
            val it = button.getUnclippedBoundsInRoot()
            assertTrue("$words touches $it", words.top >= it.bottom || words.left >= it.right || words.right <= it.left)
        }
    }

    @Test
    fun atNormalTextTheTitleIsCenteredBetweenBackAndFind() {
        page(390, 1f)
        val page = composeRule.onNodeWithTag("page").getUnclippedBoundsInRoot()
        val title = composeRule.onNodeWithText("14 saved words").getUnclippedBoundsInRoot()
        val find = composeRule.onNodeWithText("Find").getUnclippedBoundsInRoot()
        assertEquals(((page.left + page.right) / 2).value, ((title.left + title.right) / 2).value, 1f)
        assertEquals(((find.top + find.bottom) / 2).value, ((title.top + title.bottom) / 2).value, 1f)
    }

    @Test
    fun aDeletedWordStaysUntilUndo() {
        var deleted by mutableStateOf(false)
        composeRule.setContent {
            MaterialTheme(readerColorScheme(dark = false)) {
                OneWordPage(state.word("vex")!!, state, deleted, PaddingValues(), {}, { deleted = true }, { deleted = false }, actions)
            }
        }
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Delete word"))
        composeRule.onNodeWithText("Delete word").performClick()
        composeRule.onNodeWithText("Undo").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Delete word").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(false, deleted) }
    }
}
