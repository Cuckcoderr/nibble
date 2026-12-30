package dev.readonmob.reader.lookup

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.R
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.notes.RealKeysTest
import dev.readonmob.reader.readerColorScheme
import java.util.concurrent.atomic.AtomicReference
import org.junit.Test
import org.junit.runner.RunWith

/** Every letter the reader types in Look up must stay in the field and reach the dictionary. */
@RunWith(AndroidJUnit4::class)
class LookupTypingTest : RealKeysTest() {
    @Test
    fun everyLetterStaysInTheFieldAndReachesTheDictionary() {
        val asked = AtomicReference("")
        val label = application.getString(R.string.lookup_input_hint)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                        LookupScreen(
                            initialQuery = null,
                            onLookupDetailed = { word, _ ->
                                asked.set(word)
                                DictionaryLookupOutcome(word, word, emptyList())
                            },
                            onSaveVocabulary = { _, _, _, _ -> },
                            onAskAi = {},
                            onDismiss = {},
                        )
                    }
                }
            }
            val typed = "an extraordinary joy ".repeat(4).trim()
            type(label, typed)
            assertField(label, typed)
            assertSoon(typed) { asked.get() }
        }
    }
}
