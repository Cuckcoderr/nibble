package dev.readonmob.reader.notes

import dev.readonmob.reader.AndroidHostTest
import org.junit.experimental.categories.Category
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.profile.FindField
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A search field keeps the first 200 letters, and a longer paste is cut short, not refused. */
@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
class SearchLimitFieldTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun searchKeepsTheFirst200LettersOfAPasteIntoTheMiddle() = pasteIntoTheMiddle { SearchField(it) }

    @Test
    fun findInSavedWordsKeepsTheFirst200LettersOfAPasteIntoTheMiddle() = pasteIntoTheMiddle { FindField(it) {} }

    private fun pasteIntoTheMiddle(content: @androidx.compose.runtime.Composable (TextFieldState) -> Unit) {
        val field = TextFieldState("a".repeat(190))
        compose.setContent { MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) { content(field) } }
        val words = compose.onNode(hasSetTextAction())
        words.performTextInputSelection(TextRange(100))
        words.performTextInput("b".repeat(20))
        compose.waitForIdle()
        assertEquals("a".repeat(100) + "b".repeat(20) + "a".repeat(80), field.text.toString())
    }
}
