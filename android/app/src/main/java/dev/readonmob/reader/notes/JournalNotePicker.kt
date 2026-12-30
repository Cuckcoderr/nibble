package dev.readonmob.reader.notes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.data.BookEntity

/** Everything "Add from Notes" can show. [list] is null until the notes are read. */
internal class JournalNotes(val list: NotesList?, val words: SlipWords, val art: BookArt)

/** The book whose notes the reader wants to see, and whether the row of books stands in place of the notes. */
@Stable
internal class JournalNoteFilter(bookId: String? = null, choosing: Boolean = false) {
    var bookId by mutableStateOf(bookId)
        private set
    var choosing by mutableStateOf(choosing)
        private set

    fun show(book: String?) {
        bookId = book
        choosing = false
    }

    fun turn() {
        choosing = !choosing
    }

    /** Back from the row of books leads to the notes. */
    fun back(): Boolean = choosing.also { choosing = false }

    companion object {
        val Saver: Saver<JournalNoteFilter, Any> = listSaver(
            save = { listOf(it.bookId, it.choosing) },
            restore = { JournalNoteFilter(it[0] as String?, it[1] as Boolean) },
        )
    }
}

/**
 * The rows of the panel behind "Add from Notes": every note and highlight, the newest first. The filter puts the books in
 * their place, and a book then shows only its own. A reader can have thousands of notes.
 */
internal fun LazyListScope.notePicker(
    notes: JournalNotes,
    shown: List<Pair<SlipItem, BookEntity>>,
    filter: JournalNoteFilter,
    attachment: JournalAttachedPassage?,
    onPick: (SlipItem) -> Unit,
    onRemovePassage: () -> Unit,
) {
    val list = notes.list
    item("title") {
        Column {
            val book = filter.bookId?.let { list?.titleOf(it) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                PickerTitle(
                    if (filter.choosing) stringResource(R.string.notes_filter_choose) else book ?: stringResource(R.string.journal_pick_note_title),
                    Modifier.weight(1f),
                )
                if (book != null) {
                    WordButton(stringResource(R.string.notes_filter_clear), { filter.show(null) }, Modifier.padding(horizontal = 12.dp), style = ReaderType.title(fontSize = 16.sp, lineHeight = 22.sp))
                }
                Box(Modifier.offset(x = 11.dp)) { FilterButton(on = book != null, filter::turn, enabled = !list?.books.isNullOrEmpty()) }
            }
            if (attachment != null && !filter.choosing) {
                WordButton(stringResource(R.string.journal_remove_passage), onRemovePassage, color = MaterialTheme.colorScheme.error)
            }
            if (list != null && list.books.isEmpty()) {
                Text(
                    text = stringResource(R.string.journal_pick_note_empty),
                    modifier = Modifier.padding(top = 12.dp),
                    style = ReaderType.ui(fontSize = 16.sp, lineHeight = 24.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (filter.choosing && list != null) {
        item("books") { BookStrip(list.books, filter.bookId, notes.art, Modifier.padding(top = 10.dp, bottom = 12.dp).toPanelSides(), filter::show) }
    } else {
        items(shown, key = { it.first.key }, contentType = { "note" }) { (item, book) ->
            Box(Modifier.fillMaxWidth().padding(top = 12.dp)) { PickedSlip(item, book, notes.words, attachment?.source?.matches(item) == true) { onPick(item) } }
        }
    }
    item("end") { Spacer(Modifier.height(16.dp)) }
}

/** The passage, the reader's own words and the book. A highlight takes its words from the file of the book. */
@Composable
private fun PickedSlip(item: SlipItem, book: BookEntity, words: SlipWords, selected: Boolean, onPick: () -> Unit) {
    val passage by produceState(words.known(item), item) { if (value == null) value = words.read(item) }
    val missing = passage == "" && item.note == null
    JournalPassageSlip(
        excerpt = if (missing) stringResource(if (words.hasBook(item.bookId)) R.string.notes_highlight_missing else R.string.slip_book_file_missing) else passage,
        bookTitle = book.title,
        marker = item.color,
        note = item.note?.body,
        cut = true,
        selected = selected,
        onClick = onPick.takeUnless { missing },
    )
}
