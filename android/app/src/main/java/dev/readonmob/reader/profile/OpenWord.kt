package dev.readonmob.reader.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.data.BookName
import dev.readonmob.reader.notes.FoundWords
import java.io.File
import kotlin.math.roundToInt

internal class WordActions(
    val onOpenWord: (String) -> Unit,
    val onOpenPassage: (String, Int) -> Unit,
    val sentences: suspend (SavedWord, Int) -> List<FoundSentence>,
    val coverFile: (String) -> File,
    val ratios: suspend (List<String>) -> Map<String, Float>,
)

/** The sentences of a word with the shapes of their books. Null until they are read. */
@Composable
internal fun rememberSentences(word: SavedWord, state: SavedWords, most: Int, actions: WordActions): Pair<List<FoundSentence>, Map<String, Float>>? {
    val places = state.counts[word.key]?.sentences
    return produceState<Pair<List<FoundSentence>, Map<String, Float>>?>(null, word, places) {
        val found = actions.sentences(word, most)
        value = found to actions.ratios(found.map { it.book.bookId })
    }.value
}

/**
 * The book an open word shows: the one of its sentence. A word saved without a place may have no sentence, and then it is
 * the first book it was saved from that is still in the library.
 */
internal fun openWordBook(sentence: FoundSentence?, word: SavedWord, books: Map<String, BookName>): BookName? =
    sentence?.book ?: word.records.firstNotNullOfOrNull { record -> record.bookId?.let(books::get) }

/**
 * The line beside the cover: the title of the book shown there, and null for Saved from Search. Until the word is
 * [settled], which means counted and its sentences read, a book may still turn up, so the line stays empty.
 */
internal fun openWordLine(word: SavedWord, book: BookName?, settled: Boolean): String? = when {
    book != null -> book.title
    word.records.any { it.bookId != null } -> ""
    settled -> null
    else -> ""
}

/** A word opened in its place on the page of words. A tap on the word closes it, and a tap on the book opens the word's page. */
@Composable
internal fun OpenWord(word: SavedWord, state: SavedWords, size: Float, actions: WordActions, onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val found = rememberSentences(word, state, 1, actions)
    val sentence = found?.first?.firstOrNull()
    // Only once the sentences are read, so no other book shows first.
    val book = found?.let { openWordBook(sentence, word, state.books) }
    val ratio = if (sentence != null) {
        found.second[sentence.book.bookId]
    } else {
        produceState<Float?>(null, book?.bookId) { value = book?.let { actions.ratios(listOf(it.bookId))[it.bookId] } }.value
    }
    Column(
        Modifier.padding(end = 16.dp, top = 9.dp, bottom = 18.dp).fillMaxWidth()
            .drawBehind { roundEnd(colors.surfaceContainer, Offset.Zero, this.size, square = 0f, round = 46.dp.toPx()) }
            .padding(start = 28.dp, end = 20.dp, top = 22.dp, bottom = 24.dp),
    ) {
        Text(
            word.spelling, Modifier.clickable(onClickLabel = stringResource(R.string.words_close), role = Role.Button, onClick = onClose).tightLine(size, size * 54 / 44), colors.onSurface,
            style = ReaderType.bookWord(size.sp, (size * 54 / 44).sp, WordWall.OPEN_SPACING.sp).fullLines(), maxLines = 1, softWrap = false,
        )
        Text(
            WordCounts.meaning(word.records[0].definition).text, Modifier.padding(top = 4.dp).widthIn(max = 480.dp), colors.onSurface,
            style = ReaderType.ui(18.sp, 26.sp).fullLines(),
        )
        sentence?.sentence?.let { WordInSentence(it, ReaderType.book(20.sp, 31.sp), Modifier.padding(top = 20.dp, end = 8.dp).widthIn(max = 480.dp), tails = true) }
        Row(
            Modifier.padding(top = 27.dp).fillMaxWidth().heightIn(min = 87.dp)
                .clickable(onClickLabel = stringResource(R.string.words_open_page), role = Role.Button) { actions.onOpenWord(word.key) }
                .semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.Bottom,
        ) {
            if (book != null) {
                Box(Modifier.width(84.dp).height(87.dp)) {
                    SmallBook(book.bookId, book.title, book.author, book.words, 87f, ratio, actions.coverFile)
                }
            }
            Column(Modifier.weight(1f).align(Alignment.CenterVertically).padding(top = 13.dp)) {
                val settled = found != null && word.key in state.ready
                Strong(openWordLine(word, book, settled) ?: stringResource(R.string.words_from_search), line = 24)
                QuietLines(listOfNotNull(metLine(word, state).takeIf { state.counts[word.key]?.met is Met.Times }, aheadLine(word, state)), color = colors.mode.panelFact)
            }
        }
    }
}

/** Literata is 1.485 times its size high. Compose adds that room around a line set tighter, and the pictures do not have it. */
internal fun Modifier.tightLine(size: Float, line: Float): Modifier = layout { measurable, constraints ->
    val text = measurable.measure(constraints)
    val extra = ((size * 1.485f - line).coerceAtLeast(0f).sp.toPx() / 2).roundToInt()
    layout(text.width, text.height - 2 * extra) { text.place(0, -extra) }
}

/** A sentence with the saved word over a blue line. The pictures have it thinner and closer to the word than in Search. */
@Composable
internal fun WordInSentence(sentence: WordSentence, style: TextStyle, modifier: Modifier = Modifier, tails: Boolean = false) = FoundWords(
    text = sentence.text, find = sentence.text.substring(sentence.start, sentence.end), style = style.fullLines(),
    color = MaterialTheme.colorScheme.onSurface, modifier = modifier, passage = true, tails = tails,
    depth = 0.25f, thickness = 2.dp,
)
