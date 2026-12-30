package dev.readonmob.reader.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.readonmob.reader.BinRow
import dev.readonmob.reader.BinRows
import dev.readonmob.reader.DragOrder
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.ScrollAtEdges
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.profile.fact
import dev.readonmob.reader.profile.mode
import dev.readonmob.reader.rememberBinRows
import dev.readonmob.reader.rememberDragOrder
import dev.readonmob.reader.text.besideSideBars
import dev.readonmob.reader.text.chapterListFade
import java.io.File

private const val BETWEEN = 4f

/** The tallest small book, with a little air above it. */
private const val BOOKS = 88f
private val HeldShape = RoundedCornerShape(topStart = 4.dp, bottomStart = 30.dp)

internal class AllShelvesActions(
    val coverFile: (String) -> File,
    /** Goes back to the books, with this shelf in view. */
    val onOpen: (String) -> Unit,
    /** Moves a shelf in front of another, or to the end when the second is null. */
    val onMove: (String, String?) -> Unit,
    val onActions: (String) -> Unit,
    val onDelete: (String) -> Unit,
    val onNewShelf: () -> Unit,
    val onShowList: () -> Unit,
)

/** The whole library in small, one shelf under the other. A tap goes to a shelf, and a held shelf moves to another place. */
@Composable
internal fun AllShelves(ready: LibraryUiState.Ready, actions: AllShelvesActions) {
    val byId = ready.shelves.associateBy { it.shelf.id }
    val saved = ready.shelves.map { it.shelf.id }
    val list = rememberLazyListState()
    val order = rememberDragOrder(saved, list)
    val bins = rememberBinRows(list)
    var said by remember { mutableStateOf("") }
    val moved = stringResource(R.string.arrange_moved)

    fun move(id: String, before: String?, place: Int) {
        said = moved.format(byId[id]?.shelf?.name.orEmpty(), ShelfPositionFormatter.formatPositionOfTotal(place + 1, saved.size))
        actions.onMove(id, before)
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().besideSideBars()) {
            Text(
                text = stringResource(R.string.all_shelves),
                modifier = Modifier.padding(start = 28.dp, end = 28.dp, top = 14.dp, bottom = 14.dp).semantics { heading() },
                color = MaterialTheme.colorScheme.onSurface,
                style = ReaderType.title(28.sp, 34.sp).copy(letterSpacing = (-0.4).sp).fullLines(),
            )
            LazyColumn(
                state = list,
                modifier = Modifier.fillMaxSize().chapterListFade(MaterialTheme.colorScheme.background) { list.canScrollForward },
                contentPadding = PaddingValues(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(BETWEEN.dp),
            ) {
                items(order.ids, key = { it }, contentType = { "shelf" }) { id ->
                    val shelf = byId[id] ?: return@items
                    val at = saved.indexOf(id)
                    SmallShelfRow(
                        shelf = shelf,
                        ratios = ready.coverRatios,
                        position = ShelfPositionFormatter.formatPositionOfTotal(at + 1, saved.size),
                        onUp = if (at > 0) ({ move(id, saved[at - 1], at - 1) }) else null,
                        onDown = if (at < saved.lastIndex) ({ move(id, saved.getOrNull(at + 2), at + 1) }) else null,
                        actions = actions,
                        order = order,
                        bins = bins,
                        onDrop = { order.drop { dropped, place -> move(dropped, order.ids.getOrNull(place + 1), place) } },
                        modifier = if (order.held == id) Modifier.zIndex(1f) else Modifier.animateItem(),
                    )
                }
                item("more") {
                    val style = ReaderType.ui(19.sp, 26.sp, FontWeight.Medium)
                    val blue = MaterialTheme.colorScheme.primary
                    Column(Modifier.padding(start = 28.dp, end = 28.dp, top = 6.dp)) {
                        WordButton(stringResource(R.string.place_new_shelf), actions.onNewShelf, color = blue, style = style)
                        WordButton(stringResource(R.string.books_show_list), actions.onShowList, color = blue, style = style)
                    }
                }
            }
        }
        Spacer(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = said })
    }
    ScrollAtEdges(order)
}

