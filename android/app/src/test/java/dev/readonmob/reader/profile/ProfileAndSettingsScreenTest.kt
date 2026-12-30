package dev.readonmob.reader.profile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.AppDestination
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.appearance.AppearanceStyle
import dev.readonmob.reader.appearance.ReadingFont
import dev.readonmob.reader.backup.AskAiTargetPanel
import dev.readonmob.reader.backup.BackupLibraryStats
import dev.readonmob.reader.backup.SettingsRoute
import dev.readonmob.reader.backup.SettingsScreen
import dev.readonmob.reader.lookup.AiTarget
import dev.readonmob.reader.lookup.DictionaryCreditsText
import dev.readonmob.reader.lookup.DictionaryEditionFormat
import dev.readonmob.reader.lookup.DictionaryEditionStatus
import dev.readonmob.reader.lookup.DictionaryPackInfo
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class ProfileAndSettingsScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun openDictionaryCreditsComeBackAfterATurnAndOnceTheListHasLoaded() {
        val restoration = StateRestorationTester(composeRule)
        var packs by mutableStateOf(listOf(english))
        showDictionaries(restoration) { packs }
        openCredits()

        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("Invented credits").assertExists()

        // After Android ended the app, the list is empty until it has loaded.
        packs = emptyList()
        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("Invented credits").assertDoesNotExist()
        packs = listOf(english)
        composeRule.onNodeWithText("Invented credits").assertExists()
    }

    @Test
    fun creditsOfARemovedDictionaryStayClosed() {
        val restoration = StateRestorationTester(composeRule)
        val extra = english.copy(displayName = "Extra words", builtIn = false, editionId = "extra-test")
        var packs by mutableStateOf(listOf(extra))
        showDictionaries(restoration) { packs }
        openCredits()

        packs = listOf(english)
        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("Invented credits").assertDoesNotExist()
        packs = listOf(english, extra)
        composeRule.onNodeWithText("Invented credits").assertDoesNotExist()
    }

    private val english = DictionaryPackInfo(
        "en", "English", 172_049, builtIn = true, editionId = "en-test", format = DictionaryEditionFormat.SQLITE_INDEX,
    )

    private fun openCredits() {
        composeRule.onNodeWithText("License and attribution").performScrollTo().performClick()
        composeRule.onNodeWithText("Invented credits").assertExists()
    }

    @Test
    fun dictionariesOnlyExplainRemovalWhenAnOptionalPackIsPresent() {
        val builtIn = english.copy(status = DictionaryEditionStatus.PENDING_INSTALL)
        var packs by mutableStateOf(listOf(builtIn))
        showDictionaries(StateRestorationTester(composeRule)) { packs }
        val removalNote = "You can remove dictionaries you’ve added. Your saved words stay."

        composeRule.onNodeWithText("English").assertIsDisplayed()
        composeRule.onNodeWithText("Ready on first lookup", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(removalNote).assertDoesNotExist()

        packs = listOf(builtIn, english.copy(displayName = "German", builtIn = false, editionId = "de-test"))
        composeRule.onNodeWithText("German").assertIsDisplayed()
        composeRule.onNodeWithText(removalNote).assertIsDisplayed()
    }

    private fun showDictionaries(restoration: StateRestorationTester, packs: () -> List<DictionaryPackInfo>) =
        restoration.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                SettingsScreen(
                    dictionaryPacks = packs(),
                    savedAiTarget = null,
                    availableAiTargets = emptyList(),
                    backupStatus = null,
                    pendingPreview = null,
                    busy = false,
                    onBack = {},
                    onImportDictionary = {},
                    onSaveAiTarget = {},
                    onClearAiTarget = {},
                    onExportBackup = { _, _ -> },
                    onSelectRestoreFile = {},
                    onConfirmRestore = {},
                    onCancelRestore = {},
                    onReadDictionaryCredits = { DictionaryCreditsText(it, "Invented credits", "CC BY-SA 4.0") },
                    initialRoute = SettingsRoute.DICTIONARIES,
                )
            }
        }

    @Test
    fun theReadingCardGrowsWithASummaryOfTwoLines() {
        var width by mutableStateOf(320.dp)
        var appearance by mutableStateOf(AppearanceStyle(font = ReadingFont.SYSTEM_SERIF, fontSizeSp = 21, theme = AppTheme.CREAM))
        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                Box(Modifier.requiredSize(width, 780.dp)) {
                    SettingsScreen(
                        dictionaryPacks = emptyList(),
                        savedAiTarget = null,
                        availableAiTargets = emptyList(),
                        backupStatus = null,
                        pendingPreview = null,
                        busy = false,
                        onBack = {},
                        onImportDictionary = {},
                        onSaveAiTarget = {},
                        onClearAiTarget = {},
                        onExportBackup = { _, _ -> },
                        onSelectRestoreFile = {},
                        onConfirmRestore = {},
                        onCancelRestore = {},
                        appearance = appearance,
                    )
                }
            }
        }
        fun card() = composeRule.onNodeWithText("Reading settings").fetchSemanticsNode().boundsInRoot
        val summary = composeRule.onNodeWithText("Phone serif, size\u00A021, cream", useUnmergedTree = true)
        val layouts = mutableListOf<TextLayoutResult>()
        summary.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val text = layouts.single()

        assertEquals(2, text.lineCount)
        val below = card().bottom - (summary.fetchSemanticsNode().boundsInRoot.top + text.getLineBottom(1))
        assertTrue("$below px below the summary", below >= with(composeRule.density) { 20.dp.toPx() })

        width = 390.dp
        appearance = AppearanceStyle(font = ReadingFont.LITERATA, fontSizeSp = 21, theme = AppTheme.LIGHT)
        composeRule.onNodeWithText("Literata, size\u00A021, light").assertIsDisplayed()
        assertEquals(112f, with(composeRule.density) { card().height.toDp().value }, 0.5f)
    }

    @Test
    fun theAskAiPanelDoesNotSayThatThereAreNoAppsWhileItStillLooks() {
        var apps by mutableStateOf<List<AiTarget>?>(null)
        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                AskAiTargetPanel(open = true, savedTarget = null, availableTargets = apps, onSelect = {}, onClear = {}, onDismiss = {}) {}
            }
        }
        val none = "No AI app on this phone can take these words."
        composeRule.onNodeWithText(none).assertDoesNotExist()

        apps = listOf(AiTarget.DeviceAssistant("Device assistant"))
        composeRule.onNodeWithText("Device assistant").assertIsDisplayed()
        composeRule.onNodeWithText(none).assertDoesNotExist()

        apps = emptyList()
        composeRule.onNodeWithText(none).assertIsDisplayed()
    }

    @Test
    fun settingsScreenDisplaysReadingSummaryDictionariesAiBackupCreditsAndBottomBar() {
        var appliedStyle: AppearanceStyle? = null
        var savedAi: AiTarget? = null
        var clearedAi = false
        var selectedTab: AppDestination? = null
        val assistant = AiTarget.DeviceAssistant("Device assistant")
        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                SettingsScreen(
                    dictionaryPacks = listOf(english, english.copy(displayName = "German", builtIn = false, editionId = "de-test")),
                    savedAiTarget = savedAi,
                    availableAiTargets = listOf(assistant),
                    backupStatus = null,
                    pendingPreview = null,
                    busy = false,
                    onBack = {},
                    onApplyAppearance = { appliedStyle = it },
                    onImportDictionary = {},
                    onSaveAiTarget = { savedAi = it },
                    onClearAiTarget = { clearedAi = true; savedAi = null },
                    onExportBackup = { _, _ -> },
                    onSelectRestoreFile = {},
                    onConfirmRestore = {},
                    onCancelRestore = {},
                    onSelectTab = { selectedTab = it },
                    backupLibraryStats = BackupLibraryStats(35, 164, 71, 14, 243, 38_000_000L),
                )
            }
        }

        // Approved Settings rows and offline footer.
        composeRule.onNodeWithText("Reading settings").assertIsDisplayed()
        composeRule.onNodeWithText("Literata, size\u00A023, light").assertIsDisplayed()
        composeRule.onNodeWithText("Dictionaries").assertIsDisplayed()
        composeRule.onNodeWithText("English, 172,049 entries, and 1 more").assertIsDisplayed()
        composeRule.onNodeWithText("Ask AI opens").assertIsDisplayed()
        composeRule.onNodeWithText("Not chosen yet").assertIsDisplayed()
        composeRule.onNodeWithText("Backup").assertIsDisplayed()
        composeRule.onNodeWithText("Credits").assertIsDisplayed()
        composeRule.onNodeWithText("Everything stays on this phone.", substring = true).performScrollTo().assertIsDisplayed()

        // Reading settings opens the reading settings dialog and applies changes.
        composeRule.onNodeWithText("Reading settings").performScrollTo().performClick()
        composeRule.onNodeWithText("Apply").assertIsDisplayed().performClick()
        assertEquals(AppearanceStyle(), appliedStyle)

        // Ask AI panel chooses a target.
        composeRule.onNodeWithText("Ask AI opens").performScrollTo().performClick()
        composeRule.onNodeWithText("Device assistant").performClick()
        assertEquals(assistant, savedAi)

        // Dictionaries sub-screen opens and returns.
        composeRule.onNodeWithText("Dictionaries").performScrollTo().performClick()
        composeRule.onNodeWithText("+ Add a dictionary").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Back to Settings").performClick()

        // Backup sub-screen shows live counts and EPUB size and returns.
        composeRule.onNodeWithText("Backup").performScrollTo().performClick()
        composeRule.onNodeWithText("35").assertIsDisplayed()
        composeRule.onNodeWithText("Adds 38 MB").assertIsDisplayed()
        composeRule.onNodeWithText("Bring back a copy").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Back to Settings").performClick()

        // Bottom bar switches tabs directly.
        composeRule.onNodeWithText("Books").performClick()
        assertEquals(AppDestination.LIBRARY, selectedTab)
        assertEquals(false, clearedAi)
    }
}
