package dev.readonmob.reader.profile

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.WordButton
import java.io.File
import java.time.LocalDate
import dev.readonmob.reader.notes.journalListFade
import kotlinx.coroutines.launch

/** Text and bars stop here on a wide screen, so a line stays easy to read. */
internal val READABLE = 560.dp

internal class ActivityActions(
    val onYear: (Int) -> Unit,
    val onOpenBooks: () -> Unit,
    val coverFile: (String) -> File,
    val ratios: suspend (List<String>) -> Map<String, Float>,
)

/** What the reader opened on Activity. It stays through rotation. */
internal class ActivityChoices(day: Long?, list: Boolean, month: Int?, allBooks: Boolean) {
    var day by mutableStateOf(day)
    var list by mutableStateOf(list)
    var month by mutableStateOf(month)
    var allBooks by mutableStateOf(allBooks)

    companion object {
        val Saver = androidx.compose.runtime.saveable.listSaver<ActivityChoices, Any?>(
            { listOf(it.day, it.list, it.month, it.allBooks) },
            { ActivityChoices(it[0] as Long?, it[1] as Boolean, it[2] as Int?, it[3] as Boolean) },
        )
    }
}

/** The approved picture's order. A part with too little behind it is not there. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ActivityTab(page: ActivityPage, today: Long, state: LazyListState, actions: ActivityActions) {
    val words = rememberProfileWords()
    val facts = page.facts
    val choices = rememberSaveable(facts.year, saver = ActivityChoices.Saver) { ActivityChoices(null, false, null, false) }
    val thisYear = remember(today) { LocalDate.ofEpochDay(today).year }
    // A square is too small at this size, so the list by month takes its place.
    val listOnly = LocalDensity.current.fontScale >= LARGE_TEXT
    var ratios by remember(page) { mutableStateOf(page.ratios) }
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize().journalListFade(state), state, PaddingValues(bottom = 38.dp), cacheWindow = PartsReady) {
        part("total") { YearTotal(page, words, actions) }
        if (listOnly) {
            part("day-list", 18) { DayLine(facts, choices, today, words, map = false) }
        } else {
            item("map", contentType = "map") { YearMap(facts, choices, today, words, Modifier.padding(top = 18.dp), page.years.getOrNull(page.years.indexOf(facts.year) - 1)?.let { { actions.onYear(it) } }) }
            part("day") { DayLine(facts, choices, today, words, map = true) }
        }
        if ((choices.list || listOnly) && facts.days.isNotEmpty()) daysByMonth(facts, choices, words)
        if (facts.millis == 0L && page.years.size == 1) {
            part("empty", 28) {
                Column {
                    ProfileMessage(stringResource(R.string.activity_none_hint))
                    WordButton(stringResource(R.string.activity_open_books), actions.onOpenBooks, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        facts.lastWeek?.let { week -> part("week", 32) { WeekPart(week, words, today) } }
        if (page.dates.isNotEmpty()) part("dates", 43) { DatesPart(page.dates, page.ratios, words, today, actions.coverFile) }
        facts.months?.let { months -> part("months", 67) { MonthsPart(months, words) } }
        facts.weekdays?.let { week -> part("weekdays", 42) { WeekdaysPart(week, words) } }
        if (facts.books.isNotEmpty()) {
            part("books", 39) { ProfileHeading(stringResource(R.string.activity_books), Modifier.padding(bottom = 18.dp)) }
            val shown = if (choices.allBooks) facts.books else facts.books.take(ProfileRecordsViewModel.BOOKS_AT_FIRST)
            items(shown, key = { "book-" + it.bookId }, contentType = { "book" }) { book ->
                Readable { BookTimeRow(book, facts.books[0].millis, ratios[book.bookId], words, choices.allBooks, actions.coverFile) }
            }
            if (shown.size < facts.books.size) {
                part("all-books") {
                    WordButton(
                        label = stringResource(R.string.activity_all_books, facts.books.size),
                        onClick = { scope.launch { ratios = actions.ratios(facts.books.map { it.bookId }); choices.allBooks = true } },
                        modifier = Modifier.offset(y = (-10).dp),
                        color = MaterialTheme.colorScheme.primary,
                        style = ReaderType.title(16.sp, 24.sp),
                    )
                }
            }
        }
        facts.records?.takeIf { facts.millis > 0 || page.years.size > 1 }?.let { records ->
            part("records", if (facts.books.size > ProfileRecordsViewModel.BOOKS_AT_FIRST && !choices.allBooks) 26 else 48) { RecordsPart(records, words, thisYear) }
        }
    }
}

private fun LazyListScope.part(key: String, above: Int = 0, content: @Composable () -> Unit) =
    item(key, contentType = key) { Readable(Modifier.padding(top = above.dp), content) }

@Composable
private fun LazyItemScope.Readable(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillParentMaxWidth().padding(horizontal = 28.dp)) { Box(Modifier.widthIn(max = READABLE).fillMaxWidth()) { content() } }
}

@Composable
private fun YearTotal(page: ActivityPage, words: ProfileWords, actions: ActivityActions) {
    val facts = page.facts
    val index = page.years.indexOf(facts.year)
    val line = facts.average?.let { stringResource(R.string.activity_read_in_average, facts.year, words.averageMinutes(it)) }
        ?: stringResource(if (facts.millis > 0) R.string.activity_read_in else R.string.activity_in_year, facts.year)
    Layout(
        content = {
            val none = facts.millis == 0L
            Text(
                text = if (none) stringResource(R.string.activity_none) else words.total(facts.millis),
                color = MaterialTheme.colorScheme.onSurface,
                style = (if (none) ReaderType.title(30.sp, 46.sp) else ReaderType.title(38.sp, 46.sp)).copy(letterSpacing = (-0.8).sp).fullLines(),
            )
            Row(
                // The arrows' touch areas reach past the drawn arrows, so they overlap the space around them.
                Modifier.offset(x = 13.dp).height(46.dp).wrapContentHeight(unbounded = true),
                horizontalArrangement = Arrangement.spacedBy((-3).dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val ink = MaterialTheme.colorScheme.onSurface
                YearArrow(R.string.activity_year_before, page.years.getOrNull(index - 1), actions.onYear)
                Text(facts.year.toString(), color = ink, style = ReaderType.title(17.sp, 24.sp))
                YearArrow(R.string.activity_year_after, page.years.getOrNull(index + 1), actions.onYear, Modifier.scale(-1f, 1f))
            }
            Text(line, color = MaterialTheme.colorScheme.fact, style = ReaderType.ui(16.sp, 23.sp).fullLines())
        },
        modifier = Modifier.padding(top = 20.dp).fillMaxWidth(),
    ) { (total, switch, under), constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val years = switch.measure(loose)
        val place = yearTotalPlace(
            width, years.width, total.maxIntrinsicWidth(constraints.maxHeight), total.minIntrinsicWidth(constraints.maxHeight),
        ) { total.maxIntrinsicHeight(width - years.width) <= 2 * total.maxIntrinsicHeight(Constraints.Infinity) + 1 }
        val number = total.measure(if (place == YearTotalPlace.WRAPPED) loose.copy(maxWidth = width - years.width) else loose)
        val sentence = under.measure(loose)
        val below = place == YearTotalPlace.UNDER
        val sentenceTop = if (below) number.height else maxOf(number.height, years.height)
        layout(width, sentenceTop + sentence.height + if (below) years.height else 0) {
            number.placeRelative(0, 0)
            years.placeRelative(width - years.width, if (below) sentenceTop + sentence.height else 0)
            sentence.placeRelative(0, sentenceTop)
        }
    }
}

/** Where the switch of the year stands: in a row with the total, beside a total of two lines, or under the line below it. */
internal enum class YearTotalPlace { ROW, WRAPPED, UNDER }

