package dev.readonmob.reader.notes

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconMark
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.SlipColors
import dev.readonmob.reader.data.HighlightMarker

/** The colored passage while writing (09-journal-write.jpg) and in the list of notes to add. */
@Composable
internal fun JournalPassageSlip(
    excerpt: String?,
    bookTitle: String?,
    marker: HighlightMarker = HighlightMarker.SKY,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    note: String? = null,
    /** In a list, long words end after some lines. */
    cut: Boolean = false,
    selected: Boolean = false,
) {
    val slip = slipColors(marker)
    val tap = when {
        onClick == null -> Modifier
        selected -> Modifier.selectable(true, role = Role.Button, onClick = onClick)
        else -> Modifier.clickable(role = Role.Button, onClick = onClick)
    }
    val ring = if (selected) {
        Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp, SLIP_CORNER, 4.dp, 4.dp))
    } else Modifier
    Column(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind { slip(slip, SLIP_CORNER) }
            .then(ring)
            .then(tap)
            // Static Literata on Android has slightly tighter sidebearings than web opsz=18; 24 dp + 0.25 sp letter spacing matches approved breaks and widths.
            .padding(start = 16.dp, top = 12.dp, end = 24.dp, bottom = 14.dp),
    ) {
        if (!excerpt.isNullOrBlank()) Text(excerpt, style = slipPassageStyle(slip), maxLines = if (cut) 4 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
        if (!note.isNullOrBlank()) {
            Text(
                text = note,
                modifier = Modifier.padding(top = if (excerpt.isNullOrBlank()) 0.dp else 8.dp),
                style = ReaderType.ui(fontSize = 15.sp, lineHeight = 22.sp).fullLines(),
                color = slip.text,
                maxLines = if (cut) 6 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!bookTitle.isNullOrBlank()) {
            if (!excerpt.isNullOrBlank() || !note.isNullOrBlank()) Spacer(Modifier.height(4.dp))
            SlipBookTitle(bookTitle, slip)
        }
    }
}

/** The passage, the reader's note under it and the book on one slip in the color of the note. A tap opens the book there. */
@Composable
internal fun JournalEntrySlip(entry: JournalEntryCard, onOpen: (() -> Unit)?, modifier: Modifier = Modifier) {
    val slip = slipColors(entry.marker)
    val passage = entry.excerpt?.takeIf { it.isNotBlank() }
    val note = entry.linkedNoteBody?.takeIf { it.isNotBlank() }
    val tap = if (onOpen == null) Modifier else Modifier.clickable(
        role = Role.Button,
        onClickLabel = stringResource(R.string.journal_open_source),
        onClick = onOpen,
    )
    Column(
        modifier
            .fillMaxWidth()
            .drawBehind { slip(slip, SLIP_CORNER) }
            .then(tap)
            .padding(start = 16.dp, top = 12.dp, end = 19.dp, bottom = 16.dp),
    ) {
        if (passage != null) Text(passage, Modifier.padding(end = 5.dp), style = slipPassageStyle(slip))
        if (note != null) {
            Text(
                text = note,
                modifier = Modifier.padding(top = if (passage != null) 8.dp else 0.dp, end = 5.dp),
                style = ReaderType.ui(fontSize = 15.sp, lineHeight = 22.sp).fullLines(),
                color = slip.text,
            )
        }
        if (entry.bookTitle != null) {
            Row(
                Modifier.padding(top = if (passage != null || note != null) 9.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SlipBookTitle(entry.bookTitle, slip, Modifier.weight(1f))
                if (onOpen != null) ReaderIconMark(ReaderIcon.PREVIOUS, Modifier.rotate(180f), slip.text)
            }
        }
    }
}

private val SLIP_CORNER = 28.dp

@Composable
private fun slipColors(marker: HighlightMarker): SlipColors =
    ReaderTokens.slip(marker, dark = MaterialTheme.colorScheme.background.luminance() < 0.5f)

@Composable
private fun slipPassageStyle(slip: SlipColors) =
    ReaderType.book(fontSize = 18.sp, lineHeight = 27.sp, color = slip.text).copy(letterSpacing = 0.25.sp).fullLines()

@Composable
private fun SlipBookTitle(title: String, slip: SlipColors, modifier: Modifier = Modifier) {
    Text(
        text = title,
        modifier = modifier,
        style = ReaderType.title(fontSize = 15.sp, lineHeight = 21.sp).fullLines(),
        color = slip.text,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}