/** A shelf that stands on its line, with its name below. While it is held, a blue line marks the place it will get. */
@Composable
private fun SmallShelfRow(
    shelf: NamedShelf,
    ratios: Map<String, Float>,
    position: String,
    onUp: (() -> Unit)?,
    onDown: (() -> Unit)?,
    actions: AllShelvesActions,
    order: DragOrder,
    bins: BinRows,
    onDrop: () -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val id = shelf.shelf.id
    val name = shelf.shelf.name
    val up = stringResource(R.string.library_move_shelf_up, name)
    val down = stringResource(R.string.library_move_shelf_down, name)
    val remove = stringResource(R.string.library_shelf_delete_named, name)
    val held = order.held == id
    val drop by rememberUpdatedState(onDrop)
    Box(modifier.fillMaxWidth()) {
        if (held) Box(Modifier.matchParentSize()) { Spacer(Modifier.fillMaxHeight().width(4.dp).background(colors.primary, RoundedCornerShape(2.dp))) }
        BinRow(bins, id, remove, { actions.onDelete(id) }, Modifier.graphicsLayer { translationY = order.shift(id) }, asks = true) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .then(if (held) Modifier.padding(start = 12.dp).shadow(10.dp, HeldShape).background(colors.surfaceContainer, HeldShape) else Modifier.background(colors.background)),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .pointerInput(order, id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { order.take(id, it.y) },
                                onDragEnd = { drop() },
                                onDragCancel = { drop() },
                            ) { change, by ->
                                change.consume()
                                order.move(by.y)
                            }
                        }
                        .clickable(role = Role.Button, onClick = { actions.onOpen(id) })
                        .semantics(mergeDescendants = true) {
                            stateDescription = position
                            customActions = listOfNotNull(
                                onUp?.let { CustomAccessibilityAction(up) { it(); true } },
                                onDown?.let { CustomAccessibilityAction(down) { it(); true } },
                                CustomAccessibilityAction(remove) { actions.onDelete(id); true },
                            )
                        },
                ) {
                    if (shelf.books.isEmpty()) {
                        Box(Modifier.height(BOOKS.dp).padding(start = 28.dp, end = 28.dp, bottom = 10.dp), contentAlignment = Alignment.BottomStart) {
                            Text(stringResource(R.string.library_shelf_empty), color = colors.fact, style = ReaderType.ui(16.sp, 22.sp).fullLines())
                        }
                    } else SmallShelf(shelf, ratios, actions.coverFile, Modifier.padding(start = 28.dp), BOOKS.dp)
                    Spacer(Modifier.padding(start = 20.dp).fillMaxWidth().height(2.dp).background(colors.onSurface))
                    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = 28.dp, end = 72.dp, top = 7.dp, bottom = 6.dp)) {
                        Text(
                            name, Modifier.weight(1f, fill = false).alignByBaseline(), colors.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = ReaderType.ui(17.sp, 24.sp, FontWeight.Medium).fullLines(),
                        )
                        Text(
                            pluralStringResource(R.plurals.arrange_books, shelf.books.size, shelf.books.size), Modifier.padding(start = 10.dp).alignByBaseline(),
                            if (held) colors.mode.panelFact else colors.fact, maxLines = 1, style = ReaderType.ui(16.sp, 22.sp).fullLines(),
                        )
                    }
                }
                // Its touches reach a little over the line of the shelf.
                ReaderIconButton(
                    ReaderIcon.MORE, stringResource(R.string.all_shelves_actions, name), { actions.onActions(id) }, Modifier.align(Alignment.BottomEnd).padding(end = 12.dp).offset(y = 3.dp),
                    tint = colors.onSurfaceVariant, iconSize = 24.dp,
                )
            }
        }
    }
}
