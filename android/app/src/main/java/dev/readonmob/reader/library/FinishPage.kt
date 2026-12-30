package dev.readonmob.reader.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.GlassButton
import dev.readonmob.reader.HairlineDivider
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.StandingBook
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.behindGlass
import dev.readonmob.reader.coverLook
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.profile.rememberProfileWords
import dev.readonmob.reader.rememberBehindGlass
import dev.readonmob.reader.text.besideSideBars
import dev.readonmob.reader.text.chapterName
import dev.readonmob.reader.text.stripRedundantChapterPrefix
import java.io.File
import java.time.LocalDate

private const val TALLEST = 250f
private const val WIDEST = 250f
private val READABLE = 480.dp

/** The last page of a book. It looks the same for a short book and a long one, and says how this reading went. */
@Composable
internal fun FinishPage(
    item: LibraryBookItem?,
    ratio: Float,
    facts: FinishFacts?,
    coverFile: (String) -> File,
    onShelf: () -> Unit,
    onDone: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val glass = rememberBehindGlass()
    val top = maxOf(56.dp, WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 16.dp)
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val leftHanded = LocalLeftHanded.current
    Box(Modifier.fillMaxSize().background(colors.background)) {
        Column(
            Modifier.fillMaxSize().behindGlass(glass).verticalScroll(rememberScrollState()).besideSideBars().padding(top = top, bottom = bottom + 116.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Line(stringResource(R.string.finish_the_end), ReaderType.ui(17.sp, 24.sp, FontWeight.Medium), quiet = true, Modifier.semantics { heading() })
            if (item != null) FinishedBook(item, ratio, facts, coverFile)
            if (item != null && facts != null) HowYouReadIt(facts)
            WordButton(
                stringResource(R.string.finish_put_on_shelf), onShelf, Modifier.padding(horizontal = 28.dp).padding(top = 20.dp).widthIn(max = READABLE).fillMaxWidth(),
                colors.primary, contentAlignment = AbsoluteAlignment.CenterLeft,
            )
        }
        GlassButton(
            ReaderIcon.CHECK, stringResource(R.string.library_done), onDone,
            Modifier.align(if (leftHanded) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight), leftHanded = leftHanded, behind = glass,
        )
    }
}

@Composable
private fun FinishedBook(item: LibraryBookItem, ratio: Float, facts: FinishFacts?, coverFile: (String) -> File) {
    val book = item.book
    val words = rememberProfileWords()
    val fit = remember(book.wordCount, ratio) {
        val whole = Hardcover.standing(TALLEST / Hardcover.ORDINARY_RATIO, book.wordCount, ratio)
        if (whole.span <= WIDEST) whole else Hardcover.standing(TALLEST / Hardcover.ORDINARY_RATIO * WIDEST / whole.span, book.wordCount, ratio)
    }
    StandingBook(
        remember(book.id) { coverFile(book.id) }, book.id, book.title, book.author, remember(item) { item.coverLook().copy(place = 1f) }, fit,
        Modifier.padding(top = 26.dp),
    )
    Line(book.title, ReaderType.title(27.sp, 34.sp).copy(letterSpacing = (-0.4).sp), above = 32.dp)
    book.author?.takeIf(String::isNotBlank)?.let { Line(it, ReaderType.ui(17.sp, 24.sp), quiet = true, above = 4.dp) }
    if (facts == null) return
    val thisYear = LocalDate.ofEpochDay(facts.lastDay).year
    val last = words.day(facts.lastDay, thisYear)
    val dates = if (facts.days == 1L) last else stringResource(R.string.finished_dates, words.day(facts.firstDay, thisYear), last)
    Line(dates, ReaderType.ui(17.sp, 24.sp, FontWeight.Medium), above = 24.dp)
    val length = pluralStringResource(R.plurals.finish_words, book.wordCount, words.number(book.wordCount.toLong()))
    Line(
        if (facts.millis > 0) stringResource(R.string.finish_time_and_words, words.total(facts.millis), length) else length,
        ReaderType.ui(17.sp, 24.sp), quiet = true, above = 4.dp,
    )
}

@Composable
private fun HowYouReadIt(facts: FinishFacts) {
    val words = rememberProfileWords()
    fun many(count: Int) = if (count > 0) words.number(count.toLong()) else null
    val rows = listOf(
        stringResource(R.string.finish_days) to pluralStringResource(R.plurals.finish_day_count, facts.days.toInt(), words.number(facts.days)),
        stringResource(R.string.finish_pace) to facts.wordsPerMinute?.let { stringResource(R.string.finish_words_a_minute, it) },
        stringResource(R.string.finish_marks) to many(facts.marks),
        stringResource(R.string.finish_most_marked) to facts.mostMarked?.let { chapterName(it.number, stripRedundantChapterPrefix(it.number, it.title)) },
        stringResource(R.string.finish_notes) to many(facts.notes),
        stringResource(R.string.finish_saved_words) to many(facts.words),
        stringResource(R.string.finish_journal) to many(facts.journalPages),
        stringResource(R.string.finish_times) to many(facts.time).takeIf { facts.time > 1 },
        stringResource(R.string.finish_this_year, LocalDate.ofEpochDay(facts.lastDay).year.toString()) to many(facts.booksThisYear),
    )
    Column(Modifier.padding(horizontal = 28.dp).padding(top = 32.dp).widthIn(max = READABLE)) {
        HairlineDivider()
        Text(
            stringResource(R.string.finish_how), Modifier.padding(top = 20.dp, bottom = 6.dp).semantics { heading() }, MaterialTheme.colorScheme.onSurface,
            style = ReaderType.title(19.sp, 26.sp).fullLines(),
        )
        for ((label, value) in rows) if (value != null) Fact(label, value)
    }
}

/** The name on the left and the number on the right. TalkBack reads them together. */
@Composable
private fun Fact(label: String, value: String) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(label, Modifier.weight(1f), colors.onSurfaceVariant, style = ReaderType.ui(17.sp, 24.sp).fullLines())
        Text(value, Modifier.weight(1f), colors.onSurface, textAlign = TextAlign.End, style = ReaderType.ui(17.sp, 24.sp, FontWeight.Medium).fullLines())
    }
}

@Composable
private fun Line(text: String, style: TextStyle, quiet: Boolean = false, modifier: Modifier = Modifier, above: Dp = 0.dp) {
    val colors = MaterialTheme.colorScheme
    Text(
        text, modifier.padding(horizontal = 28.dp).padding(top = above), if (quiet) colors.onSurfaceVariant else colors.onSurface,
        textAlign = TextAlign.Center, style = style.fullLines(),
    )
}
