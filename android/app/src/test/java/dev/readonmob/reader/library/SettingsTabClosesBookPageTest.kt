package dev.readonmob.reader.library

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.MainActivity
import dev.readonmob.reader.ReaderApplication
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

/** A tab touched in Settings shows that tab, not the page of a book that was open before. */
@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class SettingsTabClosesBookPageTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val room get() = (rule.activity.application as ReaderApplication).database
    private val bookId = "cafe0078".padEnd(64, 'a')

    @Before
    fun seedBook() {
        val now = System.currentTimeMillis()
        room.openHelper.writableDatabase.execSQL(
            "INSERT OR REPLACE INTO books(id,title,author,wordCount,importedAtMillis) VALUES('$bookId','Settings Tab Book','A. Writer',50000,$now)",
        )
        room.invalidationTracker.refreshAsync()
    }

    @After
    fun cleanUp() {
        room.openHelper.writableDatabase.execSQL("DELETE FROM books WHERE id = '$bookId'")
        room.invalidationTracker.refreshAsync()
    }

    @Test
    fun aTabTouchedInSettingsClosesTheBookPage() {
        fun tab(name: String) = hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        rule.onNode(tab("Profile")).performClick()
        rule.waitUntil("Profile", 10_000) { rule.onAllNodes(hasText("Settings")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Settings").performClick()
        rule.waitUntil("Settings", 10_000) { rule.onAllNodes(hasText("Reading settings")).fetchSemanticsNodes().isNotEmpty() }
        // What Look up leaves behind after "Manage dictionaries" in a book that was opened from its page.
        val library = rule.runOnUiThread { ViewModelProvider(rule.activity)[LibraryViewModel::class.java] }
        rule.runOnUiThread { library.openDetails(bookId) }
        rule.waitUntil("book page state", 10_000) { library.bookDetails.value != null }

        rule.onNode(tab("Notes")).performClick()
        rule.waitForIdle()

        rule.waitUntil("book page closed", 10_000) { library.bookDetails.value == null }
        rule.onNodeWithText("Notes and highlights").assertDoesNotExist()
    }
}
