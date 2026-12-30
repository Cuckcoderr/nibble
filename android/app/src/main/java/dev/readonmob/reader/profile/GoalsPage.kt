package dev.readonmob.reader.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalResources
import android.content.res.Resources
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.GlassButton
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.behindGlass
import dev.readonmob.reader.notes.PanelSwitch
import dev.readonmob.reader.data.GoalPeriodEntity
import dev.readonmob.reader.data.GoalPeriodStates
import dev.readonmob.reader.data.GoalTypeIds
import dev.readonmob.reader.rememberBehindGlass
import dev.readonmob.reader.text.besideSideBars
import java.time.LocalDate
import kotlinx.coroutines.launch

/** The numbers the reader changed on the page, by goal type. They stay through rotation until Save or Back. */
private val DraftsSaver = listSaver<Map<String, GoalDraft>, Any?>(
    { drafts -> drafts.flatMap { (type, draft) -> listOf(type, draft.target, draft.rereads) } },
    { saved -> saved.chunked(3).associate { (type, target, rereads) -> type as String to GoalDraft(target as Int?, rereads as Boolean) } },
)

/** Each goal is a sentence with a number to change. The lines under it only say what has happened. */
@Composable
internal fun GoalsPage(data: Progress, onBack: () -> Unit, onSave: suspend (List<GoalChange>) -> Boolean, coverFile: (String) -> java.io.File, ratios: suspend (List<String>) -> Map<String, Float>) {
    var drafts by rememberSaveable(stateSaver = DraftsSaver) { mutableStateOf(emptyMap()) }
    var showPast by rememberSaveable { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val words = rememberProfileWords()
    val views = remember(data, drafts) { GoalSentences.types.map { GoalSentences.view(data, it, drafts[it]) } }
    val changes = remember(data, drafts) { GoalSentences.changes(data, drafts) }
    val metDays = remember(data) { ActivityFacts.lastWeek(data.days, data.goals, data.periods, data.today)?.goal?.met ?: 0 }
    val yearly = views.last()
    val past = remember(data) { GoalSentences.past(data) }
    val askRereads = remember(data) { data.finishes.any { !it.isFirstFinish } } || yearly.rereads
    val left = LocalLeftHanded.current
    fun set(view: GoalView, draft: GoalDraft) {
        drafts = drafts + (view.type to draft)
        failed = false
    }
    fun save() {
        if (saving) return
        failed = false
        if (changes.isEmpty()) return onBack()
        saving = true
        // The page's own scope: a page that the reader has left closes nothing.
        scope.launch {
            if (onSave(changes)) {
                onBack()
            } else {
                failed = true
                saving = false
            }
        }
    }
    // The message stands after the title and the goals.
    LaunchedEffect(failed) { if (failed) list.scrollToItem(1 + views.size) }

    val glass = rememberBehindGlass()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().behindGlass(glass).besideSideBars()) {
            ProfileBack(onBack, dismiss = true)
            LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = 144.dp)) {
                item("title") { GoalPart(top = 9) { PageTitle(stringResource(R.string.goals_title)) } }
                views.forEachIndexed { i, view ->
                    item(view.type) {
                        GoalPart(top = if (i == 0) 24 else 55) {
                            GoalSentence(
                                sentence = goalSentence(view, view.target, words),
                                lower = view.chosen?.let { stringResource(R.string.goals_lower, plainSentence(view, GoalSentences.lowered(view).target)) },
                                raise = GoalSentences.raised(view).target.takeIf { it != view.chosen }?.let { stringResource(R.string.goals_raise, plainSentence(view, it)) },
                                onLower = { set(view, GoalSentences.lowered(view)) },
                                onRaise = { set(view, GoalSentences.raised(view)) },
                            )
                            GoalPicture(data, view, coverFile, ratios)
                            QuietLines(listOf(goalLine(view, metDays, words)), Modifier.padding(top = if (view.type == GoalTypeIds.ANNUAL_BOOKS) 12.dp else 20.dp))
                        }
                    }
                }
                item("change") {
                    GoalPart(top = 41) { // For a left hand the Save corner is on the left, so the words stand beside it.
                        ProfileMessage(
                            stringResource(if (failed) R.string.diary_failed else R.string.goals_change),
                            Modifier.padding(start = if (left) 76.dp else 0.dp).widthIn(max = 230.dp * LocalDensity.current.fontScale)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
                if (askRereads) {
                    item("rereads") {
                        GoalPart(top = 98) {
                            PanelSwitch(stringResource(R.string.goals_rereads), yearly.rereads, { set(yearly, GoalDraft(yearly.chosen, it)) })
                        }
                    }
                }
                if (past.isNotEmpty()) {
                    item("past") {
                        GoalPart(top = if (askRereads) 0 else 98) { ProfileRow(stringResource(R.string.goals_past), null, open = showPast) { showPast = !showPast } }
                    }
                }
                if (showPast) {
                    items(past, key = { it.goalType + it.periodKey }) { period ->
                        GoalPart(top = 0) { ProfileRow(pastName(period, words, data.today), pastResult(period), light = true) }
                    }
                }
            }
        }
        GlassButton(
            icon = ReaderIcon.CHECK,
            label = stringResource(R.string.goals_save),
            // Not a reference: one to a local function counts as unchanged, and Save would keep old goals.
            onClick = { save() },
            modifier = Modifier.align(if (left) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight),
            leftHanded = left,
            insets = WindowInsets.navigationBars,
            behind = glass,
        )
    }
}

