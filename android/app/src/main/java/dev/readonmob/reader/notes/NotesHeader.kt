package dev.readonmob.reader.notes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.NotesFilterMode
import dev.readonmob.reader.NotesFilterState
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.RoundEndTabs
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.sectionRow
import dev.readonmob.reader.solidRoundEnd

/** The tabs and the filter button stand just above the bottom bar. The button stands on the side of the reader's thumb. */
@Composable
internal fun NotesHeader(
    filter: NotesFilterState,
    enabled: Boolean,
    onMode: (NotesFilterMode) -> Unit,
    onOpenFilter: () -> Unit,
    filterButton: Modifier,
) {
    val leftHanded = LocalLeftHanded.current
    val button = @Composable { FilterButton(filter.isFiltered, onOpenFilter, filterButton, enabled = enabled || filter.isFiltered) }
    Row(
        Modifier.fillMaxWidth().sectionRow().padding(start = if (leftHanded) 13.dp else 22.dp, end = if (leftHanded) 22.dp else 13.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (leftHanded) button()
        NotesModes(filter.mode, onMode, Modifier.weight(1f))
        if (!leftHanded) button()
    }
}

/** Blue while a filter is on. */
@Composable
internal fun FilterButton(
    on: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: String = stringResource(if (on) R.string.notes_filter_on else R.string.notes_filter),
) {
    val colors = MaterialTheme.colorScheme
    Box(contentAlignment = Alignment.Center) {
        if (on) Box(Modifier.size(46.dp, 40.dp).solidRoundEnd(colors.primary))
        ReaderIconButton(
            icon = ReaderIcon.FILTER,
            contentDescription = label,
            onClick = onClick,
            modifier = modifier,
            tint = if (on) colors.onPrimary else colors.onSurface,
            enabled = enabled,
            iconSize = 26.dp,
        )
    }
}

/** All, Starred and Highlights. */
@Composable
internal fun NotesModes(mode: NotesFilterMode, onMode: (NotesFilterMode) -> Unit, modifier: Modifier) = RoundEndTabs(
    tabs = listOf(
        NotesFilterMode.ALL to stringResource(R.string.notes_filter_all),
        NotesFilterMode.STARRED to stringResource(R.string.notes_filter_starred),
        NotesFilterMode.HIGHLIGHTS to stringResource(R.string.notes_filter_highlights),
    ),
    selected = mode,
    onSelect = onMode,
    modifier = modifier,
    small = true,
    wrap = true,
)

/** Names the filter above the slips, or above the results of a search. */
@Composable
internal fun FilterRow(filter: NotesFilterState, list: NotesList, inSearch: Boolean = false, onClear: () -> Unit) {
    val title = filter.selectedBookId?.let(list::titleOf)
    val category = filter.selectedBookId?.let(list::categoriesOf)?.firstOrNull { it.id == filter.selectedCategoryId }
    val style = ReaderType.ui(fontSize = 16.sp, lineHeight = 22.sp).fullLines()
    val ink = MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 17.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlowRow(Modifier.weight(1f), itemVerticalAlignment = Alignment.CenterVertically) {
            if (category != null) CategoryLabel(category, Modifier.padding(end = 12.dp))
            // In Notes the tabs say which of the three is on.
            val mode = when (filter.mode.takeIf { inSearch }) {
                NotesFilterMode.STARRED -> stringResource(R.string.notes_filter_starred)
                NotesFilterMode.HIGHLIGHTS -> stringResource(R.string.notes_filter_highlights)
                else -> null
            }
            val quotes = listOfNotNull(mode, if (filter.quotesOnly) stringResource(R.string.notes_filter_quotes) else null).joinToString(", ")
            val words = when {
                title == null -> quotes
                quotes.isNotEmpty() -> quotes + " " + stringResource(R.string.notes_filter_in, title)
                category != null -> stringResource(R.string.notes_filter_in, title)
                else -> stringResource(R.string.notes_filter_only_book, title)
            }
            Text(words, color = ink, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        WordButton(
            label = stringResource(R.string.notes_filter_clear),
            onClick = onClear,
            modifier = Modifier.padding(start = 12.dp),
            style = ReaderType.title(fontSize = 16.sp, lineHeight = 22.sp),
            contentAlignment = Alignment.CenterEnd,
        )
    }
}
