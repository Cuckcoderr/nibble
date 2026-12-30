package dev.readonmob.reader.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.text.besideSideBars

/** Everything about one word. After [deleted] the page stays, so Undo is where the reader's thumb is. */
@Composable
internal fun OneWordPage(
    word: SavedWord, state: SavedWords, deleted: Boolean, contentPadding: PaddingValues, onBack: () -> Unit, onDelete: () -> Unit, onUndo: () -> Unit, actions: WordActions,
) {
    val colors = MaterialTheme.colorScheme
    val found = rememberSentences(word, state, Int.MAX_VALUE, actions)
    Column(Modifier.fillMaxSize().padding(bottom = contentPadding.calculateBottomPadding()).besideSideBars()) {
        ProfileBack(onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 28.dp, end = 28.dp, top = 17.dp, bottom = 36.dp)) {
            item("word") {
                Text(
                    word.spelling, Modifier.semantics { heading() }.tightLine(36f, 46f), colors.onSurface,
                    style = ReaderType.bookWord(36.sp, 46.sp).fullLines(),
                )
                Text(
                    WordCounts.meaning(word.records[0].definition).text, Modifier.padding(top = 4.dp).widthIn(max = READABLE), colors.onSurface,
                    style = ReaderType.ui(18.sp, 26.sp).fullLines(),
                )
            }
            val sentences = found?.first.orEmpty()
            if (sentences.isNotEmpty()) {
                item("where") { ProfileHeading(stringResource(R.string.word_where), Modifier.padding(top = 50.dp, bottom = 15.dp)) }
                items(sentences, key = { it.book.bookId }) { SentenceRow(it, found?.second?.get(it.book.bookId), actions) }
            } else if (openWordLine(word, null, found != null && word.key in state.ready) == null) {
                item("search") { ProfileMessage(stringResource(R.string.words_from_search), Modifier.padding(top = 20.dp, bottom = 29.dp)) }
            }
            aheadOnPage(word, state)?.let { (line, book) ->
                item("ahead") {
                    ProfileHeading(stringResource(R.string.word_ahead), Modifier.padding(top = 22.dp, bottom = 6.dp))
                    ProfileMessage(if (line == R.string.words_ahead_times) stringResource(line, book.second, book.first) + "." else stringResource(line, book.first).removeSuffix(".") + ".")
                }
            }
            item("more") { More(word, deleted, onDelete, onUndo) }
        }
    }
}

/** The words for Still ahead, with the book's title and the number. */
private fun aheadOnPage(word: SavedWord, state: SavedWords): Pair<Int, Pair<String, Int>>? {
    val ahead = state.counts[word.key]?.ahead?.takeIf { word.key in state.ready } ?: return null
    val book = state.books[ahead.bookId]?.title ?: return null
    val line = when {
        ahead.nearTheEnd -> R.string.word_ahead_end
        ahead.places == 1 -> R.string.words_ahead_once
        ahead.places == 2 -> R.string.words_ahead_twice
        else -> R.string.words_ahead_times
    }
    return line to (book to ahead.places)
}

@Composable
private fun SentenceRow(found: FoundSentence, ratio: Float?, actions: WordActions) {
    Row(
        Modifier.widthIn(max = READABLE).fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.word_open_sentence), role = Role.Button) { actions.onOpenPassage(found.place.bookId, found.place.word) }
            .semantics(mergeDescendants = true) {}
            .padding(bottom = 25.4.dp).heightIn(min = 87.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // The first line of the sentence stands 3 dp above the book.
        Box(Modifier.padding(top = 3.dp).width(84.dp).height(84.dp)) {
            SmallBook(found.book.bookId, found.book.title, found.book.author, found.book.words, 84f, ratio, actions.coverFile)
        }
        Column(Modifier.weight(1f)) {
            val sentence = found.sentence
            if (sentence != null) WordInSentence(sentence, ReaderType.book(18.sp, 27.sp)) else ProfileMessage(stringResource(R.string.word_no_text))
            Text(
                found.book.title, Modifier.padding(top = 5.dp), MaterialTheme.colorScheme.fact, style = ReaderType.ui(15.sp, 21.sp).fullLines(),
            )
        }
    }
}

/** How the word is said, its other meanings, and the way to delete it. */
@Composable
private fun More(word: SavedWord, deleted: Boolean, onDelete: () -> Unit, onUndo: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val meanings = word.records.map { WordCounts.meaning(it.definition) }.distinct()
    val said = word.records.firstNotNullOfOrNull { it.pronunciation?.takeIf(String::isNotBlank) }?.let { stringResource(R.string.word_said, it) }
    val lines = listOfNotNull(said) + meanings.mapIndexedNotNull { i, meaning -> if (i == 0) meaning.kind else listOfNotNull(meaning.kind, meaning.text).joinToString(": ") }
    Column(Modifier.padding(top = 40.dp).widthIn(max = READABLE)) {
        if (lines.isNotEmpty()) {
            ProfileHeading(stringResource(R.string.word_other_meanings), Modifier.padding(bottom = 6.dp))
            lines.forEach { ProfileMessage(it.replaceFirstChar(Char::uppercase)) }
        }
        if (deleted) {
            ProfileMessage(stringResource(R.string.word_deleted), Modifier.padding(top = 20.dp).semantics { liveRegion = LiveRegionMode.Polite })
            WordButton(stringResource(R.string.word_undo), onUndo, color = colors.primary)
        } else {
            WordButton(stringResource(R.string.word_delete), onDelete, Modifier.padding(top = 12.dp), color = colors.mode.delete)
        }
    }
}
