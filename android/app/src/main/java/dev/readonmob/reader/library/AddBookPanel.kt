package dev.readonmob.reader.library

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.AppDestination
import dev.readonmob.reader.BlankBook
import dev.readonmob.reader.EdgeAction
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.OnChange
import dev.readonmob.reader.PanelBack
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderMotion
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.dragDownToClose
import dev.readonmob.reader.epub.EpubImportFailure
import dev.readonmob.reader.epub.EpubImportState
import dev.readonmob.reader.epub.fallbackBookTitle
import dev.readonmob.reader.epub.importProgressFraction
import dev.readonmob.reader.profile.mode
import dev.readonmob.reader.rememberMotionSpec
import dev.readonmob.reader.rememberPanelDrag
import dev.readonmob.reader.rememberReaderHaptics

/** Raises the panel when a book is being added and lowers it afterwards. [onHeight] reports the part of the books it covers. */
@Composable
internal fun RisingPanel(
    state: EpubImportState,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onOpenBook: (String) -> Unit,
    onChooseFile: () -> Unit,
    onHeight: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The last words stay on the panel while it leaves.
    var shown by remember { mutableStateOf(state) }
    if (state != EpubImportState.Idle) shown = state
    AnimatedVisibility(
        visible = state != EpubImportState.Idle,
        modifier = modifier,
        enter = slideInVertically(rememberMotionSpec(ReaderMotion.SHEET_ENTER_MS)) { it },
        exit = slideOutVertically(rememberMotionSpec(ReaderMotion.SHEET_EXIT_MS, ReaderMotion.exitEasing)) { it },
    ) {
        DisposableEffect(Unit) { onDispose { onHeight(0) } }
        val drag = rememberPanelDrag(onDismiss, enabled = !state.isInProgress) { state != EpubImportState.Idle }
        val haptics = rememberReaderHaptics()
        OnChange(state is EpubImportState.Failed) { if (it) haptics.notPossible() }
        PanelBack(drag, enabled = !state.isInProgress && state != EpubImportState.Idle)
        AddBookPanel(shown, onCancel, onDismiss, onOpenBook, onChooseFile, Modifier.onSizeChanged { onHeight(it.height) }.dragDownToClose(drag))
    }
}

/** Stands on the bottom bar while a book is being added. The books above it stay in use. */
@Composable
internal fun AddBookPanel(
    state: EpubImportState,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onOpenBook: (String) -> Unit,
    onChooseFile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val leftHanded = LocalLeftHanded.current
    val shape = if (leftHanded) AbsoluteRoundedCornerShape(topLeft = 46.dp) else AbsoluteRoundedCornerShape(topRight = 46.dp)
    Box(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .verticalScroll(rememberScrollState())
            .padding(top = 26.dp),
    ) {
        when (state) {
            EpubImportState.Idle -> Unit
            is EpubImportState.Copying, is EpubImportState.Indexing, is EpubImportState.Saving -> Adding(state, onCancel)
            is EpubImportState.Imported -> Outcome(
                title = state.title,
                body = stringResource(if (state.alreadyInLibrary) R.string.add_already_here else R.string.add_ready),
                action = stringResource(R.string.add_open),
                onAction = { onOpenBook(state.bookId) },
                onClose = onDismiss,
            )
            is EpubImportState.Cancelled -> Outcome(
                title = stringResource(R.string.add_cancelled_title),
                body = stringResource(R.string.add_cancelled),
                action = stringResource(R.string.add_another_file),
                onAction = onChooseFile,
                onClose = onDismiss,
            )
            is EpubImportState.Failed -> {
                val words = state.reason.words()
                Outcome(stringResource(words.title), stringResource(words.body), stringResource(words.action), onChooseFile, onDismiss)
            }
        }
    }
}

