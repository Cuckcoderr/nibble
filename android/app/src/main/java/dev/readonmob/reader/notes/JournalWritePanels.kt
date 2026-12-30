package dev.readonmob.reader.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import dev.readonmob.reader.LocalLeftHanded
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.RuledExcerpt
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.dialogRoom

/** The rows of the panel that moves a new entry to another journal book. */
internal fun LazyListScope.bookPicker(books: List<JournalBookCard>, currentJournalId: String?, onChoose: (String) -> Unit, onCreate: () -> Unit) {
    item("title") {
        Column {
            PickerTitle(stringResource(R.string.journal_change_book))
            Spacer(Modifier.height(8.dp))
        }
    }
    items(books, key = { it.sectionId }, contentType = { "book" }) { book ->
        val selected = book.sectionId == currentJournalId
        val colors = MaterialTheme.colorScheme
        val leftHanded = LocalLeftHanded.current
        val shape = if (leftHanded) RoundedCornerShape(24.dp, 4.dp, 4.dp, 24.dp)
            else RoundedCornerShape(4.dp, 24.dp, 24.dp, 4.dp)
        Box(
            Modifier.offset(x = (-12).dp).clip(shape)
                .then(if (selected) Modifier.background(colors.primary) else Modifier)
                .selectable(selected = selected, role = Role.Button, onClick = { onChoose(book.sectionId) })
                .heightIn(min = 48.dp)
                .padding(start = 12.dp, end = 24.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(book.name, color = if (selected) colors.onPrimary else colors.onSurface,
                style = ReaderType.title(fontSize = 17.sp, lineHeight = 24.sp).fullLines())
        }
    }
    item("new-book") {
        WordButton(
            label = stringResource(R.string.journal_new_book),
            onClick = onCreate,
            modifier = Modifier.padding(bottom = 12.dp),
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
internal fun PickerTitle(title: String, modifier: Modifier = Modifier) = Text(
    text = title,
    modifier = modifier.semantics { heading() },
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
    style = ReaderType.title(fontSize = 20.sp, lineHeight = 26.sp).fullLines(),
)

@Composable
internal fun WriteSourceDialog(
    passage: JournalAttachedPassage,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.dialogRoom(),
        title = { Text(passage.bookTitle ?: stringResource(R.string.journal_from_your_note)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                passage.excerpt?.takeIf { it.isNotBlank() }?.let { RuledExcerpt(it) }
                // A quote without a note of its own needs no words here.
                val note = passage.noteBody?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.journal_original_note_removed).takeIf { passage.isOrphaned }
                note?.let { Text(it) }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.diary_done)) }
        },
        dismissButton = {
            TextButton(onClick = onRemove) {
                Text(stringResource(R.string.journal_remove_passage), color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

@Composable
internal fun WriteConflictDialog(
    books: List<JournalBookCard>,
    onSaveCopyToBook: (String) -> Unit,
    onCloseConflict: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCloseConflict,
        modifier = Modifier.dialogRoom(),
        title = { Text(stringResource(R.string.diary_copy)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.diary_conflict))
                books.forEach { book ->
                    TextButton(onClick = { onSaveCopyToBook(book.sectionId) }) { Text(book.name) }
                }
                if (books.isEmpty()) {
                    TextButton(onClick = { onSaveCopyToBook("") }) {
                        Text(stringResource(R.string.journal_title))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onCloseConflict) { Text(stringResource(R.string.diary_back)) }
        },
    )
}
