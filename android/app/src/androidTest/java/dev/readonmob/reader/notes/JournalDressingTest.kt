package dev.readonmob.reader.notes

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.ReaderTheme
import dev.readonmob.reader.data.createJournalBook
import dev.readonmob.reader.data.observeJournalBooks
import dev.readonmob.reader.readerColorScheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class JournalDressingTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun doneTheCrossAndBackAllCloseThePageAndNoneDropsAChoice() {
        val app = ApplicationProvider.getApplicationContext<ReaderApplication>()
        val id = runBlocking { app.database.createJournalBook("Days").id }
        try {
            val stored = { runBlocking { app.database.observeJournalBooks().first() }.single { it.section.id == id }.look.cloth }
            val model = JournalViewModel(app)
            val screen = StateRestorationTester(rule)
            screen.setContent { ReaderTheme(readerColorScheme(dark = false)) { JournalDressingHost(model, emptyList()) } }
            val leave = listOf<Pair<String, () -> Unit>>(
                "forest" to { rule.onNodeWithText("Done").performClick() },
                "sand" to { rule.onNodeWithContentDescription("Close").performClick() },
                "oxblood" to { InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK) },
            )
            for ((cloth, close) in leave) {
                rule.waitUntil(5_000) { rule.waitForIdle(); model.bookLooks[id] != null }
                rule.runOnIdle { model.dressCover(id) }
                rule.waitUntil(5_000) { rule.waitForIdle(); model.dressing != null }
                rule.runOnIdle {
                    checkNotNull(model.dressing).run { look = look.copy(cloth = cloth) }
                    model.storeDressing()
                }
                rule.waitUntil(5_000) { rule.waitForIdle(); stored() == cloth }
                // The phone turns: the page is built again and stays as it was.
                screen.emulateSavedInstanceStateRestore()
                assertEquals(cloth, model.dressing?.look?.cloth)
                rule.onNodeWithText("Done").assertIsDisplayed()
                close()
                rule.waitForIdle()
                assertNull(model.dressing)
                rule.onNodeWithText("Done").assertDoesNotExist()
                assertEquals(cloth, stored())
            }
        } finally {
            runBlocking { app.database.readerDao().deleteJournalSection(id) }
        }
    }
}
