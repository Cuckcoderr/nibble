package dev.readonmob.reader.backup

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.GlassButton
import dev.readonmob.reader.IgnoreTouchesUnderOtherApps
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.behindGlass
import dev.readonmob.reader.profile.fact
import dev.readonmob.reader.rememberBehindGlass
import dev.readonmob.reader.solidRoundEnd
import dev.readonmob.reader.text.besideSideBars

private val RESTORE_CORNER = 124.dp

/**
 * Approved Restore screen (29-restore.jpg): displays the read-only comparison of a chosen backup
 * archive BEFORE any record or preference is written. Only tapping "Restore" commits changes.
 */
@Composable
internal fun RestoreScreen(
    preview: BackupPreview,
    comparison: RestoreComparison,
    busy: Boolean,
    onConfirm: (RestoreConflictChoice) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val leftHanded = LocalLeftHanded.current
    var choice by rememberSaveable(preview.stagingDirectory.name) {
        mutableStateOf(RestoreConflictChoice.KEEP_EXISTING)
    }
    val s = preview.summary
    val dateLabel = remember(comparison.backupDateMillis) {
        comparison.backupDateMillis?.let { RestoreComparisonBuilder.formatDayMonth(it) }
    }
    val headingDate = dateLabel ?: stringResource(R.string.restore_date_fallback)
    val changed = comparison.localNoteConflictDatesMillis
    val notesOnly = comparison.isNotesOnlyConflict(s)

    // A running restore cannot be called back, so Back waits for its end.
    BackHandler { if (!busy) onDismiss() }
    IgnoreTouchesUnderOtherApps()

    val glass = rememberBehindGlass()
    Box(Modifier.fillMaxSize().background(colors.background)) {
        Column(Modifier.fillMaxSize().behindGlass(glass).besideSideBars()) {
            // Top bar: Close (x) at left 21 dp, top 58 dp; centered "Bring back a copy" at top 60 dp.
            val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = maxOf(47.dp, statusBar))
                    .height(48.dp),
            ) {
                ReaderIconButton(
                    icon = ReaderIcon.CROSS,
                    contentDescription = stringResource(R.string.restore_screen_close),
                    onClick = onDismiss,
                    enabled = !busy,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 10.dp),
                    tint = colors.onSurface,
                    iconSize = 26.dp,
                )
                Text(
                    text = stringResource(R.string.restore_screen_title),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 60.dp)
                        .semantics { heading() },
                    style = ReaderType.title(fontSize = 16.sp, lineHeight = 22.sp).fullLines(),
                    color = colors.onSurface,
                )
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(top = 9.dp, bottom = if (busy) 12.dp else RESTORE_CORNER + 32.dp),
            ) {
                item(key = "date-and-summary") {
                    Column(Modifier.padding(horizontal = 28.dp)) {
                        SettingsPageHeading(headingDate)
                        Spacer(Modifier.height(10.dp))
                        val booksPart = countText(s.bookCount, R.string.restore_count_book_one, R.string.restore_count_book_other)
                        val marksPart = countText(
                            comparison.marksAndNotesCount, R.string.restore_count_mark_one, R.string.restore_count_mark_other,
                        )
                        val journalPart = countText(
                            s.journalEntryCount, R.string.restore_count_journal_one, R.string.restore_count_journal_other,
                        )
                        val wordsPart = countText(s.vocabularyCount, R.string.restore_count_word_one, R.string.restore_count_word_other)
                        Text(
                            text = stringResource(
                                R.string.restore_summary_line, booksPart, marksPart, journalPart, wordsPart,
                                countText(preview.payload.readingActivityDays.size, R.string.restore_day_one, R.string.restore_day_other),
                            ),
                            modifier = Modifier.widthIn(max = 330.dp),
                            style = ReaderType.ui(fontSize = 17.sp, lineHeight = 25.sp).fullLines(),
                            color = colors.onSurfaceVariant,
                        )
                    }
                }

                if (s.totalConflictCount > 0) {
                    item(key = "conflicts") {
                        Spacer(Modifier.height(38.dp))
                        Column(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(horizontal = 28.dp)) {
                                Text(
                                    text = conflictHeadingText(s.totalConflictCount, notesOnly),
                                    modifier = Modifier.semantics { heading() },
                                    style = ReaderType.title(fontSize = 20.sp, lineHeight = 28.sp).fullLines(),
                                    color = colors.onSurface,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = stringResource(R.string.restore_choose_keep),
                                    style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp).fullLines(),
                                    color = colors.fact,
                                )
                                if (!notesOnly) {
                                    Spacer(Modifier.height(8.dp))
                                    RestoreConflictBreakdown(s)
                                }
                            }
                            Spacer(Modifier.height(17.dp))
                            Column(
                                modifier = Modifier.fillMaxWidth().selectableGroup(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                val phoneTitle = stringResource(
                                    if (notesOnly) R.string.restore_choice_phone_notes else R.string.restore_choice_phone_items,
                                )
                                val manyDays = remember(changed) { RestoreComparisonBuilder.newestAndEarlierDays(changed) }
                                val fewDays = remember(changed) { RestoreComparisonBuilder.formatDistinctDateList(changed) }
                                val phoneSub = when {
                                    !notesOnly || fewDays == null -> stringResource(R.string.restore_choice_phone_keep_sub)
                                    manyDays != null -> stringResource(
                                        R.string.restore_choice_phone_changed_many,
                                        RestoreComparisonBuilder.formatDayMonth(manyDays.first), manyDays.second,
                                    )
                                    else -> stringResource(R.string.restore_choice_phone_changed_on, fewDays)
                                }
                                RestoreChoiceRow(
                                    title = phoneTitle,
                                    subtitle = phoneSub,
                                    overlap = s.overlap.leftOutOfCopy.takeIf { it > 0 }
                                        ?.let { pluralStringResource(R.plurals.restore_overlap_left_out, it, it) },
                                    selected = choice == RestoreConflictChoice.KEEP_EXISTING,
                                    enabled = !busy,
                                    onSelect = { choice = RestoreConflictChoice.KEEP_EXISTING },
                                )
                                val copyTitle = stringResource(
                                    if (notesOnly) R.string.restore_choice_copy_notes else R.string.restore_choice_copy_items,
                                )
                                val copySub = if (dateLabel != null) {
                                    stringResource(R.string.restore_choice_copy_from, dateLabel)
                                } else {
                                    stringResource(R.string.restore_choice_copy_sub)
                                }
                                RestoreChoiceRow(
                                    title = copyTitle,
                                    subtitle = copySub,
                                    overlap = s.overlap.replacedOnPhone.takeIf { it > 0 }
                                        ?.let { pluralStringResource(R.plurals.restore_overlap_replaced, it, it) },
                                    selected = choice == RestoreConflictChoice.USE_BACKUP,
                                    enabled = !busy,
                                    onSelect = { choice = RestoreConflictChoice.USE_BACKUP },
                                )
                            }
                        }
                    }
                }

                item(key = "what-will-happen") {
                    Spacer(Modifier.height(38.dp))
                    Column(
                        modifier = Modifier.padding(horizontal = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.restore_what_will_happen),
                            modifier = Modifier.semantics { heading() },
                            style = ReaderType.title(fontSize = 20.sp, lineHeight = 28.sp).fullLines(),
                            color = colors.onSurface,
                        )
                        val base = when {
                            choice == RestoreConflictChoice.USE_BACKUP && notesOnly ->
                                pluralStringResource(R.plurals.restore_replace_notes, s.noteConflictCount, s.noteConflictCount)
                            s.overlap.leftOutOfCopy > 0 -> stringResource(R.string.restore_what_base_overlap)
                            else -> stringResource(R.string.restore_what_base)
                        }
                        val settingsMatchSuffix = if (s.hasSettingsInBackup && s.settingsChanges.isEmpty()) {
                            " " + stringResource(R.string.restore_what_settings_match)
                        } else {
                            ""
                        }
                        Text(
                            text = base + settingsMatchSuffix,
                            modifier = Modifier.widthIn(max = 326.dp),
                            style = ReaderType.ui(fontSize = 17.sp, lineHeight = 25.sp).fullLines(),
                            color = colors.onSurfaceVariant,
                        )
                        if (s.totalConflictCount == 0) {
                            Text(
                                text = stringResource(R.string.restore_what_no_conflicts),
                                modifier = Modifier.widthIn(max = 326.dp),
                                style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp).fullLines(),
                                color = colors.onSurfaceVariant,
                            )
                        }
                        if (s.settingsChanges.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.restore_what_settings_change_heading),
                                style = ReaderType.title(fontSize = 16.sp, lineHeight = 23.sp).fullLines(),
                                color = colors.onSurface,
                            )
                            s.settingsChanges.forEach { change ->
                                Text(
                                    text = change,
                                    style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp).fullLines(),
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                        if (s.epubsToInstallCount > 0) {
                            Text(
                                text = countText(
                                    s.epubsToInstallCount, R.string.restore_what_epubs_install_one, R.string.restore_what_epubs_install_other,
                                ),
                                modifier = Modifier.widthIn(max = 326.dp),
                                style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp).fullLines(),
                                color = colors.onSurfaceVariant,
                            )
                        }
                        if (s.missingEpubCount > 0) {
                            Text(
                                text = countText(
                                    s.missingEpubCount, R.string.restore_what_epubs_missing_one, R.string.restore_what_epubs_missing_other,
                                ),
                                modifier = Modifier.widthIn(max = 326.dp),
                                style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp).fullLines(),
                                color = colors.onSurface,
                            )
                        }
                    }
                }
            }
            if (busy) BackupNotice(stringResource(R.string.restore_restoring))
        }

        GlassButton(
            icon = ReaderIcon.CHECK,
            label = stringResource(R.string.restore_action_button),
            onClick = { onConfirm(choice) },
            modifier = Modifier.align(if (leftHanded) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight),
            leftHanded = leftHanded,
            enabled = !busy,
            behind = glass,
        )
    }
}

