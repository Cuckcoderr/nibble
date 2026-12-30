package dev.readonmob.reader.notes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.MainButton
import dev.readonmob.reader.R
import dev.readonmob.reader.TextPromptDialog
import dev.readonmob.reader.data.JournalSectionEntity
import dev.readonmob.reader.dialogRoom

@Composable
internal fun SendToJournalDialog(
    sections: List<JournalSectionEntity>,
    onCreateSection: (String) -> Unit,
    onDismiss: () -> Unit,
    onSend: (sectionId: String, reflection: String) -> Unit,
) {
    var selectedSectionId by rememberSaveable(sections) { mutableStateOf(sections.firstOrNull()?.id) }
    val reflection = rememberTextFieldState()
    var showCreateSection by rememberSaveable { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.dialogRoom(),
        title = { Text(stringResource(R.string.notes_send_to_journal)) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.journal_choose_section), style = MaterialTheme.typography.labelMedium)
                if (sections.isEmpty()) {
                    Text(stringResource(R.string.journal_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        sections.forEach { s ->
                            FilterChip(selectedSectionId == s.id, { selectedSectionId = s.id }, { Text(s.title) })
                        }
                    }
                }
                TextButton(onClick = { showCreateSection = true }) { Text(stringResource(R.string.journal_new_section)) }
                OutlinedTextField(
                    state = reflection,
                    modifier = Modifier.fillMaxWidth(),
                    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 2, maxHeightInLines = 4),
                    label = { Text(stringResource(R.string.journal_reflection_optional_hint)) },
                )
            }
        },
        confirmButton = {
            val target = selectedSectionId
            MainButton(enabled = target != null, onClick = { target?.let { onSend(it, reflection.text.toString().trim()) } }) {
                Text(stringResource(R.string.notes_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.reader_cancel)) } },
    )

    if (showCreateSection) {
        TextPromptDialog(
            title = stringResource(R.string.journal_new_section),
            label = stringResource(R.string.journal_section_title_hint),
            onDismiss = { showCreateSection = false },
            onSave = { showCreateSection = false; onCreateSection(it) },
        )
    }
}
