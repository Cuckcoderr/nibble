package dev.readonmob.reader.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalResources
import android.content.res.Resources
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.CoverLook
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.LocalCoverLooks
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.StandingBook
import dev.readonmob.reader.library.timeLeft
import java.io.File
import java.time.format.TextStyle

private val WEEK_TALLEST = 124.dp
private val WEEK_ABOVE = 140.dp
private val WEEK_ABOVE_CLEAR = 155.dp

/** The total stands on the right of the heading, so a high label over one of the last two days needs more room under it. */
internal fun weekRoom(bars: List<ChartBar>, goal: Long?): Dp {
    val most = maxOf(bars.maxOf { it.value }, goal ?: 0).coerceAtLeast(1)
    val clear = WEEK_TALLEST - (WEEK_ABOVE_CLEAR - WEEK_ABOVE)
    val near = bars.drop(5).any { it.label != null && WEEK_TALLEST * (it.value.toFloat() / most) > clear }
    return if (near) WEEK_ABOVE_CLEAR else WEEK_ABOVE
}

@Composable
internal fun WeekPart(week: LastWeek, words: ProfileWords, today: Long) {
    val best = week.days.indices.maxBy { week.days[it].millis }
    val bars = remember(week, words) {
        week.days.mapIndexed { i, day ->
            val now = day.day == today
            ChartBar(day.millis, words.weekdayOf(day.day), if (day.millis > 0 && (i == best || now)) words.minutes(day.millis) else null, now)
        }
    }
    val spoken = remember(week, words) { week.days.joinToString { "${words.weekdayOf(it.day, full = true)} ${words.minutes(it.millis)}" } }
    val change = week.millis - week.before
    val resources = LocalResources.current
    val lines = listOfNotNull(
        when {
            week.before == 0L -> null
            change >= ActivityFacts.MINUTE -> stringResource(R.string.activity_week_more, words.time(change))
            else -> stringResource(R.string.activity_week_before, words.time(week.before))
        },
        week.goal?.takeIf { it.met > 0 }?.let { goalDaysLine(resources, it) },
    )
    val goal = week.goal?.let { it.minutes * ActivityFacts.MINUTE }
    Column {
        ProfileHeading(stringResource(R.string.activity_last_week), fact = week.millis.takeIf { it > 0 }?.let(words::time))
        val above = if (LocalDensity.current.fontScale >= 1.3f) WEEK_ABOVE_CLEAR else weekRoom(bars, goal)
        BarChart(bars, tallest = WEEK_TALLEST, above = above, spoken = spoken, goal = goal)
        if (lines.isNotEmpty()) QuietLines(lines, Modifier.padding(top = 4.dp))
    }
}

@Composable
internal fun DatesPart(dates: List<FinishDate>, ratios: Map<String, Float>, words: ProfileWords, today: Long, coverFile: (String) -> File) {
    Column {
        ProfileHeading(stringResource(R.string.activity_finish), Modifier.padding(bottom = 18.dp))
        dates.forEach { date ->
            val book = date.reading
            Row(Modifier.fillMaxWidth().heightIn(min = 75.dp).semantics(mergeDescendants = true) {}.padding(bottom = 20.dp)) {
                Box(Modifier.width(76.dp)) { SmallBook(book.bookId, book.title, book.author, book.words, 75f, ratios[book.bookId], coverFile) }
                NameAndFact(
                    Modifier.padding(top = 9.dp),
                    name = book.title,
                    fact = words.finish(date.day, today).replace(' ', '\u00a0'),
                    under = timeLeft(date.minutesLeft),
                )
            }
        }
        // The line fits the drawn width by less than 1 dp, so rounding must not break it.
        Text(
            stringResource(R.string.activity_finish_note), Modifier.padding(top = 2.dp), MaterialTheme.colorScheme.fact,
            style = ReaderType.ui(16.sp, 23.sp).copy(letterSpacing = (-0.04).sp).fullLines(),
        )
    }
}

/** A name with a short fact at the right edge. In large text the fact takes the line under the name. */
@Composable
private fun NameAndFact(modifier: Modifier, name: String, fact: String, under: String) {
    val stacked = LocalDensity.current.fontScale > 1.25f
    val quiet = MaterialTheme.colorScheme.fact
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Strong(name)
            if (stacked) Text(fact, color = quiet, style = ReaderType.ui(16.sp, 23.sp).fullLines())
            Text(under, color = quiet, style = ReaderType.ui(16.sp, 23.sp).fullLines())
        }
        if (!stacked) Strong(fact)
    }
}

/** A standing book [height] dp high at an ordinary shape. */
@Composable
internal fun SmallBook(
    bookId: String, title: String, author: String?, bookWords: Int, height: Float, ratio: Float?, coverFile: (String) -> File,
) {
    val fit = remember(bookWords, height, ratio) { Hardcover.standing(height / Hardcover.ORDINARY_RATIO, bookWords, ratio ?: Hardcover.ORDINARY_RATIO) }
    val file = remember(bookId) { coverFile(bookId) }
    StandingBook(file, bookId, title, author, LocalCoverLooks.current[bookId] ?: CoverLook(bookWords, 1f), fit)
}

