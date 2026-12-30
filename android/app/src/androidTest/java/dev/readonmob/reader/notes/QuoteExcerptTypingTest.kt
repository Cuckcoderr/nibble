package dev.readonmob.reader.notes

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.R
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.readerColorScheme
import org.junit.Test
import org.junit.runner.RunWith

private const val QUOTE_ADDITION = " I am a free human being."

/** Fast physical key events in "Edit the words" must keep every letter and commit to the draft. */
@RunWith(AndroidJUnit4::class)
class QuoteExcerptTypingTest : RealKeysTest() {

    @Test
    fun editWordsFieldKeepsEveryLetterTypedQuickly() {
        var draft by mutableStateOf(
            QuoteCardDraftState.create(
                excerpt = "I am no bird;",
                bookTitle = "Jane Eyre",
                bookAuthor = "Charlotte Brontë",
                defaultDark = false,
            ),
        )
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                        QuoteCardComposerScreen(
                            draft = draft,
                            onDraftChange = { draft = it },
                            onDismiss = {},
                            onShare = { QuoteShareOutcome.ChooserOpened(it.formatPlainText()) },
                        )
                    }
                }
            }
            tap(R.string.quote_edit_words)
            val label = application.getString(R.string.quote_card_edit_excerpt_hint)
            type(label, QUOTE_ADDITION)
            val expected = "I am no bird;$QUOTE_ADDITION"
            assertField(label, expected)
            tap(R.string.quote_card_done)
            assertSoon(expected) { draft.draftExcerpt }
        }
    }
}
