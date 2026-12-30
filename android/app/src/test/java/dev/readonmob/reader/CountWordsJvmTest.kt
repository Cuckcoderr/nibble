package dev.readonmob.reader

import dev.readonmob.reader.backup.backupRestored
import dev.readonmob.reader.backup.backupSaved
import dev.readonmob.reader.data.GoalTypeIds.ANNUAL_BOOKS
import dev.readonmob.reader.data.GoalTypeIds.DAILY_TIME
import dev.readonmob.reader.data.GoalTypeIds.WEEKLY_DAYS
import dev.readonmob.reader.lookup.entriesText
import dev.readonmob.reader.profile.GoalDays
import dev.readonmob.reader.profile.goalDaysLine
import dev.readonmob.reader.profile.pastNumbers
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Texts with a number say one thing for one and another for none or many. */
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CountWordsJvmTest {
    private val resources get() = RuntimeEnvironment.getApplication().resources

    private fun checkCounts() {
        assertEquals("Backup saved (1 book, 1 EPUB).", backupSaved(resources, 1, 1))
        assertEquals("Backup saved (0 books, 0 EPUBs).", backupSaved(resources, 0, 0))
        assertEquals("Backup saved (11 books, 10 EPUBs).", backupSaved(resources, 11, 10))
        assertEquals("Restored 1 book (1 EPUB, 1 note).", backupRestored(resources, 1, 1, 1))
        assertEquals("Restored 0 books (0 EPUBs, 0 notes).", backupRestored(resources, 0, 0, 0))
        assertEquals("Restored 21 books (21 EPUBs, 4000 notes).", backupRestored(resources, 21, 21, 4000))

        assertEquals("1 of 1 minute", pastNumbers(resources, DAILY_TIME, 60_000, 1))
        assertEquals("0 of 20 minutes", pastNumbers(resources, DAILY_TIME, 0, 20))
        assertEquals("1 of 1 day", pastNumbers(resources, WEEKLY_DAYS, 1, 1))
        assertEquals("1 of 5 days", pastNumbers(resources, WEEKLY_DAYS, 1, 5))
        assertEquals("0 of 1 book", pastNumbers(resources, ANNUAL_BOOKS, 0, 1))
        assertEquals("1 of 5 books", pastNumbers(resources, ANNUAL_BOOKS, 1, 5))

        assertEquals("You met your 20 min goal on 1 of 1 day.", goalDaysLine(resources, GoalDays(20, 1, 1, false)))
        assertEquals("You met your 20 min goal on 0 of 3 days.", goalDaysLine(resources, GoalDays(20, 0, 3, false)))
        assertEquals("You met your daily goal on 1 of 4 days.", goalDaysLine(resources, GoalDays(30, 1, 4, true)))
    }

    private fun checkEntries() {
        val locale = resources.configuration.locales[0]
        for ((count, words) in listOf(1 to "1 entry", 0 to "0 entries", 172_049 to String.format(locale, "%,d entries", 172_049))) {
            val entries = entriesText(resources, count)
            assertEquals(words, entries)
            fun text(id: Int, vararg args: Any) = resources.getString(id, *args)
            assertEquals("Built in, $words", text(R.string.settings_dict_builtin, entries))
            assertEquals("Added by you, $words", text(R.string.settings_dict_entries, entries))
            assertEquals("Installed German dictionary ($words).", text(R.string.settings_dict_imported, "German", entries))
            assertEquals("Repaired German ($words).", text(R.string.settings_dict_repaired, "German", entries))
            assertEquals("German, $words", text(R.string.settings_row_dictionaries_single, "German", entries))
            assertEquals("German, $words, and 2 more", text(R.string.settings_row_dictionaries_multi, "German", entries, 2))
        }
        assertEquals("The settings row writes the number its own way", "172049 entries", entriesText(resources, 172_049, "172049"))
    }

    @Test
    fun oneIsWrittenInTheSingular() = checkCounts()

    @Test
    fun oneEntryIsWrittenInTheSingular() = checkEntries()

    @Test
    @Config(qualifiers = "fr-rFR")
    fun aFrenchPhoneReadsTheSameEntryWords() = checkEntries()

    /** In French 0 counts as one and in Russian 21 does. The app's words are English, so they must not change. */
    @Test
    @Config(qualifiers = "fr-rFR")
    fun aFrenchPhoneReadsTheSameWords() = checkCounts()
}
