package dev.readonmob.reader.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.CoverLook
import dev.readonmob.reader.LocalCoverLooks
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.StandingBook
import dev.readonmob.reader.library.BookRow
import dev.readonmob.reader.library.PaperTab
import dev.readonmob.reader.library.paperTabs
import java.io.File

internal class KeptBookActions(val coverFile: (String) -> File, val onOpen: (String) -> Unit, val onAbout: (String) -> Unit)

/** A finished book stays in full color, also while it is read again. Only Library fills its color anew. */
internal fun finishedLook(now: CoverLook?, words: Int): CoverLook = now?.copy(place = 1f) ?: CoverLook(words, 1f)

/** One row of finished books on their shared baseline, each with its paper tabs. */
@Composable
internal fun FinishedRow(row: BookRow, books: List<FinishedBook>, tabs: Map<String, List<PaperTab>>, actions: KeptBookActions, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().height(row.height.dp), Arrangement.spacedBy(FinishedBookFacts.GAP.dp), Alignment.Bottom) {
        row.indices.forEachIndexed { i, index ->
            val book = books[index]
            val fit = row.books[i]
            val pressed = remember { MutableInteractionSource() }
            val times = if (book.times > 1) stringResource(R.string.finished_many, book.times) else null
            val spoken = listOfNotNull(book.title, book.author?.takeIf(String::isNotBlank), times).joinToString(", ")
            StandingBook(
                coverFile = remember(book.bookId) { actions.coverFile(book.bookId) },
                bookId = book.bookId, title = book.title, author = book.author,
                look = finishedLook(LocalCoverLooks.current[book.bookId], book.words), fit = fit, interactionSource = pressed,
                modifier = Modifier.paperTabs(tabs[book.bookId].orEmpty(), fit)
                    .combinedClickable(
                        interactionSource = pressed, indication = null, role = Role.Button,
                        onClickLabel = stringResource(R.string.finished_open), onLongClickLabel = stringResource(R.string.books_about),
                        onLongClick = { actions.onAbout(book.bookId) }, onClick = { actions.onOpen(book.bookId) },
                    )
                    .semantics { contentDescription = spoken },
            )
        }
    }
}

/** A saved word at 19 with its meaning under it, 60 from one to the next. */
@Composable
internal fun WordAndMeaning(word: SavedWord, onOpen: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(word.key) }.semantics(mergeDescendants = true) {}.heightIn(min = 60.dp).padding(bottom = 9.4.dp),
    ) {
        Text(word.spelling, color = colors.onSurface, style = ReaderType.book(19.sp, 27.sp).fullLines())
        Text(WordCounts.meaning(word.records[0].definition).text, color = colors.fact, style = ReaderType.ui(16.sp, 22.sp).fullLines())
    }
}
