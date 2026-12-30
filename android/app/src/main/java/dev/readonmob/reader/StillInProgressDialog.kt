package dev.readonmob.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Shown when the reader marks a book as finished too early. A finished book opens the placing screen instead. */
@Composable
internal fun StillInProgressDialog(
    bookTitle: String,
    onDismiss: () -> Unit,
) {
    FeelOnce { notPossible() }
    val colors = MaterialTheme.colorScheme
    ReaderAlertDialog(
        title = stringResource(R.string.reader_not_finished_title),
        onDismiss = onDismiss,
        confirmLabel = stringResource(R.string.reader_keep_reading),
        onConfirm = onDismiss,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (bookTitle.isNotBlank()) {
                Text(
                    text = bookTitle,
                    style = ReaderType.title(fontSize = 16.sp, lineHeight = 22.sp),
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = stringResource(R.string.completion_not_yet_guidance),
                style = ReaderType.ui(fontSize = 15.sp, lineHeight = 22.sp),
                color = colors.onSurface,
            )
        }
    }
}
