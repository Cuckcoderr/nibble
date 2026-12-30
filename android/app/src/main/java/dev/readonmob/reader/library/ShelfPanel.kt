package dev.readonmob.reader.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderPanelHost
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.StandingBook
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.coverLook
import dev.readonmob.reader.notes.WidePanel
import dev.readonmob.reader.notes.panelFoot
import dev.readonmob.reader.profile.mode
import java.io.File

/** The size of the books in the panel and in All shelves, beside the books in Library. */
internal const val SMALL_SHELF = 0.5f

/** One shelf with its books and what can be done with it. It rises over the bottom bar, as the panel of a note does. */
@Composable
internal fun ShelfPanel(open: ShelfDialogState, ready: LibraryUiState.Ready?, coverFile: (String) -> File, onMove: (String, Int) -> Unit) {
    val shelves = ready?.shelves.orEmpty()
    val at = shelves.indexOfFirst { it.shelf.id == open.panel }
    // While it closes, the panel still shows the shelf it had.
    val last = remember { arrayOfNulls<Pair<NamedShelf, Int>>(1) }
    if (at >= 0) last[0] = shelves[at] to at
    LaunchedEffect(open.panel, at, ready) { if (open.panel != null && ready != null && at < 0) open.panel = null }
    ReaderPanelHost(
        open = at >= 0,
        title = last[0]?.first?.shelf?.name.orEmpty(),
        onClose = { open.panel = null },
        leftHanded = LocalLeftHanded.current,
        panel = {
            val (shelf, place) = last[0] ?: return@ReaderPanelHost
            val id = shelf.shelf.id
            val colors = MaterialTheme.colorScheme
            WidePanel {
                Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 16.dp, top = 20.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            shelf.shelf.name, Modifier.semantics { heading() }, colors.onSurface, maxLines = 3, overflow = TextOverflow.Ellipsis,
                            style = ReaderType.title(20.sp, 26.sp).fullLines(),
                        )
                        Text(
                            pluralStringResource(R.plurals.arrange_books, shelf.books.size, shelf.books.size), Modifier.padding(top = 2.dp), colors.mode.panelFact,
                            style = ReaderType.ui(16.sp, 22.sp).fullLines(),
                        )
                    }
                    ReaderIconButton(ReaderIcon.PENCIL, stringResource(R.string.library_rename_shelf), { open.renaming = id }, Modifier.offset(y = (-9).dp), tint = colors.onSurface, iconSize = 24.dp)
                }
                if (shelf.books.isNotEmpty()) SmallShelf(shelf, ready?.coverRatios.orEmpty(), coverFile, Modifier.padding(start = 28.dp, top = 12.dp))
                Column(Modifier.padding(start = 28.dp, end = 28.dp, top = 12.dp)) {
                    if (shelf.books.size > 1) WordButton(stringResource(R.string.library_arrange_books), { open.panel = null; open.arranging = id })
                    val up = stringResource(R.string.library_move_shelf_up, shelf.shelf.name)
                    val down = stringResource(R.string.library_move_shelf_down, shelf.shelf.name)
                    // The panel stays, so a shelf can go up or down more than one place.
                    WordButton(stringResource(R.string.library_shelf_move_up), { onMove(id, -1) }, Modifier.semantics { contentDescription = up }, enabled = place > 0)
                    WordButton(stringResource(R.string.library_shelf_move_down), { onMove(id, 1) }, Modifier.semantics { contentDescription = down }, enabled = place < shelves.lastIndex)
                    WordButton(stringResource(R.string.library_delete_shelf), { open.deleting = id }, color = colors.error)
                }
                Spacer(Modifier.height(panelFoot(40.dp)))
            }
        },
    ) {}
}

/** The books of a shelf, small, on one line. Only those that fit are drawn, and the last can be cut by the side of the page. */
@Composable
internal fun SmallShelf(shelf: NamedShelf, ratios: Map<String, Float>, coverFile: (String) -> File, modifier: Modifier = Modifier, height: Dp = Dp.Unspecified) {
    val room = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp().value }
    val fits = remember(shelf.books, ratios, room) {
        val row = BookRows.shelf(shelf.books.take(MOST_SMALL).map { it.shape(ratios) }, SMALL_SHELF).books
        var used = 0f
        row.takeWhile { fit -> (used < room).also { used += fit.span + SMALL_GAP } }
    }
    Box(modifier.fillMaxWidth().then(if (height == Dp.Unspecified) Modifier else Modifier.height(height)).clipToBounds(), contentAlignment = Alignment.BottomStart) {
        Row(horizontalArrangement = Arrangement.spacedBy(SMALL_GAP.dp), verticalAlignment = Alignment.Bottom) {
            fits.forEachIndexed { i, fit ->
                val item = shelf.books[i]
                val book = item.book
                StandingBook(remember(book.id) { coverFile(book.id) }, book.id, book.title, book.author, remember(item) { item.coverLook() }, fit)
            }
        }
    }
}

private const val SMALL_GAP = 9f

/** More than any phone can show. */
private const val MOST_SMALL = 24
