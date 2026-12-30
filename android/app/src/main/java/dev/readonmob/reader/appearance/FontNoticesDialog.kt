package dev.readonmob.reader.appearance

import android.content.res.AssetManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.dialogRoom
import dev.readonmob.reader.text.LOW_WINDOW
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class FontNoticesBundle(
    val summary: String,
    val literataLicense: String,
    val literataAuthors: String,
    val atkinsonLicense: String,
    val atkinsonAuthors: String,
    val rubikLicense: String,
    val rubikAuthors: String,
)

internal object FontNoticesLoader {
    private const val DIR = "font_notices"

    fun load(assets: AssetManager): FontNoticesBundle = FontNoticesBundle(
        summary = readAsset(assets, "$DIR/font_notices.txt"),
        literataLicense = readAsset(assets, "$DIR/literata_ofl.txt"),
        literataAuthors = readAsset(assets, "$DIR/literata_authors.txt"),
        atkinsonLicense = readAsset(assets, "$DIR/atkinson_hyperlegible_next_ofl.txt"),
        atkinsonAuthors = readAsset(assets, "$DIR/atkinson_hyperlegible_next_authors.txt"),
        rubikLicense = readAsset(assets, "$DIR/rubik_ofl.txt"),
        rubikAuthors = readAsset(assets, "$DIR/rubik_authors.txt"),
    )

    private fun readAsset(assets: AssetManager, path: String): String = runCatching {
        assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText().trim() }
    }.getOrDefault("")
}

private enum class NoticeSection(val labelRes: Int) {
    SUMMARY(R.string.appearance_font_notices_tab_summary),
    LITERATA(R.string.appearance_font_notices_tab_literata),
    ATKINSON(R.string.appearance_font_notices_tab_atkinson),
    RUBIK(R.string.appearance_font_notices_tab_rubik),
}

@Composable
internal fun FontNoticesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val bundle by produceState<FontNoticesBundle?>(null, context) {
        value = withContext(Dispatchers.IO) { FontNoticesLoader.load(context.assets) }
    }
    var section by rememberSaveable { mutableStateOf(NoticeSection.SUMMARY) }
    val unavailable = stringResource(R.string.appearance_font_notices_unavailable)

    val bodyText = bundle?.let { loaded ->
        when (section) {
            NoticeSection.SUMMARY -> loaded.summary
            NoticeSection.LITERATA -> listOf(loaded.literataAuthors, loaded.literataLicense)
                .filter { it.isNotBlank() }
                .joinToString("\n\n")
            NoticeSection.ATKINSON -> listOf(loaded.atkinsonAuthors, loaded.atkinsonLicense)
                .filter { it.isNotBlank() }
                .joinToString("\n\n")
            NoticeSection.RUBIK -> listOf(loaded.rubikAuthors, loaded.rubikLicense)
                .filter { it.isNotBlank() }
                .joinToString("\n\n")
        }.ifBlank { unavailable }
    } ?: ""

    // Each text starts at its top.
    val scroll = key(section) { rememberScrollState() }
    // A low window has no room for the text under the chips, so they scroll away together.
    val low = LocalConfiguration.current.screenHeightDp < LOW_WINDOW
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.dialogRoom(),
        title = { Text(stringResource(R.string.appearance_font_notices_title)) },
        text = {
            Column(
                modifier = if (low) Modifier.verticalScroll(scroll) else Modifier,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    NoticeSection.entries.forEach { tab ->
                        AppearanceOptionChip(
                            label = stringResource(tab.labelRes),
                            selected = section == tab,
                            onSelect = { section = tab },
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (low) Modifier else Modifier.heightIn(min = 120.dp, max = 320.dp).verticalScroll(scroll)),
                ) {
                    Text(
                        text = bodyText,
                        style = ReaderType.ui(fontSize = 13.sp, lineHeight = 19.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.reader_close)) }
        },
    )
}
