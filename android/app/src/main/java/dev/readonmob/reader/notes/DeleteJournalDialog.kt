package dev.readonmob.reader.notes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import dev.readonmob.reader.PANEL_SCRIM_ALPHA
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.ReaderType
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.R
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.dialogRoom

/** Deletes one journal. One with entries asks whether they move to another journal or go with it. */
@Composable
internal fun DeleteJournalDialog(
    removing: JournalBookCard,
    others: List<JournalBookCard>,
    onDelete: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val leftHanded = LocalLeftHanded.current
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.dialogRoom().fillMaxWidth(),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        shape = if (leftHanded) AbsoluteRoundedCornerShape(46.dp, 5.dp, 5.dp, 5.dp)
            else AbsoluteRoundedCornerShape(5.dp, 46.dp, 5.dp, 5.dp),
        containerColor = colors.surfaceContainer,
        title = {
            Text(stringResource(R.string.diary_delete, removing.name), color = colors.onSurface,
                style = ReaderType.title(fontSize = 20.sp, lineHeight = 26.sp))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (removing.entryCount == 0) {
                    Text(stringResource(R.string.journal_delete_empty_book))
                } else {
                    val warning = if (others.isEmpty()) R.plurals.journal_delete_count_only else R.plurals.diary_delete_count
                    Text(pluralStringResource(warning, removing.entryCount, removing.entryCount))
                    if (others.isNotEmpty()) {
                        others.forEach { target ->
                            WordButton(
                                label = stringResource(R.string.journal_move_entries_to, target.name),
                                onClick = { onDelete(target.sectionId) },
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            DisposableEffect(window) {
                window?.setDimAmount(PANEL_SCRIM_ALPHA)
                onDispose {}
            }
            val delete = stringResource(if (removing.entryCount > 0) R.string.journal_delete_only else R.string.notes_delete)
            val cancel = stringResource(R.string.reader_cancel)
            val style = ReaderType.title(fontSize = 16.sp, lineHeight = 22.sp)
            val measurer = rememberTextMeasurer()
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val gap = 16.dp
                val width = measurer.measure(delete, style).size.width + measurer.measure(cancel, style).size.width
                val stacked = width > with(LocalDensity.current) { (maxWidth - gap).roundToPx() }
                val align = if (leftHanded) Alignment.Start else Alignment.End
                val removeButton: @Composable () -> Unit = {
                    WordButton(delete, { onDelete(null) }, color = colors.error, style = style)
                }
                val cancelButton: @Composable () -> Unit = { WordButton(cancel, onDismiss, style = style) }
                if (stacked) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = align) {
                        removeButton()
                        cancelButton()
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap, align),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (!leftHanded) cancelButton()
                        removeButton()
                        if (leftHanded) cancelButton()
                    }
                }
            }
        },
    )
}