@Composable
private fun RestoreChoiceRow(
    title: String,
    subtitle: String,
    overlap: String?,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 28.dp)
            .heightIn(min = 76.dp)
            .alpha(if (enabled) 1f else 0.28f)
            .then(if (selected) Modifier.solidRoundEnd(colors.primary) else Modifier)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
            .padding(start = 12.dp, end = 24.dp, top = 14.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = title,
            style = ReaderType.title(fontSize = 18.sp, lineHeight = 25.sp).fullLines(),
            color = if (selected) colors.onPrimary else colors.onSurface,
        )
        Text(
            text = subtitle,
            style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp).fullLines(),
            color = if (selected) colors.onPrimary else colors.fact,
        )
        if (overlap != null) {
            Text(
                text = overlap,
                style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp).fullLines(),
                color = if (selected) colors.onPrimary else colors.fact,
            )
        }
    }
}

@Composable
private fun RestoreConflictBreakdown(s: BackupPreviewSummary) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        listOf(
            R.string.restore_preview_conflict_positions to s.readingPositionConflictCount,
            R.string.restore_preview_conflict_notes to s.noteConflictCount,
            R.string.restore_preview_conflict_highlights to s.highlightConflictCount,
            R.string.restore_preview_conflict_categories to s.categoryConflictCount,
            R.string.diary_journal_conflicts to s.journalConflictCount,
            R.string.restore_conflict_goals to s.goalConflictCount,
            R.string.restore_conflict_shelf_names to s.shelfNameConflictCount,
            R.string.restore_preview_conflict_book_mismatch to s.bookMismatchConflictCount,
        ).forEach { (words, count) ->
            if (count > 0) {
                Text(
                    text = stringResource(words, count),
                    style = ReaderType.ui(fontSize = 15.sp, lineHeight = 21.sp).fullLines(),
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun countText(count: Int, one: Int, other: Int): String =
    if (count == 1) stringResource(one) else stringResource(other, count)

@Composable
private fun conflictHeadingText(count: Int, notesOnly: Boolean): String = if (notesOnly) {
    when (count) {
        1 -> stringResource(R.string.restore_diff_notes_one)
        2 -> stringResource(R.string.restore_diff_notes_two)
        else -> stringResource(R.string.restore_diff_notes_many, count)
    }
} else {
    when (count) {
        1 -> stringResource(R.string.restore_diff_items_one)
        2 -> stringResource(R.string.restore_diff_items_two)
        else -> stringResource(R.string.restore_diff_items_many, count)
    }
}
