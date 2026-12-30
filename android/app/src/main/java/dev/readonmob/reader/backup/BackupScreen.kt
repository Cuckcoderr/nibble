package dev.readonmob.reader.backup

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.GlassButton
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderSwitchMark
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.behindGlass
import dev.readonmob.reader.profile.fact
import dev.readonmob.reader.rememberBehindGlass
import dev.readonmob.reader.rememberReaderHaptics
import dev.readonmob.reader.text.besideSideBars

private val BACKUP_CORNER = 112.dp

/**
 * Approved Backup screen (29-backup.jpg): lists live library counts, the round-end toggle for
 * including EPUB files with live size, "Bring back a copy" to start a read-only restore compare,
 * and "Save" on the glass button.
 */
@Composable
internal fun BackupScreen(
    stats: BackupLibraryStats?,
    includeEpubs: Boolean,
    busy: Boolean,
    statusMessage: String?,
    statusIsError: Boolean,
    onToggleIncludeEpubs: (Boolean) -> Unit,
    onSaveClick: () -> Unit,
    onRestoreClick: () -> Unit,
    onBack: () -> Unit,
    onDismissMessage: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val leftHanded = LocalLeftHanded.current
    val normalTextScale = LocalDensity.current.fontScale <= 1.15f
    val loadingDash = stringResource(R.string.backup_count_loading)
    val epubSizeText = remember(stats?.epubBytes) {
        stats?.let { SettingsSummaryFormat.formatEpubBytes(it.epubBytes) }
    }
    val epubSubtitle = when {
        stats == null -> loadingDash
        epubSizeText != null -> stringResource(R.string.backup_include_files_adds, epubSizeText)
        else -> stringResource(R.string.backup_include_files_none)
    }

    BackHandler { if (!busy) onBack() }
    val message = statusMessage ?: if (busy) stringResource(R.string.backup_saving) else null

    val glass = rememberBehindGlass()
    Box(Modifier.fillMaxSize().background(colors.background)) {
        Column(Modifier.fillMaxSize().behindGlass(glass).besideSideBars()) {
            SettingsChevronBack(stringResource(R.string.settings_back_to_settings), onBack, enabled = !busy)
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(top = 9.dp, bottom = if (message == null) BACKUP_CORNER + 32.dp else 12.dp),
            ) {
                item(key = "header") {
                    Column(Modifier.padding(horizontal = 28.dp)) {
                        SettingsPageHeading(stringResource(R.string.backup_screen_title))
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = stringResource(R.string.backup_screen_intro),
                            modifier = if (normalTextScale) Modifier.widthIn(max = 282.dp) else Modifier.fillMaxWidth(),
                            style = ReaderType.ui(fontSize = 17.sp, lineHeight = 25.sp).fullLines(),
                            color = colors.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(21.dp))
                    }
                }
                item(key = "counts") {
                    Column(Modifier.fillMaxWidth()) {
                        BackupCountRow(stringResource(R.string.backup_row_books), stats?.books?.toString() ?: loadingDash)
                        BackupCountRow(stringResource(R.string.backup_row_notes_highlights), stats?.notesAndHighlights?.toString() ?: loadingDash)
                        BackupCountRow(stringResource(R.string.backup_row_journal_pages), stats?.journalPages?.toString() ?: loadingDash)
                        BackupCountRow(stringResource(R.string.backup_row_saved_words), stats?.savedWords?.toString() ?: loadingDash)
                        BackupCountRow(stringResource(R.string.backup_row_reading_days), stats?.readingDays?.toString() ?: loadingDash)
                    }
                }
                item(key = "include-files") {
                    Spacer(Modifier.height(18.dp))
                    BackupIncludeFilesRow(
                        subtitle = epubSubtitle,
                        checked = includeEpubs,
                        enabled = !busy,
                        onToggle = { onToggleIncludeEpubs(!includeEpubs) },
                    )
                }
                item(key = "bring-back") {
                    Spacer(Modifier.height(48.dp))
                    Column(
                        modifier = Modifier
                            .alpha(if (busy) 0.28f else 1f)
                            .fillMaxWidth()
                            .clickable(enabled = !busy, role = Role.Button, onClick = onRestoreClick)
                            .semantics(mergeDescendants = true) {}
                            .padding(horizontal = 28.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.backup_bring_back_title),
                            style = ReaderType.title(fontSize = 17.sp, lineHeight = 24.sp).fullLines(),
                            color = colors.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.backup_bring_back_sub),
                            style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp).fullLines(),
                            color = colors.fact,
                        )
                    }
                }
            }
            if (message != null) {
                BackupNotice(message, statusIsError, if (busy) null else onDismissMessage)
            }
        }
        GlassButton(
            icon = ReaderIcon.SAVE,
            label = stringResource(R.string.backup_save_action),
            onClick = onSaveClick,
            modifier = Modifier.align(if (leftHanded) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight),
            leftHanded = leftHanded,
            enabled = !busy,
            behind = glass,
        )
    }
}

@Composable
private fun BackupCountRow(label: String, value: String) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 28.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = ReaderType.title(fontSize = 17.sp, lineHeight = 24.sp).fullLines(),
            color = colors.onSurface,
        )
        Text(
            text = value,
            style = ReaderType.ui(fontSize = 17.sp, lineHeight = 24.sp).fullLines(),
            color = colors.fact,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun BackupIncludeFilesRow(
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = rememberReaderHaptics()
    val touches = remember { MutableInteractionSource() }
    val focused by touches.collectIsFocusedAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .alpha(if (enabled) 1f else 0.28f)
            .toggleable(
                value = checked,
                enabled = enabled,
                interactionSource = touches,
                indication = null,
                role = Role.Switch,
                onValueChange = { haptics.turned(it); onToggle() },
            )
            .padding(horizontal = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.backup_include_files_title),
                style = ReaderType.title(fontSize = 17.sp, lineHeight = 24.sp).fullLines(),
                color = colors.onSurface,
            )
            Text(
                text = subtitle,
                style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp).fullLines(),
                color = colors.fact,
            )
        }
        ReaderSwitchMark(checked = checked, focused = focused, modifier = Modifier.padding(top = 6.dp))
    }
}
