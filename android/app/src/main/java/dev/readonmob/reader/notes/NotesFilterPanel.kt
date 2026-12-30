package dev.readonmob.reader.notes

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.readonmob.reader.NotesFilterMode
import dev.readonmob.reader.NotesFilterState
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.data.BookCategory

private val FILTER_BOOK = BookPlace(cover = 58.dp, column = 90.dp, above = false)

/** Fades a book together with its shadow, which falls outside the book's own space. A plain graphics layer cuts the shadow off. */
internal val NotChosen = Modifier.drawWithCache {
    val fade = Paint().apply { alpha = 0.45f }
    val room = Rect(Offset.Zero, size).inflate(24.dp.toPx())
    onDrawWithContent {
        drawContext.canvas.saveLayer(room, fade)
        drawContent()
        drawContext.canvas.restore()
    }
}

/**
 * Choose a book first. Its categories and Quotes only appear after that. [choice] is not applied until the reader taps Show.
 * With [nothing] left a line says so.
 * Clear does not wait for that, because Show is gone once no book is chosen. [onClear] takes the filter away at once.
 */
@Composable
internal fun NotesFilterPanel(
    list: NotesList,
    choice: NotesFilterState,
    art: BookArt,
    onChoose: (NotesFilterState) -> Unit,
    onEditCategories: (() -> Unit)?,
    onClear: () -> Unit = {},
    /** All, Starred and Highlights stand here too, because Search has no tabs of its own. */
    inSearch: Boolean = false,
    nothing: Boolean = list.count(choice) == 0,
) {
    val colors = MaterialTheme.colorScheme
    val bookId = choice.selectedBookId
    WidePanel {
        Row(Modifier.zIndex(1f).fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = bookId?.let(list::titleOf) ?: stringResource(R.string.notes_filter_choose),
                modifier = Modifier.weight(1f).semantics { heading() },
                style = ReaderType.title(fontSize = 20.sp, lineHeight = 26.sp).fullLines(),
                color = colors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (bookId != null || choice.quotesOnly || inSearch && choice.mode != NotesFilterMode.ALL) {
                WordButton(
                    label = stringResource(R.string.notes_filter_clear),
                    onClick = onClear,
                    modifier = Modifier.padding(start = 16.dp),
                    style = ReaderType.title(fontSize = 16.sp, lineHeight = 22.sp),
                    contentAlignment = Alignment.CenterEnd,
                )
            } else {
                Spacer(Modifier.height(48.dp))
            }
        }
        BookStrip(list.books, bookId, art, Modifier.pullUp(10.dp)) { onChoose(choice.copy(selectedBookId = it, selectedCategoryId = null)) }
        if (inSearch) NotesModes(choice.mode, { onChoose(choice.copy(mode = it)) }, Modifier.padding(start = 22.dp, end = 22.dp, top = 8.dp))
        if (bookId == null) {
            Spacer(Modifier.height(panelFoot(if (inSearch) CORNER_ROOM else 45.dp - 5.dp)))
        } else {
            CategoryRow(
                list.categoriesOf(bookId), choice.selectedCategoryId,
                onChoose = { id -> onChoose(choice.copy(selectedCategoryId = id.takeIf { it != choice.selectedCategoryId })) },
                modifier = Modifier.padding(top = 12.dp),
                onEdit = onEditCategories,
            )
            BesideCorner(Modifier.padding(top = 20.dp)) {
                PanelSwitch(stringResource(R.string.notes_filter_quotes_only), choice.quotesOnly, { onChoose(choice.copy(quotesOnly = it)) })
            }
            if (nothing) {
                BesideCorner { Text(
                    text = stringResource(if (choice.selectedCategoryId != null && !choice.quotesOnly) R.string.notes_none_in_category else R.string.notes_none_match),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = ReaderType.ui(fontSize = 15.sp, lineHeight = 22.sp).fullLines(),
                    color = colors.onSurfaceVariant,
                ) }
            }
            Spacer(Modifier.height(panelFoot(if (cornerNeedsItsOwnRow()) CORNER_ROOM else 42.dp)))
        }
    }
}

/** The books with notes in one row that scrolls sideways past the edge of the panel. */
@Composable
internal fun BookStrip(books: List<BookSlips>, chosenId: String?, art: BookArt, modifier: Modifier = Modifier, onChoose: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    // The ring around a chosen book needs room above and below it.
    LazyRow(
        modifier.fillMaxWidth().selectableGroup(),
        contentPadding = PaddingValues(start = 28.dp, end = 28.dp, top = 9.dp, bottom = if (chosenId == null) 5.dp else 9.dp),
        horizontalArrangement = Arrangement.spacedBy(17.dp),
    ) {
        items(books, key = { it.book.id }) { group ->
            val chosen = group.book.id == chosenId
            val touches = remember { MutableInteractionSource() }
            val focused by touches.collectIsFocusedAsState()
            val said = listOfNotNull(group.book.title, group.book.author?.takeIf { it.isNotBlank() }).joinToString(", ")
            Box(
                Modifier
                    .drawBehind { if (chosen || focused) ring(if (chosen) colors.primary else colors.onSurface, away = 3.5.dp, corner = 9.dp) }
                    .then(if (chosenId == null || chosen) Modifier else NotChosen)
                    .selectable(selected = chosen, interactionSource = touches, indication = null, role = Role.RadioButton) { onChoose(group.book.id) }
                    .semantics { contentDescription = said },
            ) { BesideBook(group.book, art, FILTER_BOOK) }
        }
    }
}

/** The book's categories run past the edge of the panel and scroll sideways. */
@Composable
internal fun CategoryRow(
    categories: List<BookCategory>,
    chosen: String?,
    onChoose: (String) -> Unit,
    modifier: Modifier = Modifier,
    onEdit: (() -> Unit)? = null,
) {
    LazyRow(
        modifier.fillMaxWidth().selectableGroup(),
        contentPadding = PaddingValues(horizontal = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(categories, key = { it.id }) { category ->
            CategoryLabel(category, chosen = category.id == chosen, onChoose = { onChoose(category.id) })
        }
        if (onEdit != null) {
            item(key = "edit categories") {
                WordButton(stringResource(R.string.category_edit), onEdit, style = ReaderType.title(fontSize = 16.sp, lineHeight = 22.sp))
            }
        }
    }
}