/** The total wraps beside the switch only while no word of it breaks and two lines hold it. */
internal fun yearTotalPlace(width: Int, switch: Int, total: Int, longestWord: Int, twoLines: () -> Boolean): YearTotalPlace = when {
    total + switch <= width -> YearTotalPlace.ROW
    longestWord + switch <= width && twoLines() -> YearTotalPlace.WRAPPED
    else -> YearTotalPlace.UNDER
}

@Composable
private fun YearArrow(name: Int, year: Int?, onYear: (Int) -> Unit, modifier: Modifier = Modifier) {
    ReaderIconButton(
        icon = ReaderIcon.PREVIOUS,
        contentDescription = stringResource(name),
        onClick = { year?.let(onYear) },
        modifier = modifier,
        tint = MaterialTheme.colorScheme.onSurface,
        enabled = year != null,
        iconSize = 22.dp,
    )
}

/** The day chosen at first: today, or the last day with reading in an earlier year. */
private fun YearActivity.shownDay(chosen: Long?): Long = chosen ?: if (isThisYear) lastDay else days.lastOrNull()?.day ?: lastDay

@Composable
private fun YearMap(facts: YearActivity, choices: ActivityChoices, today: Long, words: ProfileWords, modifier: Modifier, onYearBefore: (() -> Unit)?) {
    val days = pluralStringResource(R.plurals.activity_reading_days, facts.days.size, facts.days.size)
    HeatMap(
        activity = facts,
        chosen = facts.shownDay(choices.day),
        onChoose = { choices.day = it.takeIf { day -> day != today } },
        words = words,
        spoken = stringResource(R.string.activity_map_spoken, facts.year, words.total(facts.millis), days),
        listAction = stringResource(if (choices.list) R.string.activity_hide_list else R.string.activity_show_list),
        onList = { choices.list = !choices.list },
        modifier = modifier,
        onYearBefore = onYearBefore,
    )
}

