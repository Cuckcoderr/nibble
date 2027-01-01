package dev.readonmob.reader.text

import android.content.ClipData
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.contextmenu.modifier.filterTextContextMenuComponents
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import dev.readonmob.reader.R
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Far longer than Compose needs to choose words again. */
private const val CHOOSE_AGAIN_MS = 500L

private enum class ReaderSelectionMenuKey { AttachNote, Lookup, Copy, SelectAll }

/** Where each paragraph of the focused passage stands on the screen. [version] changes with every new layout or position. */
@Stable
internal class PassageGeometry {
    val layouts = mutableStateMapOf<Int, TextLayoutResult>()
    val coords = mutableStateMapOf<Int, LayoutCoordinates>()
    var version by mutableIntStateOf(0)
        private set

    fun onLayout(index: Int, layout: TextLayoutResult) {
        layouts[index] = layout
        version++
    }

    fun onPositioned(index: Int, coordinates: LayoutCoordinates) {
        coords[index] = coordinates
        version++
    }

    fun boundsOf(paragraphs: List<TextParagraph>, selection: ExactTextSelection): Rect? =
        ReaderHighlightGeometry.computeSelectionBoundsInRoot(paragraphs, selection, layouts, coords)
}

/** What the reader can do with the chosen words, and who hears about them. */
internal class PassageSelectionActions(
    val onTextChanged: (String?) -> Unit,
    val onRangeChanged: (ExactTextSelection?) -> Unit,
    val onBoundsChanged: (Rect?) -> Unit,
    val onAttachNote: (String, ExactTextSelection?) -> Unit,
    val onLookup: (String, ExactTextSelection?, Rect?) -> Unit,
    /** True while the finger is up and words are chosen. */
    val onSettled: (Boolean) -> Unit = {},
)

/** The reader's own panel holds the actions, so Android's floating menu never shows. Compose asks for it when the finger lifts. */
private class NoFloatingMenu(private val onSettled: (Boolean) -> Unit) : TextContextMenuProvider {
    override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
        onSettled(true)
        try {
            awaitCancellation()
        } finally {
            onSettled(false)
        }
    }
}

/** The blue behind chosen words is lighter than Android's own, as in the picture. */
private const val CHOSEN_ALPHA = 0.24f

/**
 * Lets the reader choose words in [paragraphs]. A higher [clearToken] clears the choice and a higher [allToken] takes all.
 *
 * Compose lets the words go when a text field takes the keyboard. With [keep], this reports them as still chosen, and it
 * chooses them again on the page when [keep] ends. [startWith] are words that were chosen before the phone turned.
 */
