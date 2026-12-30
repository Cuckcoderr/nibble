package dev.readonmob.reader.profile

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.R
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.notes.RealKeysTest
import dev.readonmob.reader.readerColorScheme
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FindWordsRealKeysTest : RealKeysTest() {
    @Test
    fun findKeepsEveryLetterAndTheWordsThatHaveThem() {
        val saved = listOf("languid" to "Slow and tired", "sanguine" to "Cheerful and hopeful", "vex" to "To annoy").mapIndexed { i, (word, meaning) ->
            VocabularyEntity("id-$i", word, "en", null, meaning, null, null, i.toLong())
        }
        val state = SavedWords(WordCounts.entries(saved), ready = setOf("languid", "sanguine", "vex"))
        val actions = WordActions({}, { _, _ -> }, { _, _ -> emptyList() }, { File("/nonexistent") }, { emptyMap() })
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { MaterialTheme(readerColorScheme(dark = false)) { WordsPage(state, {}, actions) } } }
            tap(R.string.words_find)
            val label = application.getString(R.string.words_find_field)
            type(label, "hopeful")
            assertField(label, "hopeful")
            assertSoon(true) { node("sanguine") != null && node("vex") == null }
        }
    }
}
