package dev.readonmob.reader.appearance

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.Bar
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.SideBarWindow
import dev.readonmob.reader.WheelList
import dev.readonmob.reader.backup.SettingsScreen
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.closeAfterReads
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.lookup.DictionaryPackInfo
import dev.readonmob.reader.numberedSentence
import dev.readonmob.reader.readerColorScheme
import dev.readonmob.reader.text.TextAlignment
import dev.readonmob.reader.text.TextParagraph
import dev.readonmob.reader.text.TextReaderState
import dev.readonmob.reader.text.TextReaderViewModel
import dev.readonmob.reader.text.TextSlide
import dev.readonmob.reader.textEpub
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

private const val PAGE = "The wind crossed the harbor before dawn."

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class AppearanceUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun everyChangeShowsOnThePageAndOnlyApplySavesIt() {
        val applied = mutableListOf<AppearanceStyle>()
        show(AppearanceStyle(), onApply = { applied += it })

        choose("Cream")
        choose("Atkinson")
        choose("Open")
        choose("Wide")
        choose("Both")
        choose("Left", last = true)
        composeRule.onNodeWithContentDescription("Increase Size").performScrollTo().performClick()
        composeRule.onNodeWithContentDescription("Decrease Words").performScrollTo().performClick()
        composeRule.onNodeWithText(PAGE).assertIsDisplayed()
        assertEquals(emptyList<AppearanceStyle>(), applied)

        composeRule.onNodeWithText("Apply").performClick()
        assertEquals(
            listOf(
                AppearanceStyle(
                    theme = AppTheme.CREAM, font = ReadingFont.ATKINSON_HYPERLEGIBLE_NEXT, fontSizeSp = 24, lineHeight = ReadingLineHeight.RELAXED,
                    margin = ReadingMargin.WIDE, wordLimit = 45, alignment = TextAlignment.JUSTIFY, leftHanded = true,
                ),
            ),
            applied,
        )
    }

    @Test
    fun theCrossDiscardsAndResetKeepsColorHandAndWords() {
        var closed = 0
        val applied = mutableListOf<AppearanceStyle>()
        val start = AppearanceStyle(
            theme = AppTheme.DARK, font = ReadingFont.ATKINSON_HYPERLEGIBLE_NEXT, fontSizeSp = 30, lineHeight = ReadingLineHeight.COMPACT,
            margin = ReadingMargin.NARROW, wordLimit = 75, alignment = TextAlignment.RIGHT, leftHanded = true,
        )
        show(start, onClose = { closed++ }, onApply = { applied += it })
        choose("Light")
        // Lines has a choice with the same name.
        composeRule.onNode(hasContentDescription("Close") and !isSelectable()).performClick()
        assertEquals(1, closed)
        assertEquals(emptyList<AppearanceStyle>(), applied)

        choose("Dark")
        composeRule.onNodeWithText("Reset reading settings").performScrollTo().performClick()
        composeRule.onNodeWithText("Apply").performClick()
        assertEquals(listOf(AppearanceStyle(theme = AppTheme.DARK, wordLimit = 75, leftHanded = true)), applied)
    }

    @Test
    fun inALowWindowNoRowOfTheListLiesUnderApply() {
        var left by mutableStateOf(false)
        composeRule.setContent { Rows(left, 416, 312) }
        for (hand in listOf(false, true)) {
            composeRule.runOnIdle { left = hand }
            composeRule.waitForIdle()
            val apply = composeRule.onNodeWithText("Apply").fetchSemanticsNode().boundsInRoot
            for (name in listOf("Increase Size", "Decrease Size", "Increase Words", "Decrease Words")) {
                val button = composeRule.onNodeWithContentDescription(name).fetchSemanticsNode().boundsInRoot
                assertFalse("$name lies under Apply, left hand $hand", button.overlaps(apply))
            }
            val choices = composeRule.onAllNodes(isSelectable()).fetchSemanticsNodes()
            assertFalse("A choice lies under Apply, left hand $hand", choices.any { it.boundsInRoot.overlaps(apply) })
        }
        val last = composeRule.onNodeWithText("Open font licenses").performScrollTo()
        last.assertIsDisplayed()
        val shown = last.fetchSemanticsNode()
        assertEquals("The last row is whole", shown.size.height.toFloat(), shown.boundsInRoot.height, 1f)
        assertFalse(shown.boundsInRoot.overlaps(composeRule.onNodeWithText("Apply").fetchSemanticsNode().boundsInRoot))
    }

    @Test
    fun onASidewaysPhoneOnlyTheRowsByApplyGiveWayToIt() {
        var left by mutableStateOf(false)
        composeRule.setContent {
            // The list is the right or left half of a phone on its side, with the phone's buttons at that edge.
            SideBarWindow(if (left) Bar.LEFT else Bar.RIGHT, size = DpSize(416.dp, 312.dp)) {
                val window = Configuration(LocalConfiguration.current).apply { screenHeightDp = 384; fontScale = 1f }
                CompositionLocalProvider(LocalConfiguration provides window) {
                    WheelList(wheelSettings(AppearanceStyle(), {}, {}), "Apply", {}, left, Modifier.fillMaxSize())
                }
            }
        }
        fun choice(name: String) = composeRule.onNode(hasContentDescription(name) and isSelectable()).fetchSemanticsNode().boundsInRoot
        fun apply() = composeRule.onNodeWithText("Apply").fetchSemanticsNode().boundsInRoot
        for (hand in listOf(false, true)) {
            composeRule.runOnIdle { left = hand }
            composeRule.waitForIdle()
            assertEquals("Cream stands beside Dark, left hand $hand", choice("Dark").center.y, choice("Cream").center.y, 1f)
            val plus = composeRule.onNodeWithContentDescription("Increase Size").fetchSemanticsNode().boundsInRoot
            assertFalse("The plus of Size is under Apply, left hand $hand", plus.overlaps(apply()))

            composeRule.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
            composeRule.waitForIdle()
            for (node in composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes()) {
                val bounds = node.boundsInRoot
                if (bounds != apply()) assertFalse("$bounds is under Apply ${apply()}, left hand $hand", bounds.overlaps(apply()))
            }
            composeRule.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -100_000f) }
        }
    }

    @Test
    fun theListOfAnUprightPhoneKeepsItsSides() {
        var density = 1f
        composeRule.setContent { Rows(false, 390, 844) { density = it } }
        composeRule.waitForIdle()
        val list = composeRule.onNodeWithTag("list").fetchSemanticsNode().boundsInRoot
        val plus = composeRule.onNodeWithContentDescription("Increase Size").fetchSemanticsNode().boundsInRoot
        assertEquals(28f, (list.right - plus.right) / density, 1f)
    }

    @Composable
    private fun Rows(left: Boolean, width: Int, height: Int, onDensity: (Float) -> Unit = {}) =
        DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, height.dp))) {
            // ForcedSize keeps the phone's own window height in the configuration, so the test sets it here.
            val window = Configuration(LocalConfiguration.current).apply { screenHeightDp = height; fontScale = 1f }
            onDensity(LocalDensity.current.density)
            CompositionLocalProvider(LocalConfiguration provides window) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    val settings = wheelSettings(AppearanceStyle(), {}, {})
                    WheelList(settings, "Apply", {}, left, Modifier.fillMaxSize().testTag("list"))
                }
            }
        }

    private fun show(style: AppearanceStyle, onClose: () -> Unit = {}, onApply: (AppearanceStyle) -> Unit) = composeRule.setContent {
        // Large text shows the same settings as named rows.
        val large = Configuration(LocalConfiguration.current).apply { fontScale = 1.6f }
        CompositionLocalProvider(LocalConfiguration provides large) {
            MaterialTheme(colorScheme = readerColorScheme(style.theme)) {
                ReadingSettingsScreen(style, SettingsPage(TextSlide(listOf(TextParagraph(PAGE)), 0, 7), null), onClose, onApply)
            }
        }
    }

    private fun choose(name: String, last: Boolean = false) {
        val rows = composeRule.onAllNodes(hasContentDescription(name) and isSelectable())
        (if (last) rows.onLast() else rows.onFirst()).performScrollTo().performClick()
    }

    @Test
    fun settingsScreenExposesThreeColorModesReadingStyleAndFontNotices() {
        var appliedStyle: AppearanceStyle? = null

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                SettingsScreen(
                    dictionaryPacks = listOf(DictionaryPackInfo("en", "English", 120, builtIn = true)),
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
                    appearance = AppearanceStyle(),
                    onApplyAppearance = { appliedStyle = it },
                )
            }
        }

        // The whole wheel is in ThumbWheelTest. Here Apply must reach the settings.
        composeRule.onNodeWithText("Reading settings").performClick()
        composeRule.onNodeWithText("Apply").assertIsDisplayed().performClick()
        assertEquals(AppearanceStyle(), appliedStyle)

        composeRule.onNodeWithText("Credits").performScrollTo().performClick()
        composeRule.onNodeWithText("Open font licenses", substring = true).performClick()
        composeRule.onNodeWithText("Font licenses").assertIsDisplayed()
        composeRule.onNodeWithText("Literata OFL").performClick()
        composeRule.onNodeWithText("Close").performClick()
    }

    @Test
    fun applyingNonLengthStylePreservesExactPositionTimingAndSyncsLegacyDark() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val application = context.applicationContext as Application
        val testId = "appearance-vm-${UUID.randomUUID()}"
        val dir = File(context.cacheDir, testId).apply { check(mkdirs()) }
        val db = ReaderDatabase.open(context, "$testId.db")
        val dao = db.readerDao()
        val importer = EpubImporter(context, dao, File(dir, "library"))
        val prefs = context.getSharedPreferences(testId, Context.MODE_PRIVATE)
        var now = 10_000L

        try {
            val body = (1..10).joinToString(" ") { numberedSentence("anchor$it", 10) }
            val epub = textEpub(dir, "style.epub", "Style Novel", listOf("Chapter 1" to "<p>$body</p>"))
            importer.importBook(Uri.fromFile(epub)) {}
            val book = dao.observeBooks().first().single()

            val vm = TextReaderViewModel.createForTest(
                application = application,
                savedState = SavedStateHandle(),
                dao = dao,
                indexDirectoryFor = importer::indexDirectory,
                preferences = prefs,
                clock = { now },
            )
            vm.open(book.id)
            val initial = withTimeout(5_000) { vm.state.first { it is TextReaderState.Ready } as TextReaderState.Ready }
            val runId = dao.readingRuns(book.id).single().id

            // Accumulate 4s on slide 0 (50 words -> threshold ~6.875s), then open settings (timer paused).
            now += 4_000L
            vm.pauseTimer()
            now += 20_000L // Time spent inside settings sheet must not accrue.

            val styled = initial.settings.toAppearanceStyle()
                .withTheme(AppTheme.CREAM)
                .withFont(ReadingFont.LITERATA)
                .withFontSize(26)
                .withLineHeight(ReadingLineHeight.RELAXED)
                .withMargin(ReadingMargin.WIDE)
                .toReaderSettings()
            vm.applySettings(styled)
            val afterApply = withTimeout(5_000) {
                vm.state.first { it is TextReaderState.Ready && it.settings == styled } as TextReaderState.Ready
            }
            vm.resumeTimer()

            assertEquals(initial.chapterIndex, afterApply.chapterIndex)
            assertEquals(initial.current.startWord, afterApply.current.startWord)
            assertEquals(initial.current.endWordExclusive, afterApply.current.endWordExclusive)
            assertEquals(0, dao.creditedWordCount(runId))
            assertFalse(prefs.getBoolean(ReaderApplication.KEY_DARK_THEME, true))

            // Spend 3.5s more (total 7.5s >= ~6.875s threshold) and advance: proves prior 4s timing was preserved!
            now += 3_500L
            vm.next()
            withTimeout(5_000) {
                vm.state.first { it is TextReaderState.Ready && it.current.startWord != initial.current.startWord }
            }
            assertEquals(50, dao.creditedWordCount(runId))
        } finally {
            db.closeAfterReads()
            application.deleteDatabase("$testId.db")
            application.deleteSharedPreferences(testId)
            dir.deleteRecursively()
        }
    }
}