@Composable
internal fun PassageSelectionHost(
    paragraphs: List<TextParagraph>,
    geometry: PassageGeometry,
    scrollOffset: () -> Int,
    clearToken: Long,
    actions: PassageSelectionActions,
    allToken: Long = 0L,
    keep: Boolean = false,
    startWith: ExactTextSelection? = null,
    content: @Composable () -> Unit,
) {
    // [startWith] brings the words back after a turn. A state that Compose saves itself is read before the page has a place on
    // the screen, and words from two paragraphs then close the app.
    val selectionState = remember { SelectionState() }
    val currentActions by rememberUpdatedState(actions)
    val attachNoteLabel = stringResource(R.string.reader_attach_note)
    val lookupLabel = stringResource(R.string.reader_lookup)
    val copyLabel = stringResource(R.string.reader_copy)
    val selectAllLabel = stringResource(R.string.reader_select_all)
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    var kept by remember { mutableStateOf(startWith?.let { PassageSelectionCodec.textsIn(paragraphs, it.range) }.orEmpty()) }
    if (keep) {
        val onPage = selectionState.selectedTexts
        if (onPage.isNotEmpty()) SideEffect { kept = onPage }
    }
    LaunchedEffect(keep) {
        if (keep || kept.isEmpty()) return@LaunchedEffect
        // On a page that is new after a turn of the phone, the texts may not be there in the first frame.
        withTimeoutOrNull(CHOOSE_AGAIN_MS) {
            while (selectionState.selectedTexts.isEmpty()) {
                PassageSelectionCodec.rangeInAll(paragraphs, selectionState.getSelectableTexts(), kept)?.let { selectionState.select(it) }
                withFrameNanos { }
            }
        }
        kept = emptyList()
    }
    var exactSelection by remember { mutableStateOf<ExactTextSelection?>(null) }
    LaunchedEffect(clearToken) {
        if (clearToken > 0L) {
            kept = emptyList()
            selectionState.clear()
        }
    }
    val firstAll = remember { allToken }
    LaunchedEffect(allToken) {
        if (allToken > firstAll) selectionState.selectAll()
    }
    LaunchedEffect(paragraphs) {
        // This hears of the words before the next frame, so the fan comes together with the blue behind them. Heard of while
        // the page is composed, it would come a frame later, and that frame waits until Android has opened both handles.
        snapshotFlow { selectionState.selectedTexts.ifEmpty { kept } }.collect { texts ->
            val exact = PassageSelectionCodec.decodeSelection(paragraphs, texts)
            exactSelection = exact
            currentActions.onTextChanged(texts.joinedText().takeIf { it.isNotEmpty() })
            currentActions.onRangeChanged(exact)
        }
    }
    val currentScroll by rememberUpdatedState(scrollOffset)
    LaunchedEffect(exactSelection, geometry, paragraphs) {
        // A turn moves the page in every frame. This only looks where the words are then, and builds nothing again.
        snapshotFlow { geometry.version to currentScroll() }.collect {
            currentActions.onBoundsChanged(exactSelection?.let { geometry.boundsOf(paragraphs, it) })
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            currentActions.onTextChanged(null)
            currentActions.onRangeChanged(null)
            currentActions.onBoundsChanged(null)
        }
    }
    val noMenu = remember { NoFloatingMenu { currentActions.onSettled(it) } }
    val blue = MaterialTheme.colorScheme.primary
    val colors = remember(blue) { TextSelectionColors(handleColor = blue, backgroundColor = blue.copy(alpha = CHOSEN_ALPHA)) }
    CompositionLocalProvider(LocalTextContextMenuToolbarProvider provides noMenu, LocalTextSelectionColors provides colors) { SelectionContainer(
        state = selectionState,
        modifier = Modifier
            .appendTextContextMenuComponents {
                val menuTexts = selectionState.selectedTexts
                val selected = menuTexts.joinedText()
                if (selected.isNotEmpty()) {
                    val mapped = PassageSelectionCodec.decodeSelection(paragraphs = paragraphs, selectedTexts = menuTexts)
                    item(key = ReaderSelectionMenuKey.AttachNote, label = attachNoteLabel) {
                        currentActions.onAttachNote(selected, mapped)
                        selectionState.clear()
                        close()
                    }
                    item(key = ReaderSelectionMenuKey.Lookup, label = lookupLabel) {
                        currentActions.onLookup(selected, mapped, mapped?.let { geometry.boundsOf(paragraphs, it) })
                        selectionState.clear()
                        close()
                    }
                    item(key = ReaderSelectionMenuKey.Copy, label = copyLabel) {
                        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
                            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, selected)))
                        }
                        selectionState.clear()
                        close()
                    }
                    if (menuTexts != selectionState.getSelectableTexts()) {
                        item(key = ReaderSelectionMenuKey.SelectAll, label = selectAllLabel) { selectionState.selectAll() }
                    }
                }
            }
            .filterTextContextMenuComponents { component -> component.key is ReaderSelectionMenuKey },
        content = content,
    ) }
}

private fun List<AnnotatedString>.joinedText(): String =
    filter { it.text.isNotEmpty() }.joinToString("\n\n") { it.text }.trim()
