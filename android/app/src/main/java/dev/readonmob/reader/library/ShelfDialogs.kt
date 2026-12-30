package dev.readonmob.reader.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderAlertDialog
import dev.readonmob.reader.TextPromptDialog

@Composable
internal fun ShelfRenameDialog(
    currentName: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    nameIsUsed: (String) -> Boolean,
) {
    TextPromptDialog(
        title = stringResource(R.string.library_rename_shelf),
        label = stringResource(R.string.library_shelf_name_hint),
        initialValue = currentName,
        onDismiss = onDismiss,
        onSave = onSave,
        nameIsUsed = nameIsUsed,
    )
}

@Composable
internal fun ShelfDeleteDialog(
    shelfName: String,
    bookCount: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val message = if (bookCount <= 0) {
        stringResource(R.string.library_shelf_delete_empty_message)
    } else {
        pluralStringResource(R.plurals.library_shelf_delete_books_message, bookCount, bookCount)
    }
    ReaderAlertDialog(
        title = stringResource(R.string.library_shelf_delete_title, shelfName),
        onDismiss = onDismiss,
        confirmLabel = stringResource(R.string.library_delete_shelf),
        onConfirm = onConfirm,
        dismissLabel = stringResource(R.string.reader_cancel),
        destructive = true,
    ) { Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}
