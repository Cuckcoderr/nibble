package dev.readonmob.reader.notes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.library.Quiet

/** Everything that the panel of one slip can do. Null leaves an action out. */
internal class SlipPanelActions(
    val onCategory: (BookCategory) -> Unit,
    val onStar: () -> Unit,
    val onQuote: () -> Unit,
    val onPicture: (() -> Unit)?,
    val onJournal: (() -> Unit)?,
    val onShowInNotes: (() -> Unit)?,
    val onDelete: () -> Unit,
    val onKeep: () -> Unit,
    /** Shows the highlight on the page. Only the reader has one. */
    val onInspect: (() -> Unit)? = null,
)

/** The book, the chapter and the actions of one slip. Edit note stands on the panel's glass button. */
@Composable
internal fun SlipPanel(
    item: SlipItem,
    book: BookEntity,
    categories: List<BookCategory>,
    confirming: Boolean,
    chapterLabel: suspend (SlipItem) -> String?,
    actions: SlipPanelActions,
) {
    val colors = MaterialTheme.colorScheme
    val chapter by produceState<String?>(null, item.bookId, item.startWord) { value = chapterLabel(item) }
    WidePanel {
        Row(Modifier.padding(start = 28.dp, end = 16.dp, top = 9.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) {
            Text(
                text = book.title,
                modifier = Modifier.semantics { heading() },
                style = ReaderType.title(fontSize = 20.sp, lineHeight = 26.sp).fullLines(),
                color = colors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            // The line keeps its height while the chapter is looked up.
            Quiet(chapter ?: " ", 16, 23)
        }
            if (!confirming) {
                SlipSign(ReaderIcon.QUOTE, R.string.notes_quote_badge, item.note?.isQuote == true, colors.onSurface, actions.onQuote, size = 24.dp)
                SlipSign(ReaderIcon.SLIP_STAR, R.string.notes_star, item.note?.starred == true, colors.onSurface, actions.onStar, size = 24.dp)
            }
        }
        val foot = panelFoot(if (LocalLeftHanded.current || cornerNeedsItsOwnRow()) CORNER_ROOM else 42.dp)
        if (confirming) {
            Column(Modifier.padding(start = 28.dp, end = 28.dp, top = 14.dp)) {
                Text(
                    stringResource(R.string.notes_delete_linked_title),
                    style = ReaderType.title(fontSize = 17.sp, lineHeight = 24.sp).fullLines(), color = colors.onSurface,
                )
                Quiet(item.whatStays(), 16, 23, Modifier.padding(top = 4.dp))
                WordButton(stringResource(R.string.slip_delete_note), actions.onDelete, Modifier.padding(top = 8.dp), colors.error)
                // Cancel takes the place where Delete note was, so a second tap there deletes nothing.
                WordButton(stringResource(R.string.reader_cancel), actions.onKeep)
            }
            Spacer(Modifier.height(foot))
            return@WidePanel
        }
        FlowRow(
            Modifier.padding(start = 28.dp, end = 28.dp, top = 12.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            categories.forEach { category ->
                CategoryLabel(category, chosen = category.id == item.category?.id,
                    onChoose = { actions.onCategory(category) }, horizontalPadding = 7.dp)
            }
        }
        Column(Modifier.padding(start = 28.dp, end = 28.dp, top = 12.dp)) {
            actions.onPicture?.let { WordButton(stringResource(R.string.slip_quote_picture), it) }
            actions.onJournal?.let { WordButton(stringResource(R.string.notes_send_to_journal), it) }
            actions.onShowInNotes?.let { WordButton(stringResource(R.string.slip_show_in_notes), it) }
            actions.onInspect?.let { WordButton(stringResource(R.string.reader_passage_highlight_inspect), it) }
            WordButton(stringResource(if (item.isHighlight) R.string.slip_remove_highlight else R.string.slip_delete_note), actions.onDelete, color = colors.error)
        }
        Spacer(Modifier.height(foot))
    }
}

/** What the reader still has after the note is gone. */
@Composable
private fun SlipItem.whatStays(): String = stringResource(
    when {
        parts.isNotEmpty() && journalPages > 0 -> R.string.notes_delete_linked_both_body
        parts.isNotEmpty() -> R.string.notes_delete_linked_highlight_body
        else -> R.string.notes_delete_linked_journal_body
    },
)

/** Deleting a note that something else belongs to asks first. */
internal val SlipItem.asksBeforeDelete: Boolean get() = !isHighlight && (parts.isNotEmpty() || journalPages > 0)