/** The back arrow of a full page, where a book's own page has it. */
@Composable
internal fun ProfileBack(onBack: () -> Unit, dismiss: Boolean = false) {
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    ReaderIconButton(
        icon = if (dismiss) ReaderIcon.CLOSE else ReaderIcon.PREVIOUS,
        contentDescription = stringResource(if (dismiss) R.string.reader_close else R.string.book_page_back),
        onClick = onBack,
        modifier = Modifier.besideSideBars().padding(start = 13.dp, top = maxOf(47.dp, statusBar)),
        tint = MaterialTheme.colorScheme.onSurface,
        iconSize = 26.dp,
    )
}

@Composable
internal fun PageTitle(text: String) {
    androidx.compose.material3.Text(
        text, Modifier.semantics { heading() }, MaterialTheme.colorScheme.onSurface,
        style = ReaderType.title(30.sp, 36.sp).copy(letterSpacing = (-0.5).sp).fullLines(),
    )
}

@Composable
private fun GoalPart(top: Int, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = top.dp)) { Column(Modifier.widthIn(max = READABLE)) { content() } }
}

@Composable
private fun plainSentence(view: GoalView, target: Int?): String {
    if (target == null) {
        return stringResource(
            when (view.type) {
                GoalTypeIds.DAILY_TIME -> R.string.goals_no_daily
                GoalTypeIds.WEEKLY_DAYS -> R.string.goals_no_weekly
                else -> R.string.goals_no_yearly
            },
        )
    }
    return when (view.type) {
        GoalTypeIds.DAILY_TIME -> androidx.compose.ui.res.pluralStringResource(R.plurals.goals_daily, target, target)
        GoalTypeIds.WEEKLY_DAYS -> androidx.compose.ui.res.pluralStringResource(R.plurals.goals_weekly, target, target)
        else -> androidx.compose.ui.res.pluralStringResource(R.plurals.goals_yearly, target, target, LocalDate.ofEpochDay(view.start).year.toString())
    }
}

/** The sentence with its number in blue. */
@Composable
private fun goalSentence(view: GoalView, target: Int?, words: ProfileWords) = buildAnnotatedString {
    val sentence = plainSentence(view, target)
    append(sentence)
    val number = target?.let { words.number(it.toLong()) } ?: return@buildAnnotatedString
    val at = sentence.indexOf(number)
    if (at >= 0) addStyle(SpanStyle(color = MaterialTheme.colorScheme.primary), at, at + number.length)
}

@Composable
private fun goalLine(view: GoalView, metDays: Int, words: ProfileWords): String {
    if (view.stops) return stringResource(R.string.goals_stops)
    val amount = view.amount.toInt()
    val beginning = words.weekdayOf(view.start, full = true)
    val done = when (view.type) {
        GoalTypeIds.DAILY_TIME -> if (amount > 0) pluralStringResource(R.plurals.goals_today, amount, amount) else stringResource(R.string.goals_today_none)
        GoalTypeIds.WEEKLY_DAYS -> if (amount > 0) pluralStringResource(R.plurals.goals_week, amount, amount, beginning) else stringResource(R.string.goals_week_none, beginning)
        else -> if (amount > 0) pluralStringResource(R.plurals.goals_finished, amount, amount) else stringResource(R.string.goals_finished_none)
    }
    val waiting = view.waiting ?: view.chosen?.takeIf { view.changed && !view.startsNow }?.let {
        WaitingGoal(it, GoalRules.next(view.type, view.start))
    }
    val more = when {
        view.startsNow -> stringResource(R.string.goals_starts_now)
        waiting != null -> when (view.type) {
            GoalTypeIds.DAILY_TIME -> pluralStringResource(R.plurals.goals_daily_waits, waiting.target, waiting.target)
            GoalTypeIds.WEEKLY_DAYS -> pluralStringResource(R.plurals.goals_weekly_waits, waiting.target, waiting.target, words.weekdayOf(waiting.day, full = true))
            else -> pluralStringResource(R.plurals.goals_yearly_waits, waiting.target, waiting.target, words.day(waiting.day, LocalDate.ofEpochDay(waiting.day).year))
        }
        view.type == GoalTypeIds.DAILY_TIME && metDays > 0 && !view.changed -> stringResource(R.string.goals_met_days, metDays)
        else -> null
    }
    return listOfNotNull(done, more).joinToString(" ")
}

@Composable
private fun pastName(period: GoalPeriodEntity, words: ProfileWords, today: Long): String {
    val start = LocalDate.ofEpochDay(period.startEpochDay)
    val day = words.day(period.startEpochDay, LocalDate.ofEpochDay(today).year)
    return when (period.goalType) {
        GoalTypeIds.DAILY_TIME -> day
        GoalTypeIds.WEEKLY_DAYS -> stringResource(R.string.goals_week_of, day)
        else -> start.year.toString()
    }
}

/** The noun follows the target. */
internal fun pastNumbers(resources: Resources, type: String, actual: Long, target: Int): String {
    val (one, other) = when (type) {
        GoalTypeIds.DAILY_TIME -> R.string.goals_past_minutes_one to R.string.goals_past_minutes
        GoalTypeIds.WEEKLY_DAYS -> R.string.goals_past_days_one to R.string.goals_past_days
        else -> R.string.goals_past_books_one to R.string.goals_past_books
    }
    val amount = if (type == GoalTypeIds.DAILY_TIME) actual / ActivityFacts.MINUTE else actual
    return if (target == 1) resources.getString(one, amount) else resources.getString(other, amount, target)
}

/** "14 of 20 minutes". A goal that was met says so, and one below its number only shows the number. */
@Composable
private fun pastResult(period: GoalPeriodEntity): String {
    val numbers = pastNumbers(LocalResources.current, period.goalType, period.actual, period.target)
    return when (period.state) {
        GoalPeriodStates.MET -> stringResource(R.string.goals_past_met, numbers)
        GoalPeriodStates.UNTRACKED -> stringResource(R.string.goals_past_stopped, numbers)
        else -> numbers
    }
}