@Composable
private fun Adding(state: EpubImportState, onCancel: () -> Unit) {
    val context = LocalContext.current
    val total = (state as? EpubImportState.Copying)?.totalBytes?.takeIf { it > 0 }
    val stage = stringResource(
        when (state) {
            is EpubImportState.Copying -> R.string.add_copying
            is EpubImportState.Indexing -> R.string.add_chapters
            else -> R.string.add_saving
        },
    )
    // The words and the fill count the same chapter.
    val chapter = (state as? EpubImportState.Indexing)?.let { (it.completed + 1).coerceAtMost(it.total) } ?: 0
    val detail = when (state) {
        is EpubImportState.Copying -> total?.let {
            stringResource(R.string.add_copied, Formatter.formatShortFileSize(context, state.bytesCopied), Formatter.formatShortFileSize(context, it))
        } ?: stage
        is EpubImportState.Indexing ->
            if (state.total > 0) stringResource(R.string.add_chapter_of, chapter, state.total) else stage
        else -> stage
    }
    val done = when (state) {
        is EpubImportState.Copying -> 0f
        is EpubImportState.Indexing -> importProgressFraction(chapter.toLong(), state.total.toLong()) ?: 0f
        else -> 1f
    }
    val range = if (state is EpubImportState.Indexing && state.total > 0) ProgressBarRangeInfo(done, 0f..1f) else ProgressBarRangeInfo.Indeterminate
    Column(Modifier.padding(horizontal = 28.dp).padding(bottom = 8.dp)) {
        Row {
            Box(Modifier.width(108.dp).padding(top = 1.dp)) {
                BlankBook(78.dp, Modifier.semantics { progressBarRangeInfo = range }, added = done)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = state.bookTitle ?: fallbackBookTitle(state.fileName) ?: stringResource(R.string.import_untitled_book),
                    style = ReaderType.title(fontSize = 20.sp, lineHeight = 26.sp).fullLines(),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Quiet(detail, 17, 24, color = MaterialTheme.colorScheme.mode.panelFact)
                Quiet(stringResource(R.string.add_keep_reading), 16, 23, color = MaterialTheme.colorScheme.mode.panelFact)
                // Speaks once for each stage. The chapter count changes too often to be read out.
                Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite; contentDescription = stage })
            }
        }
        if (state !is EpubImportState.Saving) {
            WordButton(stringResource(R.string.reader_cancel), onCancel, Modifier.padding(top = 12.dp).widthIn(min = 100.dp))
        } else {
            // Saving takes a moment and cannot be undone halfway. The panel keeps its height.
            Box(Modifier.padding(top = 60.dp))
        }
    }
}

@Composable
private fun Outcome(title: String, body: String, action: String, onAction: () -> Unit, onClose: () -> Unit) {
    val leftHanded = LocalLeftHanded.current
    Column(Modifier.padding(bottom = 20.dp)) {
        Column(
            Modifier.padding(horizontal = 28.dp).widthIn(max = 420.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = title,
                modifier = Modifier.semantics { heading() },
                style = ReaderType.title(fontSize = 20.sp, lineHeight = 26.sp).copy(letterSpacing = (-0.3).sp).fullLines(),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Quiet(body, 17, 25, Modifier.widthIn(max = 320.dp * LocalDensity.current.fontScale), MaterialTheme.colorScheme.mode.panelFact)
        }
        // The main action is always on the hand's side of the screen, whatever way the language runs.
        CompositionLocalProvider(LocalLayoutDirection provides if (leftHanded) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            Row(Modifier.fillMaxWidth().padding(top = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                WordButton(
                    stringResource(R.string.reader_close),
                    onClose,
                    Modifier.absolutePadding(left = if (leftHanded) 0.dp else 28.dp, right = if (leftHanded) 28.dp else 0.dp),
                )
                Box(Modifier.weight(1f).padding(start = 16.dp), contentAlignment = Alignment.CenterEnd) {
                    EdgeAction(action, onAction, Modifier.widthIn(min = 160.dp), leftHanded = leftHanded, small = true)
                }
            }
        }
    }
}

private class FailureWords(@get:StringRes val title: Int, @get:StringRes val body: Int, @get:StringRes val action: Int)

private fun EpubImportFailure.words(): FailureWords = when (this) {
    EpubImportFailure.INVALID_EPUB -> FailureWords(R.string.add_failed_title, R.string.add_failed_damaged, R.string.add_another_file)
    EpubImportFailure.UNSUPPORTED_EPUB -> FailureWords(R.string.add_failed_title, R.string.add_failed_unreadable, R.string.add_another_file)
    EpubImportFailure.PICTURES_ONLY -> FailureWords(R.string.add_failed_title, R.string.add_failed_comic, R.string.add_another_file)
    EpubImportFailure.FIXED_PAGES -> FailureWords(R.string.add_failed_title, R.string.add_failed_fixed, R.string.add_another_file)
    EpubImportFailure.LOCKED_EPUB -> FailureWords(R.string.add_failed_title, R.string.add_failed_locked, R.string.add_another_file)
    EpubImportFailure.SOURCE_UNAVAILABLE -> FailureWords(R.string.add_failed_open_title, R.string.add_failed_open, R.string.import_retry)
    EpubImportFailure.NO_SPACE -> FailureWords(R.string.add_failed_space_title, R.string.add_failed_space, R.string.import_retry)
    EpubImportFailure.STORAGE_ERROR -> FailureWords(R.string.add_failed_save_title, R.string.add_failed_save, R.string.import_retry)
}

/** The bar takes the panel's color while the panel stands on it. */
@Composable
internal fun bottomBarColor(destination: AppDestination, adding: EpubImportState) = MaterialTheme.colorScheme.run {
    if (destination == AppDestination.LIBRARY && adding != EpubImportState.Idle) surfaceContainer else background
}
