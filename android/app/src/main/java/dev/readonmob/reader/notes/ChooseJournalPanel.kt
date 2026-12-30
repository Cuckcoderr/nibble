package dev.readonmob.reader.notes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.CoverLook
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderPanelHost
import dev.readonmob.reader.StandingBook

private const val COVER = 62f

/** Send to journal with more than one journal asks which one, as the filter of Notes asks for a book. */
@Composable
internal fun ChooseJournalPanel(diary: JournalViewModel, sections: List<JournalSectionGroup>) {
    val books = remember(sections, diary.bookLooks) { buildJournalBookCards(sections, diary.bookLooks) }
    ReaderPanelHost(
        open = diary.sending != null,
        title = stringResource(R.string.journal_change_book),
        onClose = { diary.sending = null },
        leftHanded = LocalLeftHanded.current,
        panel = {
            WidePanel {
                PickerTitle(
                    title = stringResource(R.string.journal_change_book),
                    modifier = Modifier.padding(start = 28.dp, end = 28.dp, top = 20.dp),
                )
                LazyRow(
                    Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(start = 28.dp, end = 28.dp, top = 16.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(17.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    items(books, key = { it.sectionId }) { book ->
                        val words = JournalBookRows.equivalentWords(book)
                        StandingBook(
                            coverFile = null,
                            bookId = "journal-choice-${book.sectionId}",
                            title = book.name,
                            author = null,
                            look = remember(words) { CoverLook(words, 1f) },
                            fit = remember(words) { Hardcover.standing(COVER, words, Hardcover.ORDINARY_RATIO) },
                            journal = true,
                            journalFace = remember(book.cloth) { JournalBookAppearance.coverFace(book.cloth) },
                            modifier = Modifier
                                .clickable(role = Role.Button) {
                                    val about = diary.sending
                                    diary.sending = null
                                    if (about != null) diary.start(book.sectionId, about = about)
                                }
                                .semantics { contentDescription = book.name },
                        )
                    }
                }
                Spacer(Modifier.height(panelFoot(40.dp)))
            }
        },
    ) {}
}
