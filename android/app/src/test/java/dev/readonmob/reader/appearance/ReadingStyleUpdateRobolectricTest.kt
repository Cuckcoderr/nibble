package dev.readonmob.reader.appearance

import android.content.Context
import dev.readonmob.reader.AndroidHostTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
class ReadingStyleUpdateRobolectricTest {
    private fun preferences(name: String) =
        RuntimeEnvironment.getApplication().getSharedPreferences(name, Context.MODE_PRIVATE).also { it.edit().clear().commit() }

    @Test
    fun aReaderWithALibraryKeepsTheOldStyleAndANewReaderGetsTheNewOne() {
        val current = preferences("update-current")
        ReadingStyleUpdate.applyOnce(current) { true }
        assertEquals(ReadingFont.SYSTEM_SERIF, AppearancePreferences.read(current).font)
        assertEquals(20, AppearancePreferences.read(current).fontSizeSp)

        val new = preferences("update-new")
        ReadingStyleUpdate.applyOnce(new) { false }
        assertEquals(AppearanceStyle(), AppearancePreferences.read(new))
    }

    @Test
    fun theCheckRunsOnceEvenWhenTheNewReaderLaterHasALibrary() {
        val preferences = preferences("update-once")
        ReadingStyleUpdate.applyOnce(preferences) { false }
        var checked = false
        ReadingStyleUpdate.applyOnce(preferences) { checked = true; true }
        assertFalse(checked)
        assertEquals(AppearanceStyle(), AppearancePreferences.read(preferences))
    }

    @Test
    fun everyOtherSavedValueSurvivesAndTheMarkerStaysOutOfBackups() {
        val preferences = preferences("update-rest")
        preferences.edit().putString("theme", "midnight").putBoolean("dark", true).putString("quoteFrame", "pack.frame")
            .putBoolean("library_grid_view", false).commit()
        val before = preferences.all.toMap()
        ReadingStyleUpdate.applyOnce(preferences) { true }
        for ((key, value) in before) assertEquals(key, value, preferences.all[key])
        assertEquals(AppTheme.DARK, AppearancePreferences.read(preferences).theme)
        assertTrue(AppearancePreferences.exportToJson(preferences).keys().asSequence().toSet() == AppearanceKeys.ALL)
    }
}
