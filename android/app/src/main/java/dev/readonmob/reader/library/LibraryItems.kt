package dev.readonmob.reader.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.BookCover
import dev.readonmob.reader.HairlineDivider
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.SectionHeading
import dev.readonmob.reader.data.LibraryBookItem
import java.io.File

@Composable
internal fun ReadingListRow(
    item: LibraryBookItem,
    coverFile: File,
    expanded: Boolean,
    place: ExpandedPlace?,
    onOpenBook: () -> Unit,
    onToggleExpand: () -> Unit,
    onOpenDetails: () -> Unit,
    onAssignShelves: (() -> Unit)?,
    onReread: (() -> Unit)?,
) {
    val book = item.book
    val canExpand = LibraryBrowseLayout.canExpandSavedPlace(item)
    val isExpanded = expanded && canExpand
    val revealDurationMs = rememberPreviewRevealDurationMs()
    val statusText = stringResource(R.string.library_status_reading)
    val rowStateDescription = if (isExpanded) {
        stringResource(R.string.library_state_saved_place_shown, statusText)
    } else {
        statusText
    }
    val disclosureState = stringResource(
        if (isExpanded) R.string.library_state_expanded else R.string.library_state_collapsed,
    )

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BookRowSummary(
                editionId = book.id,
                coverFile = coverFile,
                title = book.title,
                author = book.author,
                coverWidth = if (isExpanded) 84.dp else 52.dp,
                titleSizeSp = if (isExpanded) 22 else 18,
                statusText = if (isExpanded || !canExpand) statusText else null,
                statusColor = if (isExpanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                statusBold = isExpanded,
                stateDescription = rowStateDescription,
                onClick = onOpenBook,
                modifier = Modifier.weight(1f),
            )
            BookOverflowMenu(
                bookTitle = book.title,
                onDetails = onOpenDetails,
                onAssignShelves = onAssignShelves,
                onReread = onReread,
            )
            if (canExpand) {
                ReaderIconButton(
                    icon = if (isExpanded) ReaderIcon.UP else ReaderIcon.DOWN,
                    contentDescription = stringResource(
                        if (isExpanded) R.string.library_hide_saved_place else R.string.library_show_saved_place,
                        book.title,
                    ),
                    onClick = onToggleExpand,
                    modifier = Modifier.semantics { stateDescription = disclosureState },
                )
            }
        }

        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically(tween(revealDurationMs)) + fadeIn(tween(revealDurationMs)),
            exit = shrinkVertically(tween(revealDurationMs)) + fadeOut(tween(revealDurationMs)),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SavedPlacePreviewPanel(
                    place = place,
                    onResume = onOpenBook,
                )
                HairlineDivider()
            }
        }
    }
}

@Composable
internal fun CompactBookListRow(
    item: LibraryBookItem,
    coverFile: File,
    onOpenBook: () -> Unit,
    onOpenDetails: () -> Unit,
    onAssignShelves: (() -> Unit)?,
    onReread: (() -> Unit)?,
) {
    val book = item.book
    val statusText = stringResource(if (item.isFinished) R.string.library_status_finished else R.string.library_status_reading)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BookRowSummary(
            editionId = book.id,
            coverFile = coverFile,
            title = book.title,
            author = book.author,
            coverWidth = 52.dp,
            titleSizeSp = 18,
            statusText = statusText,
            statusColor = MaterialTheme.colorScheme.onSurfaceVariant,
            statusBold = false,
            stateDescription = statusText,
            onClick = onOpenBook,
            modifier = Modifier.weight(1f),
        )
        BookOverflowMenu(book.title, onOpenDetails, onAssignShelves, onReread)
    }
}

@Composable
private fun BookRowSummary(
    editionId: String,
    coverFile: File,
    title: String,
    author: String?,
    coverWidth: Dp,
    titleSizeSp: Int,
    statusText: String?,
    statusColor: Color,
    statusBold: Boolean,
    stateDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val openBookLabel = stringResource(R.string.library_open_book_action)
    val pressed = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .clickable(pressed, indication = null, role = Role.Button, onClickLabel = openBookLabel, onClick = onClick)
            .semantics {
                if (!stateDescription.isNullOrBlank()) {
                    this.stateDescription = stateDescription
                }
            },
    ) {
        // The press shows on its own layer, so the row's round corners never cut the book or its shadow.
        Box(
            Modifier
                .matchParentSize()
                .clip(RoundedCornerShape(ReaderTokens.Spacing.controlRadius))
                .indication(pressed, LocalIndication.current),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            BookCover(
                coverFile = coverFile,
                title = title,
                author = author,
                width = coverWidth,
                editionId = editionId,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = ReaderType.title(fontSize = titleSizeSp.sp, lineHeight = (titleSizeSp + 6).sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                author?.let {
                    Text(
                        text = it,
                        style = ReaderType.ui(fontSize = 14.sp, lineHeight = 20.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                statusText?.let {
                    Text(
                        text = it,
                        modifier = if (statusBold) Modifier.padding(top = 4.dp) else Modifier,
                        style = ReaderType.ui(
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            fontWeight = if (statusBold) FontWeight.Medium else FontWeight.Normal,
                        ),
                        color = statusColor,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ShelfHeaderRow(name: String, onActions: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SectionHeading(name, Modifier.weight(1f))
        ReaderIconButton(ReaderIcon.MORE, stringResource(R.string.all_shelves_actions, name), onActions)
    }
}
