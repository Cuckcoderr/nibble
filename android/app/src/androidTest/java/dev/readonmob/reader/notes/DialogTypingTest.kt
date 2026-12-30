package dev.readonmob.reader.notes

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.R
import dev.readonmob.reader.TextPromptDialog
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.data.JournalSectionEntity
import dev.readonmob.reader.readerColorScheme
import org.junit.Test
import org.junit.runner.RunWith

private const val WORDS = "James has waited years for one day."

/** Every letter typed in the small dialogs must stay in the field and reach what is saved. */
@RunWith(AndroidJUnit4::class)
class DialogTypingTest : RealKeysTest() {
    private var saved: String? = null

    @Test
    fun wordsForTheJournalKeepEveryLetter() = showing({
        SendToJournalDialog(listOf(JournalSectionEntity("s1", "Days", 0, 1)), {}, {}) { _, reflection -> saved = reflection }
    }) {
        checkField(R.string.journal_reflection_optional_hint, R.string.notes_save)
    }

    @Test
    fun aShelfNameKeepsEveryLetter() = showing({
        TextPromptDialog(
            title = application.getString(R.string.library_new_shelf),
            label = application.getString(R.string.library_shelf_name_hint),
            onDismiss = {},
            onSave = { saved = it },
        )
    }) {
        checkField(R.string.library_shelf_name_hint, R.string.notes_save, "A shelf for the sea")
    }

    @Test
    fun renamingFocusesAndSelectsTheOldName() = showing({
        TextPromptDialog(
            title = application.getString(R.string.library_rename_shelf),
            label = application.getString(R.string.library_shelf_name_hint),
            initialValue = "Favorites",
            onDismiss = {},
            onSave = { saved = it },
        )
    }) {
        val label = application.getString(R.string.library_shelf_name_hint)
        eventually<android.view.accessibility.AccessibilityNodeInfo>("The old name is not selected") {
            field(label)?.takeIf { it.isFocused && it.textSelectionStart == 0 && it.textSelectionEnd == "Favorites".length }
        }
        assertField(label, "Favorites")
    }

    private fun checkField(label: Int, save: Int, typed: String = WORDS.repeat(3)) {
        type(application.getString(label), typed)
        assertField(application.getString(label), typed)
        tap(save)
        assertSoon(typed) { saved }
    }

    private fun showing(dialog: @Composable () -> Unit, steps: () -> Unit) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) { dialog() } } }
            steps()
        }
    }
}
