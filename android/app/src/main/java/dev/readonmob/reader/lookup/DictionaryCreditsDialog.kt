package dev.readonmob.reader.lookup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.ActionTextButton
import dev.readonmob.reader.HairlineDivider
import dev.readonmob.reader.R
import dev.readonmob.reader.dialogRoom

@Composable
internal fun DictionaryCreditsDialog(
    title: String,
    credits: DictionaryCreditsText?,
    provenance: DictionaryEditionProvenance?,
    onDismiss: () -> Unit,
) {
    var showFullLicense by rememberSaveable(title) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.dialogRoom(),
        title = {
            Text(
                text = title.ifBlank { stringResource(R.string.dict_credits_title) },
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                provenance?.let { prov ->
                    if (prov.requiredNotice.isNotBlank()) {
                        Text(
                            text = prov.requiredNotice,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurface,
                        )
                    }
                    val metaLines = buildList {
                        if (prov.sourceName.isNotBlank()) add(stringResource(R.string.dict_credits_source, prov.sourceName))
                        if (prov.dumpDate.isNotBlank()) add(stringResource(R.string.dict_credits_dump_date, prov.dumpDate))
                        if (prov.licenseName.isNotBlank()) {
                            add(stringResource(R.string.dict_credits_license, "${prov.licenseName} (${prov.licenseSpdx})"))
                        }
                    }
                    metaLines.forEach { line ->
                        Text(line, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
                if (credits != null && credits.creditsMarkdown.isNotBlank()) {
                    HairlineDivider()
                    Text(
                        text = remember(credits) { plainCredits(credits.creditsMarkdown.trim()) },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                if (credits != null && credits.licenseText.isNotBlank()) {
                    ActionTextButton(
                        label = stringResource(
                            if (showFullLicense) R.string.dict_credits_hide_license else R.string.dict_credits_show_license,
                        ),
                        onClick = { showFullLicense = !showFullLicense },
                    )
                    if (showFullLicense) {
                        Text(
                            text = credits.licenseText.trim(),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                if (credits == null && provenance == null) {
                    Text(
                        text = stringResource(R.string.dict_credits_unavailable),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.reader_close))
            }
        },
    )
}
