package dev.readonmob.reader.lookup

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.R
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

/** A long passage is searched by its first 200 letters, and Ask AI still gets all of it. */
@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class LookupLongPassageTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun askAiGetsAPassageOf600Letters() {
        val passage = "sea ".repeat(150).dropLast(1) + "."
        var placed: String? = null
        var sent: String? = null
        compose.setContent {
            MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                LookupScreen(
                    initialQuery = passage,
                    onLookupDetailed = { words, _ -> DictionaryLookupOutcome(words, words, emptyList()) },
                    onSaveVocabulary = { _, _, _, _ -> },
                    onAskAi = { sent = it },
                    onDismiss = {},
                    placeOf = { words -> null.also { placed = words } },
                )
            }
        }
        val ask = context.getString(R.string.look_up_ask_ai_row, context.getString(R.string.lookup_ask_ai))
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(ask)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(ask).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.look_up_send)).performClick()

        assertEquals(600, passage.length)
        assertEquals(passage, sent)
        assertEquals(passage.take(200).trim(), placed)
    }
}