/** The chosen day in words. A tap opens every day as a list, for a reader who cannot aim at a square. */
@Composable
private fun DayLine(facts: YearActivity, choices: ActivityChoices, today: Long, words: ProfileWords, map: Boolean) {
    val day = facts.shownDay(choices.day)
    val millis = remember(facts, day) { facts.days.firstOrNull { it.day == day }?.millis ?: 0L }
    val time = when {
        millis > 0 -> words.minutes(millis)
        day == today -> stringResource(R.string.activity_today_none)
        else -> stringResource(R.string.activity_day_none)
    }
    val name = if (day == today) stringResource(R.string.activity_today) else words.day(day, facts.year)
    val action = stringResource(if (choices.list) R.string.activity_hide_list else R.string.activity_show_list)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val beside = map && LocalDensity.current.fontScale <= 1.5f && legendFits(maxWidth, facts.year, words)
        val dayLine: @Composable (Modifier) -> Unit = { modifier ->
            Box(
                // The legend is measured first, so it stays whole and a long day line wraps.
                modifier.heightIn(min = 48.dp)
                    .then(if (map) Modifier.clickable(onClickLabel = action, role = Role.Button) { choices.list = !choices.list } else Modifier)
                    .semantics(mergeDescendants = true) {},
                contentAlignment = Alignment.CenterStart,
            ) { Strong(stringResource(R.string.activity_day, name, time), size = 16, line = 22) }
        }
        if (beside) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                dayLine(Modifier.weight(1f, fill = false).padding(end = LEGEND_GAP))
                HeatLegend()
            }
        } else {
            Column {
                dayLine(Modifier)
                if (map) HeatLegend(Modifier.align(Alignment.End))
            }
        }
    }
}

@Composable
private fun HeatLegend(modifier: Modifier = Modifier) {
    Row(modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        val quiet = legendStyle()
        Text(stringResource(R.string.activity_less), style = quiet)
        HeatSteps(Modifier.padding(start = 8.dp, end = 10.dp))
        Text(stringResource(R.string.activity_more), style = quiet)
    }
}

private val LEGEND_GAP = 12.dp

/** The five squares and the room on both sides of them. */
private val LEGEND_SQUARES = 78.8.dp

@Composable
private fun legendStyle() = ReaderType.ui(14.sp, 20.sp, color = MaterialTheme.colorScheme.fact)

/**
 * True if every day line of [year] takes two lines at most beside the whole legend. It does not follow the chosen day, so
 * the legend does not come and go while the reader taps the squares.
 */
@Composable
private fun legendFits(width: Dp, year: Int, words: ProfileWords): Boolean {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val quiet = legendStyle()
    val strong = ReaderType.title(16.sp, 22.sp)
    val resources = LocalResources.current
    val density = LocalDensity.current
    return remember(width, year, words, quiet, resources, density) {
        fun line(name: String, time: Int) = resources.getString(R.string.activity_day, name, resources.getString(time))
        // A day late in each month, with no reading, is as long as a day line gets.
        val days = (1..12).map { line(words.day(LocalDate.of(year, it, 28).toEpochDay(), year), R.string.activity_day_none) }
        val today = line(resources.getString(R.string.activity_today), R.string.activity_today_none)
        with(density) {
            val legend = listOf(R.string.activity_less, R.string.activity_more).sumOf { measurer.measure(resources.getString(it), quiet).size.width }.toDp() + LEGEND_SQUARES
            val room = Constraints(maxWidth = (width - legend - LEGEND_GAP).roundToPx().coerceAtLeast(0))
            (days + today).all { measurer.measure(it, strong, constraints = room).lineCount <= 2 }
        }
    }
}

/** Months with reading, newest first. A tap opens the days of one. */
private fun LazyListScope.daysByMonth(facts: YearActivity, choices: ActivityChoices, words: ProfileWords) {
    val months = facts.days.groupBy { LocalDate.ofEpochDay(it.day).monthValue }.toList().asReversed()
    months.forEach { (month, days) ->
        item("month-$month", contentType = "month") {
            Readable {
                ProfileRow(
                    words.month(days[0].day), words.total(days.sumOf { it.millis }), open = choices.month == month,
                    onClick = { choices.month = month.takeIf { choices.month != month } },
                )
            }
        }
        if (choices.month == month) {
            items(days.asReversed(), key = { "day-${it.day}" }, contentType = { "day" }) { Readable { ProfileRow(words.weekdayAndDay(it.day), words.minutes(it.millis), light = true) } }
        }
    }
}
