package dev.readonmob.reader.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.R
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.library.BookRow
import dev.readonmob.reader.library.BookShape
import dev.readonmob.reader.notes.journalListFade
import dev.readonmob.reader.text.MarkedWords
import dev.readonmob.reader.text.drawMarks
import java.time.LocalDate

/** A passage with more words than this is smaller and stops after [LONG_LINES] lines. */
private const val LONG_PASSAGE = 12
private const val LONG_LINES = 6

/** From the end of one part to the name of the next. */
private const val UP = 45

internal class KeptActions(
    val books: KeptBookActions,
    val ratios: suspend (List<String>) -> Map<String, Float>,
    val onOpenPassage: (String, Int) -> Unit,
    val onOpenWord: (String) -> Unit,
    val onOpen: (String) -> Unit,
)

/** What the reader kept: one passage a day, the finished books, the saved words that are still to come, and the ways on. */
@Composable
internal fun KeptTab(page: KeptPage, saved: SavedWords, state: ProfileUiState, list: LazyListState, actions: KeptActions) {
    val words = rememberProfileWords()
    val today = state.progress?.today ?: return
    val thisYear = remember(today) { LocalDate.ofEpochDay(today).year }
    var all by rememberSaveable { mutableStateOf(false) }
    var ratios by remember(page) { mutableStateOf(page.ratios) }
    var ready by remember(page) { mutableStateOf(page.allRatios || page.books.size <= FinishedBookFacts.AT_FIRST) }
    if (all && !ready) LaunchedEffect(page) {
        ratios = actions.ratios(page.books.map { it.bookId })
        ready = true
    }
    val toCome = remember(saved) { KeptFacts.stillToCome(saved.words.filter { it.key in saved.ready }, saved.counts) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = minOf(maxWidth - 56.dp, READABLE).value - FinishedBookFacts.TAB_ROOM
        val rows = remember(page, ratios, room) { FinishedBookFacts.shelves(page.books.map { BookShape(it.words, ratios[it.bookId] ?: Hardcover.ORDINARY_RATIO) }, room) }
        LazyColumn(Modifier.fillMaxSize().journalListFade(list), list, PaddingValues(start = 28.dp, end = 28.dp, top = 28.dp, bottom = 40.dp)) {
            var above = 0
            page.passage?.let {
                item("passage") { Passage(it, words.day(it.madeOn, thisYear)) { actions.onOpenPassage(it.bookId, it.word) } }
                above = UP
            }
            if (page.books.isNotEmpty()) {
                val top = above
                item("books") {
                    ProfileHeading(stringResource(R.string.kept_books), Modifier.widthIn(max = READABLE).padding(top = top.dp, bottom = 17.dp))
                }
                val first = rows.takeWhile { it.indices.first < FinishedBookFacts.AT_FIRST }
                val rest = rows.drop(first.size)
                fun shelves(shown: List<BookRow>, top: Int) = itemsIndexed(shown, { _, row -> "row-${row.indices.first}" }, { _, _ -> "row" }) { i, row ->
                    FinishedRow(row, page.books, page.tabs, actions.books, Modifier.padding(top = (if (i > 0) 30 else top).dp))
                }
                shelves(first, 0)
                if (rest.isNotEmpty()) {
                    item("all-books") {
                        val state = stringResource(if (all) R.string.book_page_open else R.string.book_page_closed)
                        WordButton(
                            stringResource(R.string.kept_all_books, words.number(page.books.size.toLong())),
                            { all = !all },
                            Modifier.padding(top = 14.dp).semantics { stateDescription = state },
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (all && ready) shelves(rest, 16)
                }
                // The row has 12 free below its name.
                above = if (rest.isEmpty()) UP else UP - 12
            }
            stillToCome(toCome, saved, above, actions)
            if (toCome.isNotEmpty()) above = UP - 10
            ways(state, words, (above - 14).coerceAtLeast(0), actions)
            if (page.passage == null && page.books.isEmpty() && state.vocabulary.isEmpty()) {
                item("empty") { ProfileMessage(stringResource(R.string.kept_empty), Modifier.padding(top = 12.dp)) }
            }
        }
    }
}

private fun LazyListScope.stillToCome(toCome: List<SavedWord>, saved: SavedWords, above: Int, actions: KeptActions) {
    if (toCome.isEmpty()) return
    val book = saved.counts[toCome[0].key]?.ahead?.bookId?.let { saved.books[it]?.title } ?: return
    item("to-come") { ProfileHeading(stringResource(R.string.kept_to_come, book), Modifier.widthIn(max = READABLE).padding(top = above.dp, bottom = 14.dp)) }
    items(toCome, { "to-come-" + it.key }, { "word" }) { WordAndMeaning(it, actions.onOpenWord) }
}

private fun LazyListScope.ways(state: ProfileUiState, words: ProfileWords, above: Int, actions: KeptActions) {
    item("ways") {
        Column(Modifier.padding(top = above.dp).widthIn(max = READABLE)) {
            if (state.vocabulary.isNotEmpty()) {
                ProfileRow(stringResource(R.string.kept_saved_words), words.number(state.savedWords.toLong())) { actions.onOpen(ProfilePages.WORDS) }
            }
            ProfileRow(stringResource(R.string.kept_goals), null) { actions.onOpen(ProfilePages.GOALS) }
        }
    }
}

/** The passage in the color of its mark. A tap opens it in the book. */
@Composable
private fun Passage(passage: KeptPassage, day: String, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val slip = ReaderTokens.slip(passage.color, dark = colors.background.luminance() < 0.5f)
    val long = remember(passage) { passage.text.split(Regex("\\s+")).size > LONG_PASSAGE }
    var layout by remember(passage) { mutableStateOf<TextLayoutResult?>(null) }
    // Words that were cut off have no mark.
    val end = layout?.takeIf { it.hasVisualOverflow }?.let { it.getLineEnd(it.lineCount - 1, visibleEnd = true) } ?: passage.text.length
    val marks = remember(passage, slip, end) { listOf(MarkedWords(0, end, slip.fill, slip.line)) }
    Column(
        Modifier.widthIn(max = READABLE).fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.notes_open_passage), role = Role.Button, onClick = onOpen)
            .semantics(mergeDescendants = true) {},
    ) {
        ProfileMessage(stringResource(R.string.kept_marked, day))
        Text(
            text = passage.text,
            modifier = Modifier.padding(top = 13.dp).drawMarks(marks, { layout }),
            color = colors.onSurface,
            style = (if (long) ReaderType.book(23.sp, 35.sp) else ReaderType.book(29.sp, 44.sp)).copy(letterSpacing = (-0.2).sp).fullLines(),
            maxLines = if (long) LONG_LINES else Int.MAX_VALUE,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { layout = it },
        )
        Text(passage.title, Modifier.padding(top = 12.dp), colors.onSurface, style = ReaderType.title(17.sp, 24.sp).fullLines())
    }
}
