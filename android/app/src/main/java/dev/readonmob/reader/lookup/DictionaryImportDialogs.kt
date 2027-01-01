package dev.readonmob.reader.lookup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.IgnoreTouchesUnderOtherApps
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderAlertDialog
import dev.readonmob.reader.backup.SettingsSummaryFormat
import java.util.Locale

@Composable
internal fun DictionaryImportPreviewDialog(
    preview: DictionaryImportPreview,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val canConfirm = !busy && !preview.conflictsWithBuiltIn && !preview.insufficientStorage &&
        preview.format != DictionaryImportFormat.UNKNOWN

    val replacing = preview.replacesEdition != null
    ReaderAlertDialog(
        title = stringResource(
            if (replacing) R.string.settings_dict_preview_replace_title else R.string.settings_dict_preview_title,
        ),
        onDismiss = onDismiss,
        confirmLabel = stringResource(
            if (replacing) R.string.settings_dict_confirm_replace else R.string.settings_dict_confirm_install,
        ),
        onConfirm = onConfirm,
        dismissLabel = stringResource(R.string.reader_cancel),
        enabled = canConfirm,
    ) {
        IgnoreTouchesUnderOtherApps()
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val name = preview.displayName ?: preview.fileName
            DictionaryPreviewFact(stringResource(R.string.settings_dict_preview_name), name)
            val locale = LocalConfiguration.current.locales[0]
            preview.language?.let { code ->
                val language = Locale.forLanguageTag(code).getDisplayLanguage(locale)
                if (language.isNotBlank() && !language.equals(code, ignoreCase = true) &&
                    !language.equals(name, ignoreCase = true)
                ) {
                    DictionaryPreviewFact(stringResource(R.string.settings_dict_preview_language), language)
                }
            }
            preview.entryCount?.let { count ->
                DictionaryPreviewFact(
                    stringResource(R.string.settings_dict_preview_entry_label),
                    SettingsSummaryFormat.formatEntryCount(count),
                )
            }
            formatEditionBytes(preview.estimatedInstalledBytes ?: 0L)?.let { size ->
                DictionaryPreviewFact(stringResource(R.string.settings_dict_preview_size_label), size)
            }
            preview.replacesEdition?.let { existing ->
                Text(
                    text = stringResource(R.string.settings_dict_preview_replaces, existing.displayName),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.primary,
                )
            }
            if (preview.conflictsWithBuiltIn) {
                Text(
                    text = stringResource(R.string.settings_dict_preview_builtin_conflict),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.error,
                )
            } else if (preview.insufficientStorage) {
                Text(
                    text = stringResource(R.string.settings_dict_preview_low_space),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.error,
                )
            } else if (preview.format == DictionaryImportFormat.UNKNOWN) {
                Text(
                    text = stringResource(R.string.settings_dict_preview_unsupported),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.error,
                )
            }
        }
    }
}

@Composable
private fun DictionaryPreviewFact(label: String, value: String) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
        Text(
            value,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
internal fun DictionaryRemoveConfirmDialog(
    pack: DictionaryPackInfo,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sizeSuffix = formatEditionBytes(pack.installedSizeBytes)?.let { " ($it)" }.orEmpty()
    ReaderAlertDialog(
        title = stringResource(R.string.settings_dict_remove_title),
        onDismiss = onDismiss,
        confirmLabel = stringResource(R.string.settings_dict_confirm_remove),
        onConfirm = onConfirm,
        dismissLabel = stringResource(R.string.reader_cancel),
        destructive = true,
    ) {
        IgnoreTouchesUnderOtherApps()
        Text(
            text = stringResource(R.string.settings_dict_remove_body, "${pack.displayName}$sizeSuffix"),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
