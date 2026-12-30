package dev.readonmob.reader.profile

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class ChartLabelJvmTest {
    @Test
    fun aLabelStandsInTheMiddleOverItsBar() = assertEquals(95f, labelLeft(bar = 100f, barWidth = 20f, label = 30f, chart = 300f), 0f)

    @Test
    fun aWideLabelOverTheFirstBarStaysInsideTheChart() = assertEquals(0f, labelLeft(bar = 0f, barWidth = 20f, label = 40f, chart = 300f), 0f)

    @Test
    fun aWideLabelOverTheLastBarEndsWithTheBar() = assertEquals(260f, labelLeft(bar = 280f, barWidth = 20f, label = 40f, chart = 300f), 0f)

    /** Seven days of minutes. The longest day and today, the last one, have a label. */
    private fun week(vararg minutes: Int) = minutes.mapIndexed { i, m ->
        val today = i == minutes.lastIndex
        ChartBar(m * 60_000L, "M", if (m > 0 && (today || i == minutes.indices.maxBy { minutes[it] })) "$m min" else null, today)
    }

    @Test
    fun aLongTodayStandsClearOfTheTotal() = assertEquals(155.dp, weekRoom(week(5, 0, 8, 3, 0, 2, 9), null))

    @Test
    fun aLongYesterdayStandsClearOfTheTotal() = assertEquals(155.dp, weekRoom(week(5, 0, 8, 3, 0, 40, 7), null))

    @Test
    fun theApprovedWeekKeepsItsRoom() = assertEquals(140.dp, weekRoom(week(18, 30, 12, 25, 52, 0, 22), 20 * 60_000L))

    @Test
    fun aTodayAsLongAsAnEarlierDayStandsClearToo() = assertEquals(155.dp, weekRoom(week(5, 0, 30, 3, 0, 2, 30), null))

    @Test
    fun aTodayFarUnderAHighGoalKeepsTheRoom() = assertEquals(140.dp, weekRoom(week(5, 0, 8, 3, 0, 2, 30), 60 * 60_000L))

    @Test
    fun aWeekWithoutReadingKeepsTheRoom() = assertEquals(140.dp, weekRoom(week(0, 0, 0, 0, 0, 0, 0), null))

    @Test
    fun theLastTwoWordsOfASentenceStayTogether() {
        assertEquals("too long for\u00a0her.", lastWordsTogether("too long for her."))
        assertEquals("sanguine", lastWordsTogether("sanguine"))
    }
}
