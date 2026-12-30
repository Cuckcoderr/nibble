package dev.readonmob.reader.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.LocalCoverLooks
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.ReaderPanelHost
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.StandingBook
import dev.readonmob.reader.library.BookMark
import dev.readonmob.reader.library.paperTabs
import dev.readonmob.reader.notes.NoteSlip
import dev.readonmob.reader.text.besideSideBars
import java.io.File
import java.time.LocalDate

private const val COVER = 132f

/** From the end of one part to the name of the next. */
private const val UP = 46

/** The least room for the words beside the cover, for each unit of text size. */
private const val BESIDE = 108f

internal class FinishedActions(
    val coverFile: (String) -> File,
    val known: (BookMark) -> String?,
    val words: suspend (BookMark) -> String,
    val onOpenPassage: (String, Int) -> Unit,
    val onOpenWord: (String) -> Unit,
    val onReadAgain: (String) -> Unit,
    val onKeepReading: (String) -> Unit,
)

/** A finished book with everything the reader kept from it. A part with nothing in it is not there. */
@Composable
internal fun FinishedBookPage(page: FinishedPage, today: Long, contentPadding: PaddingValues, onBack: () -> Unit, actions: FinishedActions) {
    val words = rememberProfileWords()
    val book = page.book
    var entryId by rememberSaveable { mutableStateOf<String?>(null) }
    var lastOpenedEntryId by remember { mutableStateOf(entryId) }
    val entry = page.journal.firstOrNull { it.id == lastOpenedEntryId }
    val thisYear = remember(today) { LocalDate.ofEpochDay(today).year }
    val closeEntry = { entryId = null }
    ReaderPanelHost(
        open = entryId != null && entry != null,
        title = stringResource(R.string.finished_entry_title),
        onClose = closeEntry,
        leftHanded = LocalLeftHanded.current,
        panel = {
            if (entry != null) {
                Column(Modifier.padding(horizontal = 28.dp, vertical = 12.dp)) {
                    ProfileMessage(words.day(ReadingRecords.dayEpoch(entry.createdAtMillis, page.zone), thisYear))
                    entry.excerpt?.takeIf(String::isNotBlank)?.let {
                        Text(it, Modifier.padding(top = 16.dp), MaterialTheme.colorScheme.onSurface, style = ReaderType.book(18.sp, 27.sp))
                    }
                    if (entry.reflection.isNotBlank()) {
                        Text(entry.reflection, Modifier.padding(top = 16.dp), MaterialTheme.colorScheme.onSurface, style = ReaderType.book(18.sp, 27.sp))
                    }
                    entry.startWord?.let { at ->
                        WordButton(stringResource(R.string.notes_open_passage), {
                            closeEntry()
                            actions.onOpenPassage(book.bookId, at)
                        }, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        },
    ) {
        Column(Modifier.fillMaxSize().padding(bottom = contentPadding.calculateBottomPadding()).besideSideBars()) {
            ProfileBack(onBack)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 17.dp, bottom = 40.dp)) {
                item("book") { Keepsake(page, words, today, actions.coverFile) }
                if (page.marks.isNotEmpty()) {
                    item("marks") { Edge(UP) { ProfileHeading(stringResource(R.string.finished_marks), Modifier.padding(bottom = 15.dp), words.number(page.marks.size.toLong())) } }
                    itemsIndexed(page.marks, { _, it -> "mark-" + it.mark.id }, { _, _ -> "mark" }) { i, mark ->
                        Edge(if (i > 0) 10 else 0) { MarkedSlip(mark, actions) { actions.onOpenPassage(book.bookId, mark.mark.startWord) } }
                    }
                }
                if (page.words.isNotEmpty()) {
                    item("words") { Edge(UP) { ProfileHeading(stringResource(R.string.finished_words), Modifier.padding(bottom = 12.dp), words.number(page.words.size.toLong())) } }
                    items(page.words, { "word-" + it.key }, { "word" }) { Edge { WordAndMeaning(it, actions.onOpenWord) } }
                }
                more(page, words, thisYear, onJournal = {
                    lastOpenedEntryId = it
                    entryId = it
                }, actions)
            }
        }
    }
}

private fun LazyListScope.more(page: FinishedPage, words: ProfileWords, thisYear: Int, onJournal: (String) -> Unit, actions: FinishedActions) {
    val id = page.book.bookId
    val entries = page.journal.size
    val above = UP - if (page.words.isEmpty()) 0 else 10
    if (entries > 0) {
        item("journal") {
            Edge(above) { ProfileHeading(stringResource(R.string.finished_journal), Modifier.padding(bottom = 12.dp), words.number(entries.toLong())) }
        }
        items(page.journal, { "entry-" + it.id }, { "entry" }) { entry ->
            Edge {
                val day = words.day(ReadingRecords.dayEpoch(entry.createdAtMillis, page.zone), thisYear)
                val label = stringResource(R.string.finished_open_entry)
                Column(
                    Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = label) { onJournal(entry.id) }
                        .semantics(mergeDescendants = true) {}.heightIn(min = 48.dp).padding(bottom = 12.dp),
                ) {
                    Text(entry.reflection.ifBlank { entry.excerpt.orEmpty() }, color = MaterialTheme.colorScheme.onSurface,
                        style = ReaderType.title(16.sp, 22.sp).fullLines(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    ProfileMessage(day)
                }
            }
        }
    }
    item("again") {
        val stays = stringResource(R.string.book_page_reread_note)
        Edge(if (entries > 0) UP - 12 else above) {
            Column {
                if (page.readingAgain) ProfileRow(stringResource(R.string.book_page_resume), null) { actions.onKeepReading(id) }
                ProfileRow(stringResource(R.string.book_page_reread), null, Modifier.semantics { onClick(stays, null) }) { actions.onReadAgain(id) }
            }
        }
    }
}

@Composable
private fun Edge(above: Int = 0, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = above.dp)) { Box(Modifier.widthIn(max = READABLE)) { content() } }
}

/** The cover with its paper tabs, and the title, the dates and the time beside it. Large words go under it. */
@Composable
private fun Keepsake(page: FinishedPage, words: ProfileWords, today: Long, coverFile: (String) -> File) {
    val book = page.book
    val fit = remember(book.words, page.ratio) { Hardcover.standing(COVER, book.words, page.ratio ?: Hardcover.ORDINARY_RATIO) }
    val file = remember(book.bookId) { coverFile(book.bookId) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val beside = maxWidth.value - 28 - fit.span - 30 - 20 >= BESIDE * LocalDensity.current.fontScale
        val cover: @Composable () -> Unit = {
            StandingBook(file, book.bookId, book.title, book.author, finishedLook(LocalCoverLooks.current[book.bookId], book.words), fit, Modifier.paperTabs(page.tabs, fit))
        }
        if (beside) {
            Row(Modifier.padding(start = 28.dp, end = 20.dp)) {
                cover()
                KeepsakeWords(page, words, today, Modifier.padding(start = 30.dp, top = 22.dp))
            }
        } else {
            Column(Modifier.padding(horizontal = 28.dp)) {
                cover()
                KeepsakeWords(page, words, today, Modifier.padding(top = 22.dp))
            }
        }
    }
}

@Composable
private fun KeepsakeWords(page: FinishedPage, words: ProfileWords, today: Long, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val book = page.book
    val reading = page.reading
    val thisYear = remember(today) { LocalDate.ofEpochDay(today).year }
    val last = words.day(reading.lastDay, thisYear)
    val facts = listOfNotNull(
        reading.firstDay?.let { stringResource(R.string.finished_dates, words.day(it, thisYear), last) },
        if (book.times > 1 || reading.firstDay == null) {
            val first = ReadingRecords.dayEpoch(page.firstFinishedAtMillis, page.zone)
            stringResource(R.string.finished_first, words.day(first, thisYear).replace(' ', '\u00a0'))
        } else null,
        reading.millis?.let { stringResource(R.string.finished_time, words.total(it)) },
        if (book.times > 1) stringResource(R.string.finished_many, book.times) else null,
    )
    Column(modifier) {
        Text(book.title, Modifier.semantics { heading() }, colors.onSurface, style = ReaderType.title(22.sp, 28.sp).copy(letterSpacing = (-0.3).sp).fullLines())
        book.author?.takeIf(String::isNotBlank)?.let { ProfileMessage(it, Modifier.padding(top = 3.dp)) }
        QuietLines(facts, Modifier.padding(top = 16.dp), colors.onSurface)
    }
}

@Composable
private fun MarkedSlip(item: FinishedMark, actions: FinishedActions, onOpen: () -> Unit) {
    val passage by produceState(actions.known(item.mark), item.mark) { if (value == null) value = actions.words(item.mark) }
    val gone = passage == "" && item.mark.note == null
    NoteSlip(
        color = item.color,
        passage = passage,
        note = if (gone) stringResource(R.string.notes_highlight_missing) else item.mark.note?.body,
        category = item.category,
        onOpen = onOpen,
        starred = item.mark.note?.starred == true,
        corner = 28.dp,
        large = true,
    )
}
