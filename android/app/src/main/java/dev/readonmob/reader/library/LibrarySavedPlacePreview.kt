package dev.readonmob.reader.library

import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.PrimaryWideButton
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.YourPlaceTriangle

private const val SAVED_PLACE_REVEAL_MS = 160

@Composable
internal fun rememberPreviewRevealDurationMs(): Int {
    val context = LocalContext.current
    val reducedMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
    return if (reducedMotion) 0 else SAVED_PLACE_REVEAL_MS
}

@Composable
internal fun SavedPlacePreviewPanel(
    place: ExpandedPlace?,
    onResume: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                MaterialTheme.colorScheme.surfaceContainer,
                RoundedCornerShape(ReaderTokens.Spacing.panelRadius),
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val snippet = place?.snippet
        if (snippet != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                YourPlaceTriangle()
                Text(
                    text = stringResource(R.string.reader_your_place_chapter, snippet.chapterNumber),
                    style = ReaderType.ui(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = snippet.excerpt,
                style = ReaderType.book(fontSize = 20.sp, lineHeight = 29.sp),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Text(
                text = stringResource(if (place == null) R.string.library_saved_place_loading else R.string.reader_content_unavailable),
                style = ReaderType.ui(fontSize = 14.sp, lineHeight = 20.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        PrimaryWideButton(
            label = stringResource(R.string.book_page_resume),
            onClick = onResume,
        )
    }
}

@Composable
internal fun BookOverflowMenu(
    bookTitle: String,
    onDetails: () -> Unit,
    onAssignShelves: (() -> Unit)?,
    onReread: (() -> Unit)?,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        ReaderIconButton(
            icon = ReaderIcon.MORE,
            contentDescription = stringResource(R.string.library_more_for, bookTitle),
            onClick = { expanded = true },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.books_about)) },
                onClick = { expanded = false; onDetails() },
            )
            onAssignShelves?.let { action ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.library_assign_shelves)) },
                    onClick = { expanded = false; action() },
                )
            }
            onReread?.let { action ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.book_page_reread)) },
                    onClick = { expanded = false; action() },
                )
            }
        }
    }
}
