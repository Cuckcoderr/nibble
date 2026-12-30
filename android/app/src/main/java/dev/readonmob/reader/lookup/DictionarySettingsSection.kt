package dev.readonmob.reader.lookup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.backup.SettingsSummaryFormat
import dev.readonmob.reader.profile.fact

@Composable
internal fun DictionarySettingsSection(
    dictionaryPacks: List<DictionaryPackInfo>,
    importing: Boolean,
    statusMessage: String?,
    onImportClick: () -> Unit,
    onCancelImport: () -> Unit,
    onRemovePack: (DictionaryPackInfo) -> Unit,
    onViewCredits: ((DictionaryPackInfo) -> Unit)? = null,
    onRepairBuiltIn: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val quiet = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp).fullLines()
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            text = stringResource(R.string.settings_dict_offline_note),
            style = quiet,
            color = colors.fact,
        )
        if (dictionaryPacks.any { !it.builtIn }) {
            Text(
                text = stringResource(R.string.settings_dict_section_note),
                style = quiet,
                color = colors.fact,
            )
        }
        dictionaryPacks.forEach { pack ->
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (pack.builtIn) pack.languageName else pack.displayName,
                            style = ReaderType.title(fontSize = 18.sp, lineHeight = 25.sp).fullLines(),
                            color = colors.onSurface,
                        )
                        val entries = entriesText(LocalResources.current, pack.entryCount)
                        val baseSummary = stringResource(
                            if (pack.builtIn) R.string.settings_dict_builtin else R.string.settings_dict_entries,
                            entries,
                        )
                        val sizePart = formatEditionBytes(pack.installedSizeBytes)
                        val statusSuffix = when (pack.status) {
                            DictionaryEditionStatus.INSTALLING -> stringResource(R.string.settings_dict_status_installing)
                            DictionaryEditionStatus.NEEDS_REPAIR -> stringResource(R.string.settings_dict_status_needs_repair)
                            DictionaryEditionStatus.ERROR -> stringResource(R.string.settings_dict_status_error)
                            DictionaryEditionStatus.READY, DictionaryEditionStatus.PENDING_INSTALL -> null
                        }
                        val subtitle = listOfNotNull(baseSummary, sizePart, statusSuffix).joinToString(", ")
                        Text(
                            text = subtitle,
                            style = quiet,
                            color = if (pack.status == DictionaryEditionStatus.NEEDS_REPAIR || pack.status == DictionaryEditionStatus.ERROR) {
                                colors.error
                            } else {
                                colors.fact
                            },
                        )
                    }
                    if (!pack.builtIn) {
                        WordButton(
                            label = stringResource(R.string.settings_dict_confirm_remove),
                            onClick = { onRemovePack(pack) },
                            modifier = Modifier.padding(start = 16.dp),
                            color = colors.error,
                            enabled = !importing,
                        )
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (onViewCredits != null && pack.format == DictionaryEditionFormat.SQLITE_INDEX) {
                        WordButton(
                            label = stringResource(R.string.dict_credits_action),
                            onClick = { onViewCredits(pack) },
                            color = colors.primary,
                        )
                    }
                    if (pack.builtIn && onRepairBuiltIn != null &&
                        (pack.status == DictionaryEditionStatus.NEEDS_REPAIR || pack.status == DictionaryEditionStatus.ERROR)
                    ) {
                        WordButton(
                            label = stringResource(R.string.dict_repair_action),
                            onClick = onRepairBuiltIn,
                            color = colors.primary,
                            enabled = !importing,
                        )
                    }
                }
            }
        }
        if (importing) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.primary)
                Text(
                    text = stringResource(R.string.settings_dict_importing),
                    style = quiet,
                    color = colors.fact,
                    modifier = Modifier.weight(1f),
                )
                WordButton(
                    label = stringResource(R.string.reader_cancel),
                    onClick = onCancelImport,
                    color = colors.primary,
                )
            }
        } else {
            WordButton(
                label = stringResource(R.string.settings_import_dictionary),
                onClick = onImportClick,
                color = colors.primary,
            )
        }
        statusMessage?.let { msg ->
            Text(
                text = msg,
                style = quiet,
                color = colors.fact,
            )
        }
    }
}

/** The size of an edition, written as in Backup. */
internal fun formatEditionBytes(bytes: Long): String? = SettingsSummaryFormat.formatEpubBytes(bytes)
