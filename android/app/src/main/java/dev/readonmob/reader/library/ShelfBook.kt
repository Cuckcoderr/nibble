package dev.readonmob.reader.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconMark
import dev.readonmob.reader.StandingBook
import dev.readonmob.reader.coverLook
import dev.readonmob.reader.data.LibraryBookItem
import java.io.File

/** What a tap and a hold do, and where covers come from. */
@Immutable
internal class ShelfActions(val coverFile: (String) -> File, val onOpen: (String) -> Unit, val onAbout: (String) -> Unit)

/**
 * One book that a tap opens. Holding it, or its named TalkBack action, shows the book's own page. With [moving] the whole Library
 * watches the finger instead, because a held book can also be carried, and a tap picks a book while others are picked.
 */
@Composable
internal fun ShelfBook(item: LibraryBookItem, fit: Hardcover.Fit, copy: Int?, actions: ShelfActions, moving: BookMoving? = null, place: BookOnShelf? = null) {
    val book = item.book
    val pressed = remember { MutableInteractionSource() }
    val spoken = listOfNotNull(
        book.title,
        book.author?.takeIf { it.isNotBlank() },
        copy?.let { stringResource(R.string.library_shelf_book_edition, it) },
    ).joinToString(", ")
    val status = stringResource(if (item.isFinished) R.string.library_status_finished else R.string.library_status_reading)
    val picking = moving != null && place != null && moving.picking
    val picked = picking && moving.isPicked(place.row, book.id)
    val about = stringResource(R.string.books_about)
    val pick = stringResource(R.string.moving_pick)
    val tap = stringResource(if (!picking) R.string.library_open_book_action else if (picked) R.string.moving_let_go else R.string.moving_pick)
    val touch = if (moving == null || place == null) {
        Modifier.combinedClickable(
            interactionSource = pressed,
            indication = null,
            role = Role.Button,
            onClickLabel = tap,
            onLongClickLabel = about,
            onLongClick = { actions.onAbout(book.id) },
            onClick = { actions.onOpen(book.id) },
        )
    } else {
        Modifier.clickable(pressed, indication = null, onClickLabel = tap, role = Role.Button) { if (moving.picking) moving.toggle(place) else actions.onOpen(book.id) }
            .semantics {
                if (picking) selected = picked
                else {
                    onLongClick(about) { actions.onAbout(book.id); true }
                    customActions = listOf(CustomAccessibilityAction(pick) { moving.pick(place); true })
                }
            }
    }
    StandingBook(
        coverFile = remember(book.id) { actions.coverFile(book.id) },
        bookId = book.id,
        title = book.title,
        author = book.author,
        // A picked book is gray, like one that was not read yet.
        look = remember(item, picked) { item.coverLook().let { if (picked) it.copy(place = 0f) else it } },
        fit = fit,
        interactionSource = pressed,
        modifier = Modifier
            .then(if (picked) Modifier.graphicsLayer { alpha = PICKED } else Modifier)
            .then(touch)
            .semantics {
                contentDescription = spoken
                stateDescription = status
            },
    )
    if (picked) {
        Box(Modifier.size(fit.span.dp, fit.height.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(28.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                ReaderIconMark(ReaderIcon.CHECK, color = MaterialTheme.colorScheme.onPrimary, size = 15.dp)
            }
        }
    }
}

private const val PICKED = 0.6f

/** A number for each edition that shares its title and author with another, so TalkBack can tell them apart. */
internal fun copyNumbers(books: List<LibraryBookItem>): Map<String, Int> =
    books.groupBy { it.book.title to it.book.author }.values.filter { it.size > 1 }
        .flatMap { same -> same.sortedWith(compareBy({ it.book.importedAtMillis }, { it.book.id })).mapIndexed { i, item -> item.book.id to i + 1 } }
        .toMap()

internal fun LibraryBookItem.shape(ratios: Map<String, Float>) =
    BookShape(book.wordCount, ratios[book.id] ?: Hardcover.ORDINARY_RATIO)
