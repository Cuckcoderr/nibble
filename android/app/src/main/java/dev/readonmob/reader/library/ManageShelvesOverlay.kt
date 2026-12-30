package dev.readonmob.reader.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.ActionTextButton
import dev.readonmob.reader.GLASS_ON_BAR
import dev.readonmob.reader.GlassButton
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.text.besideSideBars
import dev.readonmob.reader.BookCover
import dev.readonmob.reader.FullScreenDialog
import dev.readonmob.reader.PrimaryWideButton
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderCheckboxRow
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.TextPromptDialog
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.ShelfEntity
import dev.readonmob.reader.text.LOW_WINDOW
import java.io.File

private val StringSetSaver = Saver<Set<String>, ArrayList<String>>(
    save = { ArrayList(it) },
    restore = { LinkedHashSet(it) },
)

@Composable
internal fun ManageShelvesOverlay(
    book: BookEntity,
    coverFile: File?,
    shelves: List<ShelfEntity>,
    selectedIds: Set<String>,
    onCreateShelf: (String) -> Unit,
    onDismiss: () -> Unit,
    // A test draws the page without a window of its own.
    window: @Composable (@Composable () -> Unit) -> Unit = { FullScreenDialog(onDismiss, content = it) },
    onSave: (Set<String>) -> Unit,
) {
    var pendingIds by rememberSaveable(book.id, stateSaver = StringSetSaver) {
        mutableStateOf(ShelfSelectionDraft.fromInitial(book.id, selectedIds).selectedShelfIds)
    }
    var showCreate by rememberSaveable(book.id) { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val resources = LocalResources.current

    val draft = ShelfSelectionDraft(bookId = book.id, selectedShelfIds = pendingIds)
    val availableShelfIds = remember(shelves) { shelves.mapTo(HashSet()) { it.id } }
    val selectedCount = draft.visibleSelectedCount(availableShelfIds)
    val shelfLabels = remember(shelves, resources) {
        ShelfNameDisambiguator.distinguish(
            shelves = shelves.map { ShelfNameDescriptor(it.id, it.name, it.createdAtMillis) },
            duplicateDetail = { index ->
                resources.getString(R.string.library_shelf_duplicate_name_detail, index)
            },
        )
    }

    // In a low window a fixed button leaves the shelves no height, so it ends the list instead.
    val leftHanded = LocalLeftHanded.current
    val low = LocalConfiguration.current.screenHeightDp < LOW_WINDOW
    val save: @Composable (Modifier) -> Unit = { modifier ->
        PrimaryWideButton(
            label = stringResource(R.string.library_shelf_save),
            enabled = shelves.isNotEmpty() || selectedIds.isNotEmpty(),
            onClick = { onSave(draft.committedSelection(availableShelfIds)) },
            modifier = modifier,
        )
    }

    window {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                ShelfExitButton(ReaderIcon.CLOSE, stringResource(R.string.reader_cancel), onDismiss)
            },
            bottomBar = {
                if (!low) Box(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).navigationBarsPadding(),
                ) {
                    ActionTextButton(
                        label = stringResource(R.string.library_new_shelf),
                        onClick = { showCreate = true },
                        modifier = Modifier.align(if (leftHanded) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft)
                            .padding(horizontal = 28.dp).padding(bottom = GLASS_ON_BAR.dp),
                        plus = true,
                    )
                    GlassButton(
                        icon = ReaderIcon.CHECK,
                        label = stringResource(R.string.library_shelf_save),
                        onClick = { onSave(draft.committedSelection(availableShelfIds)) },
                        modifier = Modifier.align(if (leftHanded) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight),
                        enabled = shelves.isNotEmpty() || selectedIds.isNotEmpty(),
                        leftHanded = leftHanded,
                        onBar = true,
                    )
                }
            },
        ) { insets ->
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(insets),
                contentPadding = PaddingValues(horizontal = ReaderTokens.Spacing.pageEdge, vertical = 12.dp),
            ) {
                item(key = "title") {
                    Text(
                        text = stringResource(R.string.library_assign_shelves),
                        modifier = Modifier.semantics { heading() },
                        style = ReaderType.title(fontSize = 28.sp, lineHeight = 34.sp),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(24.dp))
                }
                item(key = "book") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        BookCover(coverFile = coverFile, title = book.title, author = book.author, width = 80.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = book.title,
                                style = ReaderType.title(fontSize = 21.sp, lineHeight = 27.sp),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            book.author?.takeIf { it.isNotBlank() }?.let {
                                Text(
                                    text = it,
                                    style = ReaderType.ui(fontSize = 14.sp, lineHeight = 20.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = if (selectedCount == 0) {
                                    stringResource(R.string.library_shelf_selection_none)
                                } else {
                                    pluralStringResource(R.plurals.library_shelf_selected_count, selectedCount, selectedCount)
                                },
                                style = ReaderType.ui(
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    fontWeight = FontWeight.Medium,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                }
                if (shelves.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            text = stringResource(R.string.library_assign_shelves_empty),
                            modifier = Modifier.padding(vertical = 20.dp),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    itemsIndexed(shelves, key = { _, shelf -> shelf.id }) { _, shelf ->
                        val checked = draft.isSelected(shelf.id)
                        ReaderCheckboxRow(
                            label = shelfLabels[shelf.id] ?: shelf.name,
                            checked = checked,
                            onToggle = { pendingIds = draft.toggle(shelf.id).selectedShelfIds },
                            modifier = Modifier.semantics {
                                toggleableState = ToggleableState(checked)
                            },
                            minHeight = 64.dp,
                            fontSizeSp = 17,
                            maxLines = 2,
                        )
                    }
                }
                if (low) item(key = "new_shelf") {
                    Spacer(Modifier.height(12.dp))
                    ActionTextButton(
                        label = stringResource(R.string.library_new_shelf),
                        onClick = { showCreate = true },
                        plus = true,
                    )
                }
                if (low) item(key = "save") { save(Modifier.padding(top = 16.dp, bottom = 4.dp)) }
            }
        }
    }

    if (showCreate) {
        TextPromptDialog(
            title = stringResource(R.string.library_new_shelf),
            label = stringResource(R.string.library_shelf_name_hint),
            onDismiss = { showCreate = false },
            onSave = {
                showCreate = false
                onCreateShelf(it)
            },
            nameIsUsed = { name -> shelves.any { it.name.equals(name, ignoreCase = true) } },
        )
    }
}

@Composable
internal fun ShelfExitButton(icon: ReaderIcon, label: String, onExit: () -> Unit) {
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(Modifier.fillMaxWidth().besideSideBars().padding(start = 10.dp, top = maxOf(47.dp, statusBar))) {
        ReaderIconButton(icon, label, onExit, tint = MaterialTheme.colorScheme.onSurface, iconSize = 26.dp)
    }
}
