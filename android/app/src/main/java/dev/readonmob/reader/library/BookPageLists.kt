package dev.readonmob.reader.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.notes.HighlightExcerpts
import dev.readonmob.reader.notes.passageOf
import dev.readonmob.reader.text.ReaderHighlightPalette
import java.io.File

private val SlipShape = RoundedCornerShape(4.dp)

/** One marked passage on a slip in the color of its mark, with the note under it. A tap opens the passage. */
@Composable
internal fun MarkSlip(
    mark: BookMark,
    indexDirectory: File?,
    excerpts: HighlightExcerpts,
    read: MutableMap<String, String>,
    marker: HighlightMarker?,
    onOpen: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val ink = marker?.let { ReaderHighlightPalette.visualFor(it, darkTheme = colors.background.luminance() < 0.5f) }
    // The words come from the book itself, so they are read only when the slip is on the screen.
    // [read] holds words from before, which may be cut or old, so they stand only until the book has been read.
    val own = mark.note?.excerpt?.takeIf { it.isNotBlank() }
    val words by produceState(own ?: read[mark.id], mark, indexDirectory) {
        if (own == null && mark.parts.isNotEmpty() && indexDirectory != null) {
            value = passageOf(mark.parts) { excerpts.read(indexDirectory, it) }.also { read[mark.id] = it }
        }
    }
    val edge = ink?.underline ?: colors.outline
    Slip(
        onOpen = onOpen,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.background(ink?.fill ?: colors.surfaceContainer)
            .drawBehind { drawRect(edge, Offset(0f, size.height - 3.dp.toPx()), Size(size.width, 3.dp.toPx())) },
    ) {
        val passage = words
        when {
            passage == null -> if (mark.highlight != null) Quiet(stringResource(R.string.notes_highlight_loading), 16, 23)
            passage.isEmpty() -> Quiet(stringResource(R.string.notes_highlight_missing), 16, 23)
            else -> BookWords(passage)
        }
        mark.note?.body?.takeIf { it.isNotBlank() }?.let { Text(it, color = colors.onSurface, style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp)) }
    }
}

@Composable
internal fun SavedWordRow(word: VocabularyEntity, onOpen: (() -> Unit)?) {
    Slip(onOpen, Modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
        Text(word.word, color = MaterialTheme.colorScheme.onSurface, style = ReaderType.book(fontSize = 20.sp, lineHeight = 28.sp))
        Text(
            word.definition, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 4, overflow = TextOverflow.Ellipsis,
            style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp),
        )
    }
}

@Composable
internal fun JournalPageRow(page: JournalEntryEntity, onOpen: (() -> Unit)?) {
    Slip(onOpen, Modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
        page.excerpt?.takeIf { it.isNotBlank() }?.let { BookWords(it) }
        if (page.reflection.isNotBlank()) {
            Text(page.reflection, color = MaterialTheme.colorScheme.onSurface, style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp))
        }
    }
}

/** The passage at the saved place. */
@Composable
internal fun SavedPlaceWords(words: String) {
    Slip(null, Modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
        Quiet(stringResource(R.string.book_page_your_place), 16, 23)
        BookWords(words)
    }
}

@Composable
private fun BookWords(text: String) =
    Text(text, color = MaterialTheme.colorScheme.onSurface, style = ReaderType.book(fontSize = 18.sp, lineHeight = 27.sp))

@Composable
private fun Slip(onOpen: (() -> Unit)?, modifier: Modifier, shape: Shape = SlipShape, content: @Composable () -> Unit) {
    val label = stringResource(R.string.notes_open_passage)
    Column(
        Modifier
            .padding(start = 28.dp, end = 28.dp, bottom = 10.dp)
            .fillMaxWidth()
            .clip(shape)
            .then(modifier)
            .then(if (onOpen != null) Modifier.clickable(role = Role.Button, onClickLabel = label, onClick = onOpen) else Modifier)
            .semantics(mergeDescendants = true) {}
            .heightIn(min = 48.dp)
            .padding(start = 16.dp, end = 22.dp, top = 10.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}
