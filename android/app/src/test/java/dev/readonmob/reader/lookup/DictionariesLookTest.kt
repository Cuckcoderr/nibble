package dev.readonmob.reader.lookup

import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

/** The owner asked for Dictionaries to look like Settings on 24 December 2026. */
@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class DictionariesLookTest {
    @get:Rule val ui = createComposeRule()

    private fun pack(name: String, language: String, entries: Int, bytes: Long, builtIn: Boolean) = DictionaryPackInfo(
        displayName = name, language = language, entryCount = entries, installedSizeBytes = bytes, builtIn = builtIn,
        editionId = language, format = DictionaryEditionFormat.SQLITE_INDEX, status = DictionaryEditionStatus.READY,
    )

    private fun drawn(words: String): TextLayoutResult {
        val found = ArrayList<TextLayoutResult>()
        ui.onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(found)
        return found.single()
    }

    @Test
    fun itHasTheSizesNumbersAndColorsOfSettings() {
        var error = Color.Unspecified
        ui.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                error = MaterialTheme.colorScheme.error
                DictionarySettingsSection(
                    listOf(pack("English", "en", 172_049, 61_000_000, builtIn = true), pack("Dutch", "nl", 58_310, 24_000_000, builtIn = false)),
                    importing = false, statusMessage = null, onImportClick = {}, onCancelImport = {}, onRemovePack = {}, onViewCredits = {},
                )
            }
        }
        ui.onAllNodesWithText("Offline dictionaries").assertCountEquals(0)
        assertEquals(18.sp, drawn("English").layoutInput.style.fontSize)
        val facts = drawn("Built in, 172,049 entries, 61 MB").layoutInput.style
        assertEquals(16.sp, facts.fontSize)
        assertEquals(ReaderTokens.Light.neighbor, facts.color)
        assertEquals(16.sp, drawn("Added by you, 58,310 entries, 24 MB").layoutInput.style.fontSize)
        assertEquals(error, drawn("Remove").layoutInput.style.color)
    }

    @Test
    fun addPreviewShowsReaderFacingFactsAndHidesTheEditionId() {
        ui.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                DictionaryImportPreviewDialog(
                    preview = DictionaryImportPreview(
                        uri = Uri.parse("content://test/dictionary"),
                        fileName = "dictionary.sqlite",
                        format = DictionaryImportFormat.SQLITE,
                        sourceSizeBytes = 61_000_000,
                        estimatedInstalledBytes = 61_000_000,
                        availableStorageBytes = 200_000_000,
                        editionId = "invented-de-042",
                        displayName = "German",
                        language = "de",
                        entryCount = 84_210,
                    ),
                    busy = false,
                    onConfirm = {},
                    onDismiss = {},
                )
            }
        }
        ui.onNodeWithText("Add this dictionary?").assertIsDisplayed()
        ui.onNodeWithText("Name").assertIsDisplayed()
        ui.onNodeWithText("German").assertIsDisplayed()
        ui.onNodeWithText("Entries").assertIsDisplayed()
        ui.onNodeWithText("84,210").assertIsDisplayed()
        ui.onNodeWithText("61 MB").assertIsDisplayed()
        ui.onNodeWithText("invented-de-042", substring = true).assertDoesNotExist()
    }
}
