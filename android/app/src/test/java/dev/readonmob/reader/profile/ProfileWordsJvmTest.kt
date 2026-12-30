package dev.readonmob.reader.profile

import dev.readonmob.reader.AndroidHostTest
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProfileWordsJvmTest {
    private val resources get() = RuntimeEnvironment.getApplication().resources

    @Test
    fun datesAreDayFirstAndEnglishWhileNumbersKeepThePhoneLocale() {
        val dec22 = LocalDate.of(2026, 12, 22).toEpochDay()
        val dec22Prev = LocalDate.of(2025, 12, 22).toEpochDay()
        val sep5 = LocalDate.of(2026, 9, 5).toEpochDay()
        val friday = LocalDate.of(2026, 12, 25).toEpochDay()
        for (locale in listOf(Locale.US, Locale.GERMANY)) {
            val words = ProfileWords(resources, locale)
            assertEquals(locale.toString(), "22 December", words.day(dec22, 2026))
            assertEquals(locale.toString(), "22 December 2025", words.day(dec22Prev, 2026))
            assertEquals(locale.toString(), "22 Dec", words.shortDay(dec22, 2026))
            assertEquals(locale.toString(), "5 Sep", words.shortDay(sep5, 2026))
            assertEquals(locale.toString(), "December 2025", words.month(dec22Prev))
            assertEquals(locale.toString(), "Friday", words.weekday(4, full = true))
            assertEquals(locale.toString(), "Friday 25", words.weekdayAndDay(friday))
            assertEquals(locale.toString(), "Sep", words.month(8, TextStyle.SHORT_STANDALONE))
        }
        assertEquals("1.234", ProfileWords(resources, Locale.GERMANY).number(1_234L))
    }

    @Test
    fun everyShortEnglishMonthHasThreeLetters() {
        for (locale in listOf(Locale.UK, Locale.US, Locale.forLanguageTag("en-IN"))) {
            assertEquals(List(12) { 3 }, (0..11).map { monthName(it, TextStyle.SHORT_STANDALONE, locale).length })
        }
        assertEquals("Sep", monthName(8, TextStyle.SHORT_STANDALONE, Locale.UK))
        assertEquals("September", monthName(8, TextStyle.FULL_STANDALONE, Locale.UK))
    }

    @Test
    fun anAverageIsRoundedToTheNearestMinute() {
        assertEquals(listOf(18 * 60_000L, 17 * 60_000L, 30 * 60_000L), listOf(1_051_800L, 1_049_999L, 1_786_800L).map(::nearestMinute))
        assertEquals("Under a minute keeps its own words", listOf(0L, 59_999L), listOf(0L, 59_999L).map(::nearestMinute))
    }

    /** As drawn in the approved Activity picture, where 1 November 2026 is a Sunday. */
    @Test
    fun aMonthThatBeginsOnAFridayOrLaterIsNamedOverItsFirstWholeWeek() {
        fun day(text: String) = LocalDate.parse(text).toEpochDay()
        val grid = HeatGrid(2026, day("2026-12-22"))
        val named = (0 until grid.weeks).mapNotNull { week -> grid.monthNamed(week)?.let { it to week } }.toMap()
        fun weekOf(text: String) = ((day(text) - day("2025-12-29")) / 7).toInt()
        assertEquals((0..11).toList(), named.keys.sorted())
        assertEquals("Sunday", weekOf("2026-11-02"), named[10])
        assertEquals("Friday", weekOf("2026-05-04"), named[4])
        assertEquals("Tuesday", weekOf("2026-12-01"), named[11])
        assertEquals("Thursday", weekOf("2026-10-01"), named[9])
    }

    @Test
    fun onlyTheShortNameInADateChanges() {
        assertEquals("14 Sep 2025", "14 Sept 2025".withShortSeptember(Locale.UK))
        assertEquals("14 September", "14 September".withShortSeptember(Locale.UK))
        assertEquals("14. Sept. 2025", "14. Sept. 2025".withShortSeptember(Locale.GERMANY))
    }
}
