package dev.readonmob.reader.notes

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.relocation.BringIntoViewModifierNode
import androidx.compose.ui.relocation.bringIntoView
import androidx.compose.ui.unit.toSize
import dev.readonmob.reader.FullScreenDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Stable
internal class QuoteShareHostState(
    initialDraft: QuoteCardDraftState?,
    private val defaultDarkProvider: () -> Boolean,
    private val onPersistDraft: (QuoteCardDraftState?) -> Unit,
) {
    var draft: QuoteCardDraftState? by mutableStateOf(initialDraft)
        private set

    val isOpen: Boolean
        get() = draft != null

    fun open(
        excerpt: String,
        bookTitle: String,
        bookAuthor: String?,
        bookId: String? = null,
        coverFilePath: String? = null,
        bookWordCount: Int = QuoteCardSpec.DEFAULT_QUOTE_BOOK_WORDS,
    ) {
        val clean = excerpt.trim()
        if (clean.isEmpty()) return
        val next = QuoteCardDraftState.create(
            excerpt = clean,
            bookTitle = bookTitle,
            bookAuthor = bookAuthor,
            defaultDark = defaultDarkProvider(),
            bookId = bookId,
            coverFilePath = coverFilePath,
            bookWordCount = bookWordCount,
        )
        draft = next
        onPersistDraft(draft)
    }

    fun updateDraft(updated: QuoteCardDraftState) {
        draft = updated
        onPersistDraft(updated)
    }

    fun dismiss() {
        draft = null
        onPersistDraft(null)
    }
}

@Composable
internal fun rememberQuoteShareHostState(defaultDark: Boolean): QuoteShareHostState {
    var savedDraft by rememberSaveable(stateSaver = QuoteCardDraftSaver) { mutableStateOf<QuoteCardDraftState?>(null) }
    val latestDefaultDark by rememberUpdatedState(defaultDark)
    return remember {
        QuoteShareHostState(
            initialDraft = savedDraft,
            defaultDarkProvider = { latestDefaultDark },
            onPersistDraft = { savedDraft = it },
        )
    }
}

@Composable
internal fun QuoteCardComposerOverlay(hostState: QuoteShareHostState) {
    val activeDraft = hostState.draft ?: return
    val context = LocalContext.current
    LaunchedEffect(context) {
        withContext(Dispatchers.IO) { QuoteCardSharer.pruneExpiredCache(context) }
    }

    FullScreenDialog(onDismiss = hostState::dismiss) {
        QuoteCardComposerScreen(
            draft = activeDraft,
            onDraftChange = hostState::updateDraft,
            onDismiss = hostState::dismiss,
            onShare = { spec -> QuoteCardSharer.exportAndShare(context, spec) },
        )
    }
}

/**
 * A tap puts the cursor in a field before the keyboard is up, and nothing asks again when it rises. This keeps the last place the
 * field asked to see and asks for it again. It stands after [cursorAboveCorner], which adds the room under it.
 */
@Composable
internal fun Modifier.askAgainWhenKeyboardRises(): Modifier = this then KeyboardRise(WindowInsets.ime.getBottom(LocalDensity.current))

private data class KeyboardRise(val keyboard: Int) : ModifierNodeElement<KeyboardRiseNode>() {
    override fun create() = KeyboardRiseNode(keyboard)

    override fun update(node: KeyboardRiseNode) = node.keyboardIs(keyboard)
}

private class KeyboardRiseNode(private var keyboard: Int) : Modifier.Node(), BringIntoViewModifierNode, FocusEventModifierNode {
    private var focused = false
    private var last: Rect? = null

    override fun onFocusEvent(focusState: FocusState) {
        focused = focusState.hasFocus
    }

    fun keyboardIs(height: Int) {
        val rose = height > keyboard
        keyboard = height
        if (rose && focused) {
            coroutineScope.launch { bringIntoView { last ?: requireLayoutCoordinates().size.toSize().toRect() } }
        }
    }

    override suspend fun bringIntoView(childCoordinates: LayoutCoordinates, boundsProvider: () -> Rect?) {
        bringIntoView {
            boundsProvider()?.takeIf { isAttached && childCoordinates.isAttached }?.let { asked ->
                asked.translate(requireLayoutCoordinates().localPositionOf(childCoordinates, Offset.Zero)).also { last = it }
            }
        }
    }
}
