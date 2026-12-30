package dev.readonmob.reader.notes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.FocusedItemSurface
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.TappedViews
import dev.readonmob.reader.appearance.ReadingFont
import dev.readonmob.reader.appearance.ReadingFonts
import dev.readonmob.reader.profile.fact
import java.time.LocalDate

/** Actions reported while reading a single journal entry. */
internal data class JournalEntryReaderActions(
    val onBack: () -> Unit,
    val onSelectEntry: (Int) -> Unit,
    val onEdit: (JournalEntryCard) -> Unit,
    val onDelete: (JournalEntryCard) -> Unit,
    val onOpenSource: (String, Int) -> Unit,
)

/**
 * One entry of a journal book. A tap on its words or on the empty page under them opens it for writing. The two arrows and TalkBack's actions lead to the entries beside it. The bin deletes
 * at once, because the page around this one offers Undo.
 */
@Composable
internal fun JournalEntryReaderScreen(
    book: JournalBookCard,
    currentIndex: Int,
    actions: JournalEntryReaderActions,
    contentPadding: PaddingValues = PaddingValues(),
    backLabel: String = book.name,
    focusedEntryId: String? = null,
    startScroll: Int = 0,
    onScrolled: (entryId: String, place: Int) -> Unit = { _, _ -> },
    nowYear: Int = LocalDate.now().year,
    modifier: Modifier = Modifier,
) {
    val entries = book.entries
    val index = currentIndex.coerceIn(0, (entries.size - 1).coerceAtLeast(0))
    val entry = entries.getOrNull(index)
    val prevLabel = stringResource(R.string.diary_previous)
    val nextLabel = stringResource(R.string.diary_next)
    BackHandler(onBack = actions.onBack)

    Column(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(contentPadding),
    ) {
        JournalTopBar(
            startLabel = backLabel,
            onStart = actions.onBack,
            statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
            actionLabel = stringResource(R.string.diary_back),
        ) {
            if (entry != null) {
                ReaderIconButton(
                    icon = ReaderIcon.BIN,
                    contentDescription = stringResource(R.string.diary_delete_entry),
                    onClick = { actions.onDelete(entry) },
                    modifier = Modifier.offset(x = 16.dp),
                    iconSize = 24.dp,
                )
            }
        }
        if (entry == null) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(28.dp), contentAlignment = Alignment.CenterStart) {
                Text(
                    text = stringResource(R.string.journal_section_empty),
                    style = ReaderType.ui(fontSize = 16.sp, lineHeight = 24.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            TappedViews(
                current = entry.id,
                modifier = Modifier.weight(1f).semantics {
                    customActions = buildList {
                        if (index > 0) add(CustomAccessibilityAction(prevLabel) { actions.onSelectEntry(index - 1); true })
                        if (index < entries.lastIndex) add(CustomAccessibilityAction(nextLabel) { actions.onSelectEntry(index + 1); true })
                    }
                },
            ) { id, isActive ->
                val at = entries.indexOfFirst { it.id == id }
                // A deleted entry can still be on its way out.
                if (at >= 0) EntryPage(book, at, isActive, actions, focusedEntryId == id, if (isActive) startScroll else 0, onScrolled, nowYear)
            }
        }
    }
}

@Composable
private fun EntryPage(
    book: JournalBookCard,
    index: Int,
    isActive: Boolean,
    actions: JournalEntryReaderActions,
    focused: Boolean,
    startScroll: Int,
    onScrolled: (entryId: String, place: Int) -> Unit,
    nowYear: Int,
) {
    val entry = book.entries[index]
    val scroll = rememberScrollState(startScroll)
    val latestScrolled by rememberUpdatedState(onScrolled)
    LaunchedEffect(entry.id, scroll, isActive) {
        if (isActive) snapshotFlow { scroll.isScrollInProgress }.collect { moving -> if (!moving) latestScrolled(entry.id, scroll.value) }
    }
    Column(Modifier.fillMaxSize()) {
        // It stays in place, so the arrows are there at the end of a long entry too.
        EntryDateRow(book, index, nowYear, actions.onSelectEntry)
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                // The words and the empty page under them. The passage above them opens its book.
                .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = stringResource(R.string.diary_edit)) { actions.onEdit(entry) }
                .verticalScroll(scroll)
                .padding(start = 28.dp, end = 28.dp, top = 8.dp, bottom = 28.dp),
        ) {
            FocusedItemSurface(focused, stringResource(R.string.search_matched_entry)) {
                Column(verticalArrangement = Arrangement.spacedBy(28.dp)) {
                    if (entry.isLinked) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            val bookId = entry.bookId
                            val startWord = entry.startWord
                            val open = if (bookId != null && startWord != null) ({ actions.onOpenSource(bookId, startWord) }) else null
                            if (!entry.excerpt.isNullOrBlank() || !entry.linkedNoteBody.isNullOrBlank() || entry.bookTitle != null) JournalEntrySlip(entry, open)
                            if (entry.isOrphanedLink) {
                                Text(
                                    text = stringResource(R.string.journal_original_note_removed),
                                    style = ReaderType.ui(fontSize = 14.sp, lineHeight = 20.sp).fullLines(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    if (entry.reflection.isNotBlank()) JournalReaderProse(entry.reflection)
                }
            }
        }
    }
}

/** The day, and where the entry stands in its book between the arrows to the ones beside it. A long day takes a second line. */
@Composable
private fun EntryDateRow(book: JournalBookCard, index: Int, nowYear: Int, onSelect: (Int) -> Unit) {
    val quiet = MaterialTheme.colorScheme.fact
    val date = JournalDates.writeHeaderDate(book.entries[index].createdAtMillis, nowYear = nowYear)
    val position = stringResource(R.string.diary_position, book.name, index + 1, book.entries.size)
    val leftHanded = LocalLeftHanded.current
    Row(
        modifier = Modifier.fillMaxWidth()
            .padding(start = if (leftHanded) 8.dp else 28.dp, end = if (leftHanded) 28.dp else 8.dp, top = 1.dp)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leftHanded) EntryNavigation(book, index, onSelect)
        Text(
            text = date,
            textAlign = if (leftHanded) TextAlign.End else TextAlign.Start,
            style = ReaderType.ui(fontSize = 16.sp, lineHeight = 22.sp).fullLines(),
            color = quiet,
            modifier = Modifier.weight(1f).semantics {
                heading()
                contentDescription = "$date, $position"
            },
        )
        if (!leftHanded) EntryNavigation(book, index, onSelect)
    }
}

@Composable
private fun EntryNavigation(book: JournalBookCard, index: Int, onSelect: (Int) -> Unit) {
    val quiet = MaterialTheme.colorScheme.fact
    Row(verticalAlignment = Alignment.CenterVertically) {
        EntryArrow(R.string.diary_previous, (index - 1).takeIf { it >= 0 }, onSelect)
        Text(
            text = stringResource(R.string.journal_entry_position_short, index + 1, book.entries.size),
            style = ReaderType.ui(fontSize = 15.sp, lineHeight = 22.sp, fontFeatureSettings = "tnum").fullLines(),
            color = quiet,
            maxLines = 1,
            modifier = Modifier.clearAndSetSemantics { },
        )
        EntryArrow(R.string.diary_next, (index + 1).takeIf { it < book.entries.size }, onSelect, Modifier.rotate(180f))
    }
}

@Composable
private fun EntryArrow(name: Int, to: Int?, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    ReaderIconButton(
        icon = ReaderIcon.PREVIOUS,
        contentDescription = stringResource(name),
        onClick = { to?.let(onSelect) },
        modifier = modifier,
        enabled = to != null,
    )
}

@Composable
private fun JournalReaderProse(text: String) {
    Text(
        text = text,
        modifier = Modifier.fillMaxWidth(),
        style = ReaderType.ui(
            fontSize = 21.sp,
            lineHeight = 32.sp,
            fontFamily = ReadingFonts.fontFamily(ReadingFont.LITERATA),
            color = MaterialTheme.colorScheme.onSurface,
        ).fullLines(),
    )
}
