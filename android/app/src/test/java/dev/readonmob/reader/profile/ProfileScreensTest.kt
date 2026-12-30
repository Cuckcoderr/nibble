package dev.readonmob.reader.profile

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.data.FinishedRunRow
import dev.readonmob.reader.data.GoalRevisionEntity
import dev.readonmob.reader.data.GoalTypeIds
import dev.readonmob.reader.data.ReadingActivityDayEntity
import dev.readonmob.reader.readerColorScheme
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class ProfileScreensTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val today = LocalDate.of(2026, 12, 22).toEpochDay()
    private val days = (0L..20L).map { ReadingActivityDayEntity(today - it, 22 * 60_000L, 5_000) }.reversed()
    private val finish = FinishedRunRow("run", "book", (today - 9) * DAY, today * DAY, 90 * 60_000L, "Emma", "Jane Austen", 160_000)

    private fun progress(days: List<ReadingActivityDayEntity> = this.days, goals: List<GoalRevisionEntity> = emptyList()) = Progress(
        today, ZoneOffset.UTC, days, ReadingRecords.classifyFinishes(if (days.isEmpty()) emptyList() else listOf(finish)),
        goals, emptyList(), today * DAY + 1,
    )

    private fun page(data: Progress): ActivityPage {
        val facts = ActivityFacts.year(2026, ActivityRecords(data.today, data.zone, data.days, data.finishes, data.goals, 1, 230.0))
        return ActivityPage(facts, ActivityFacts.years(data.days, data.today), emptyList(), emptyMap())
    }

    private fun goal(type: String, target: Int, start: Long) = GoalRevisionEntity(type, type, type, target, start, zoneId = "UTC", createdAtMillis = 0)

    @Test
    fun activitySaysTheYearTheDayAndTheBookAndOpensTheListByMonth() {
        val data = progress()
        var settings = false
        val pages = ProfilePages()
        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                ProfileScreen(ProfileUiState(progress = data), pages, PaddingValues(), page(data),
                    ActivityActions({}, {}, { File("/nonexistent") }, { emptyMap() }), { settings = true }, {}, { list ->
                        val books = KeptBookActions({ File("/nonexistent") }, {}, {})
                        KeptTab(KeptPage(null, emptyList(), emptyMap(), emptyMap()), SavedWords(), ProfileUiState(progress = data), list, KeptActions(books, { emptyMap() }, { _, _ -> }, {}, pages::open))
                    }) { _, _ -> }
            }
        }
        composeRule.onNodeWithText("7 h 42 min").assertIsDisplayed()
        composeRule.onNodeWithText("Today, 22 min").assertIsDisplayed().performClick()
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("December 2026"))
        composeRule.onNodeWithText("December 2026").performClick()
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Records and totals"))
        composeRule.onNodeWithText("Records and totals").assertIsDisplayed()
        composeRule.onNodeWithText("Settings").performClick()
        assertTrue(settings)
        composeRule.onNodeWithText("Kept").performClick()
        composeRule.onNodeWithText("Goals").performClick()
        composeRule.runOnIdle { assertEquals(ProfilePages.GOALS, pages.top) }
    }

    private fun header(width: Int, text: Float) = composeRule.setContent {
        DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, 780.dp))) {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(text)) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    ProfileScreen(ProfileUiState(), ProfilePages(), PaddingValues(), null,
                        ActivityActions({}, {}, { File("/nonexistent") }, { emptyMap() }), {}, {}, {}) { _, _ -> }
                }
            }
        }
    }

    private fun assertSettingsClearOfTheTabs() {
        val settings = composeRule.onNodeWithText("Settings").getUnclippedBoundsInRoot()
        for (name in listOf("Activity", "Kept")) {
            val tab = composeRule.onNodeWithText(name).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("$name $tab, Settings $settings", settings.top >= tab.bottom || settings.left >= tab.right)
        }
    }

    @Test
    fun settingsDoesNotSqueezeTheTabsOnANarrowPhone() {
        header(320, 1.5f)
        assertSettingsClearOfTheTabs()
    }

    /** Up to Android 13 the text grows evenly with its setting, so the tabs are wider there than on a newer phone. */
    @Test
    fun bothTabsAreWholeWithTheLargestTextOnANarrowOlderPhone() {
        composeRule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(320.dp, 780.dp))) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                        ProfileScreen(ProfileUiState(), ProfilePages(), PaddingValues(), null,
                            ActivityActions({}, {}, { File("/nonexistent") }, { emptyMap() }), {}, {}, {}) { _, _ -> }
                    }
                }
            }
        }
        for (name in listOf("Activity", "Kept")) {
            val tab = composeRule.onNodeWithText(name).getUnclippedBoundsInRoot()
            assertTrue("$name $tab", tab.left >= 0.dp && tab.right <= 320.dp)
        }
        assertSettingsClearOfTheTabs()
    }

    @Test
    fun atNormalTextSettingsStaysBesideTheTabs() {
        header(390, 1f)
        assertSettingsClearOfTheTabs()
        assertTrue("The row stands at the bottom", composeRule.onNodeWithText("Settings").getUnclippedBoundsInRoot().bottom > 760.dp)
        val settings = composeRule.onNodeWithText("Settings").getUnclippedBoundsInRoot()
        val tab = composeRule.onNodeWithText("Kept").getUnclippedBoundsInRoot()
        assertEquals(((tab.top + tab.bottom) / 2).value, ((settings.top + settings.bottom) / 2).value, 1f)
    }

    private fun day(width: Int, text: Float) {
        val data = progress()
        composeRule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, 780.dp))) {
                DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(text)) {
                    MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                        ProfileScreen(ProfileUiState(progress = data), ProfilePages(), PaddingValues(), page(data),
                            ActivityActions({}, {}, { File("/nonexistent") }, { emptyMap() }), {}, {}, {}) { _, _ -> }
                    }
                }
            }
        }
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Today, 22 min"))
    }

    @Test
    fun atLargerTextTheLegendHasItsOwnLine() {
        day(360, 1.5f)
        val day = composeRule.onNodeWithText("Today, 22 min").getUnclippedBoundsInRoot()
        val legend = composeRule.onNodeWithText("Less").getUnclippedBoundsInRoot()
        assertTrue(legend.top >= day.bottom)
        composeRule.onNodeWithText("More").assertExists()
    }

    @Test
    fun atNormalTextTheLegendStandsBesideTheDay() {
        day(390, 1f)
        val line = composeRule.onNodeWithText("Today, 22 min").getUnclippedBoundsInRoot()
        val legend = composeRule.onNodeWithText("Less").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("$line, $legend", legend.left >= line.right)
    }

    private fun total(width: Int, millis: Long) {
        val data = progress(listOf(ReadingActivityDayEntity(today, millis, 10)))
        composeRule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, 780.dp))) {
                DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(1f)) {
                    MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                        ProfileScreen(ProfileUiState(progress = data), ProfilePages(), PaddingValues(), page(data),
                            ActivityActions({}, {}, { File("/nonexistent") }, { emptyMap() }), {}, {}, {}) { _, _ -> }
                    }
                }
            }
        }
    }

    /** The total comes first, so a later row with the same words does not matter. */
    private fun assertLineUnderTheTotalAndSwitchBesideIt(total: String) {
        val number = composeRule.onAllNodesWithText(total)[0].getUnclippedBoundsInRoot()
        val line = composeRule.onNodeWithText("read in 2026").getUnclippedBoundsInRoot()
        val arrow = composeRule.onNodeWithContentDescription("Year before").getUnclippedBoundsInRoot()
        assertEquals(number.bottom.value, line.top.value, 1f)
        assertTrue("$arrow beside $number", arrow.left >= number.right && (arrow.top + arrow.bottom) / 2 < (number.top + number.bottom) / 2 + 1.dp)
    }

    @Test
    fun aWideTotalWrapsBesideTheYearSwitch() {
        total(360, 30_000)
        assertLineUnderTheTotalAndSwitchBesideIt("under a minute")
    }

    @Test
    fun aShortTotalStandsInOneRowWithTheYearSwitch() {
        total(390, 125 * 60_000L)
        assertLineUnderTheTotalAndSwitchBesideIt("2 h 5 min")
    }

    @Test
    fun anEmptyProfileOffersBooks() {
        val data = progress(emptyList())
        var books = false
        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                ProfileScreen(ProfileUiState(progress = data), ProfilePages(), PaddingValues(), page(data),
                    ActivityActions({}, { books = true }, { File("/nonexistent") }, { emptyMap() }), {}, {}, {}) { _, _ -> }
            }
        }
        composeRule.onNodeWithText("No reading yet").assertIsDisplayed()
        composeRule.onNodeWithText("Open Books").performClick()
        assertTrue(books)
    }

    @Test
    fun goalsKeepTheirNumberUntilSaveAndSaveOnlyWhatChanged() {
        val data = progress(goals = listOf(goal(GoalTypeIds.DAILY_TIME, 20, today - 30), goal(GoalTypeIds.WEEKLY_DAYS, 1, today - 30)))
        var saved by mutableStateOf<List<GoalChange>?>(null)
        var closed by mutableStateOf(false)
        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                GoalsPage(data, { closed = true }, { saved = it; true }, { File("/nonexistent") }, { emptyMap() })
            }
        }
        composeRule.onNodeWithText("Save").assertIsEnabled().performClick()
        composeRule.runOnIdle { assertEquals("Save without a change only closes the page", true to null, closed to saved) }
        composeRule.onNodeWithContentDescription("Raise to 25 minutes a day").performClick()
        composeRule.onNodeWithText("25 minutes a day").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Lower to No weekly goal").performClick()
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("This goal stops when you save. Your reading history stays."))
        composeRule.onNodeWithText("This goal stops when you save. Your reading history stays.").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(null, saved) }
        composeRule.onNodeWithText("Save").assertIsEnabled().performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(GoalTypeIds.DAILY_TIME to 25, GoalTypeIds.WEEKLY_DAYS to null), saved?.map { it.type to it.target })
        }
    }

    @Test
    fun aChangedGoalStaysThroughRotationAndSaveStandsAtTheLeftHand() {
        val data = progress(goals = listOf(goal(GoalTypeIds.DAILY_TIME, 20, today - 30)))
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                CompositionLocalProvider(LocalLeftHanded provides true) { GoalsPage(data, {}, { true }, { File("/nonexistent") }, { emptyMap() }) }
            }
        }
        composeRule.onNodeWithContentDescription("Raise to 25 minutes a day").performClick()
        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("25 minutes a day").assertIsDisplayed()
        val save = composeRule.onNodeWithText("Save").assertIsEnabled().getUnclippedBoundsInRoot()
        assertEquals(20f, save.left.value, 0.5f)
    }

    private companion object {
        const val DAY = 86_400_000L
    }
}