@Composable
internal fun MonthsPart(months: MonthTimes, words: ProfileWords) {
    val bars = remember(months, words) {
        months.millis.mapIndexed { i, millis ->
            val now = i == months.now
            ChartBar(millis, words.month(i, TextStyle.NARROW_STANDALONE), if (millis > 0 && (now || i == months.highest)) words.hours(millis) else null, now)
        }
    }
    val spoken = remember(months, words) {
        months.millis.withIndex().filter { it.value > 0 }.joinToString { "${words.month(it.index, TextStyle.FULL_STANDALONE)} ${words.time(it.value)}" }
    }
    val change = months.soFar - months.before
    Column {
        ProfileHeading(stringResource(R.string.activity_months))
        if (months.beforeDay != null && months.before > 0) {
            val line = if (change >= ActivityFacts.MINUTE) stringResource(R.string.activity_month_more, words.time(change))
            else stringResource(R.string.activity_month_before, words.time(months.before))
            QuietLines(listOf(line), Modifier.padding(top = 2.dp))
        }
        BarChart(bars, tallest = 124.dp, above = 155.dp, spoken = spoken)
    }
}

@Composable
internal fun WeekdaysPart(week: WeekdayTimes, words: ProfileWords) {
    val bars = remember(week, words) {
        week.averages.mapIndexed { i, millis -> ChartBar(millis, words.weekday(i), if (i == week.most || i == week.least) words.averageMinutes(millis) else null) }
    }
    val spoken = remember(week, words) { week.averages.withIndex().joinToString { "${words.weekday(it.index, full = true)} ${words.averageMinutes(it.value)}" } }
    Column {
        ProfileHeading(stringResource(R.string.activity_weekdays))
        if (week.most != null && week.least != null) {
            val names = stringArrayResource(R.array.weekdays_plural)
            QuietLines(listOf(stringResource(R.string.activity_weekdays_line, names[week.most], names[week.least])), Modifier.padding(top = 2.dp))
        }
        BarChart(bars, tallest = 84.dp, above = 115.dp, spoken = spoken)
    }
}

/** A finished book, its bar and its time. [showStart] names the month of a reading that began in an earlier year. */
@Composable
internal fun BookTimeRow(book: BookTime, longest: Long, ratio: Float?, words: ProfileWords, showStart: Boolean, coverFile: (String) -> File) {
    val from = book.startedEarlier?.takeIf { showStart }?.let { stringResource(R.string.activity_from, words.month(it)) }
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(bottom = 14.dp).heightIn(min = 60.dp)) {
        Box(Modifier.width(60.dp).height(60.dp)) { SmallBook(book.bookId, book.title, book.author, book.words, 60f, ratio, coverFile) }
        Column(Modifier.weight(1f).padding(top = 2.dp)) {
            Text(
                book.title, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = ReaderType.title(16.sp, 23.sp).fullLines(),
            )
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                // The picture gives the longest bar 180 of 274, and the shortest is about 4 dp.
                val blue = MaterialTheme.colorScheme.primary
                Canvas(Modifier.fillMaxWidth((180f / 274f * book.millis / longest).coerceAtLeast(0.015f)).height(14.dp)) {
                    roundEnd(blue, Offset.Zero, size, square = 0f, round = 4.dp.toPx())
                }
                Text(words.hours(book.millis), Modifier.padding(start = 9.dp), MaterialTheme.colorScheme.onSurface, style = ReaderType.ui(15.sp, 18.sp))
            }
            if (from != null) ProfileMessage(from)
        }
    }
}


@Composable
internal fun RecordsPart(records: Records, words: ProfileWords, thisYear: Int) {
    Column {
        ProfileHeading(stringResource(R.string.activity_records), Modifier.padding(bottom = 6.dp))
        if (records.runNow > 0) ProfileRow(stringResource(R.string.activity_run_now), words.number(records.runNow.toLong()), least = 44)
        records.longestRun?.let { ProfileRow(stringResource(R.string.activity_longest_run), words.number(it.toLong()), least = 44) }
        records.longestDay?.let {
            val value = stringResource(R.string.activity_day, words.time(it.millis), words.shortDay(it.day, thisYear))
            ProfileRow(stringResource(R.string.activity_longest_day), value, least = 44)
        }
        if (records.authors > 0) ProfileRow(stringResource(R.string.activity_authors), words.number(records.authors.toLong()), least = 44)
        records.wordsRead?.let { ProfileRow(stringResource(R.string.activity_words), words.many(it), least = 44) }
        records.speed?.let { ProfileRow(stringResource(R.string.activity_speed), stringResource(R.string.activity_words_a_minute, it), least = 44) }
    }
}

/** A name on the left and what it holds on the right. The value goes under the name when both do not fit. */
@Composable
internal fun ProfileRow(
    name: String, value: String?, modifier: Modifier = Modifier, light: Boolean = false, least: Int = 48, open: Boolean? = null, onClick: (() -> Unit)? = null,
) {
    val said = open?.let { stringResource(if (it) R.string.book_page_open else R.string.book_page_closed) }
    FlowRow(
        modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .semantics(mergeDescendants = true) { if (said != null) stateDescription = said }
            .heightIn(min = least.dp).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center,
    ) {
        val weight = if (light) FontWeight.Normal else FontWeight.Medium
        Text(name, Modifier.padding(end = if (value != null) 12.dp else 0.dp), MaterialTheme.colorScheme.onSurface, style = ReaderType.ui(17.sp, 24.sp, weight))
        if (value != null) Text(value, color = MaterialTheme.colorScheme.fact, textAlign = TextAlign.End, style = ReaderType.ui(17.sp, 24.sp))
    }
}

/** A changed goal comes from two days or more, so only the other line can have one day. */
internal fun goalDaysLine(resources: Resources, goal: GoalDays): String = when {
    goal.changed -> resources.getString(R.string.activity_goal_days_changed, goal.met, goal.of)
    goal.of == 1 -> resources.getString(R.string.activity_goal_days_one, goal.minutes, goal.met)
    else -> resources.getString(R.string.activity_goal_days, goal.minutes, goal.met, goal.of)
}
