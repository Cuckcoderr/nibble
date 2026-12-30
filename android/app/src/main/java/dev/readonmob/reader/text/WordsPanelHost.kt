package dev.readonmob.reader.text

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.GlassButton
import dev.readonmob.reader.LocalWheelMode
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderPanelHost
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.CategoryChange
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.endPosition
import dev.readonmob.reader.data.nextColor
import dev.readonmob.reader.data.of
import dev.readonmob.reader.data.startPosition
import dev.readonmob.reader.dragDownToClose
import dev.readonmob.reader.prefersList
import dev.readonmob.reader.rememberPanelDrag
import dev.readonmob.reader.tokens
import kotlinx.coroutines.launch

/** Which part of the chosen words' panel is open. */
internal enum class WordsStep { FAN, MORE, NAME }

/** What leaves the page: the note panel, look up, copying and quotes. */
internal class WordsActions(
    val onNote: (words: ExactTextSelection?, mark: HighlightEntity?, text: String) -> Unit,
    val onLookup: (String, ExactTextSelection?) -> Unit,
    val onCopy: (String) -> Unit,
    val onQuotePicture: (String) -> Unit,
    val onSelectAll: () -> Unit,
    val onAddCategory: suspend (String) -> CategoryChange,
    val onRenameCategory: suspend (String, String) -> CategoryChange,
)

/** The mark that covers exactly the chosen words, so its slice gets the blue arc. */
internal fun List<HighlightEntity>.markOn(words: ExactTextSelection?): HighlightEntity? = words?.let { chosen ->
    singleOrNull { it.startPosition() == chosen.range.start && it.endPosition() == chosen.range.endExclusive }
}

/** Where the open panel begins, in pixels from the top of the root. Infinite while no panel covers the page. */
internal val LocalPanelTop = staticCompositionLocalOf<() -> Float> { { Float.POSITIVE_INFINITY } }

/**
 * The page with the panels for chosen words or for a mark the reader tapped. They stand over the page, so its words stay where
 * they are. [lift] tells the page how high the open panel is, and the page moves only when the chosen words would be hidden.
 */
@Composable
internal fun WordsPanelHost(
    chosen: ChosenWords,
    highlights: ReaderHighlightUiState,
    controller: ReaderHighlightController?,
    look: AppTheme,
    leftHanded: Boolean,
    actions: WordsActions,
    onPanelHeight: (Int) -> Unit,
    page: @Composable BoxScope.() -> Unit,
) {
    val mark = highlights.chosenMark
    val failure = highlights.saveFailure
    val words = chosen.exact ?: failure?.selection
    val open = mark != null || chosen.text != null || failure != null
    var step by rememberSaveable { mutableStateOf(WordsStep.FAN) }
    var naming by rememberSaveable(stateSaver = CategoryNaming.Saver) { mutableStateOf<CategoryNaming?>(null) }
    // The letters of a new name, while a rename has the field.
    var newName by rememberSaveable { mutableStateOf("") }
    if (!open && chosen.returningMark == null) {
        naming = null
        newName = ""
    }
    if (!open && chosen.returningMark == null || step == WordsStep.NAME && naming == null) step = WordsStep.FAN
    val scope = rememberCoroutineScope()
    // The page reads this only while it measures or draws, so opening the panel composes nothing again.
    var panelTop by remember { mutableFloatStateOf(Float.POSITIVE_INFINITY) }
    val isOpen by rememberUpdatedState(open)
    val coveredFrom = remember { { if (isOpen) panelTop else Float.POSITIVE_INFINITY } }
    // Null until the words of a tapped mark are read from the file.
    val excerpt = if (mark != null) rememberMarkExcerpt(mark, controller) else chosen.text ?: failure?.selection?.text.orEmpty()
    // The mark that a color made just now belongs to the chosen words, and a note goes to it.
    val own = mark ?: highlights.highlights.markOn(words)
    val current = own?.let { highlights.categories.of(null, it) }

    fun show(next: WordsStep) {
        step = next
        // Only the name field takes the keyboard. A tapped mark does not need the words on the page.
        chosen.keep = next == WordsStep.NAME && mark == null
    }
    fun leave() {
        chosen.clear()
        controller?.leaveMark()
        controller?.dismissFailure()
    }
    /** Leaves the panel and runs the action. It gets its values passed in, so the fan never keeps old ones. */
    fun withWords(asked: HighlightEntity?, known: String?, then: (String) -> Unit) {
        val unread = asked?.takeIf { known == null }
        // The first tap left this mark, so a second one does nothing.
        if (unread != null && controller?.state?.value?.chosenMarkId != unread.id) return
        leave()
        if (unread == null) then(known.orEmpty()) else scope.launch { then(controller?.resolveExcerpt(unread).orEmpty()) }
    }
    /** A name that was typed for a new category and not added yet. */
    fun typedNewName() = naming?.takeIf { it.category == null }?.field?.text?.toString() ?: newName
    /** The color that the words have already takes their mark away. */
    fun choose(category: BookCategory) {
        if (own != null && category.id == current?.id) controller?.removeMark(own.id)
        else if (mark != null) controller?.moveMark(mark.id, category) else words?.let { controller?.mark(category, it) }
    }
    fun saveName() {
        val asked = naming ?: return
        scope.launch {
            asked.save(actions.onAddCategory, actions.onRenameCategory) { category ->
                show(WordsStep.FAN)
                naming = null
                if (asked.category == null) newName = ""
                // A new category was asked for these words, so it marks them.
                if (asked.category == null) choose(category)
            }
        }
    }
    val pending = highlights.pendingOverlap
    val panelOpen = open && (step != WordsStep.FAN || pending != null)
    val title = when {
        pending != null -> stringResource(R.string.fan_panel)
        step == WordsStep.NAME -> stringResource(if (naming?.category == null) R.string.fan_new_title else R.string.fan_rename_title)
        else -> stringResource(R.string.reader_page_more)
    }
    BackHandler(enabled = open && !panelOpen, onBack = { leave() })
    val drag = rememberPanelDrag(onClose = { leave() }, enabled = !panelOpen, leaves = true, isOpen = { isOpen })
    ReaderPanelHost(
        open = panelOpen,
        title = title,
        onClose = { if (pending != null) controller?.cancelOverlap() else show(WordsStep.FAN) },
        leftHanded = leftHanded,
        corner = when {
            pending != null -> { { GlassButton(ReaderIcon.CHECK, stringResource(R.string.fan_change), { controller?.confirmOverlap() }, leftHanded = leftHanded, enabled = !highlights.isSaving) } }
            step == WordsStep.NAME -> { { NameCorner(stringResource(if (naming?.category == null) R.string.fan_add else R.string.fan_save), { saveName() }, leftHanded, enabled = naming?.saving != true) } }
            else -> null
        },
        panel = {
            when {
                pending != null -> Text(
                    stringResource(R.string.fan_overlap, pending.category.name),
                    Modifier.padding(bottom = 84.dp),
                    style = ReaderType.ui(fontSize = 18.sp, lineHeight = 27.sp),
                )
                step == WordsStep.NAME -> naming?.let { NameBesideCorner(it, look.isDark, leftHanded, { saveName() }) }
                else -> WordsMore(
                    onSelectAll = if (mark == null) { { show(WordsStep.FAN); actions.onSelectAll() } } else null,
                    onQuotePicture = { withWords(mark, excerpt) { actions.onQuotePicture(it) } },
                )
            }
        },
    ) {
        CompositionLocalProvider(LocalPanelTop provides coveredFrom) { page() }
        if (open) {
            Column(Modifier.align(Alignment.BottomCenter).dragDownToClose(drag).onSizeChanged { onPanelHeight(it.height) }.onGloballyPositioned { panelTop = it.positionInRoot().y }) {
                WordsProblem(failure, highlights.markErrorRes, unmappable = mark == null && chosen.text != null && chosen.exact == null, controller)
                CompositionLocalProvider(LocalWheelMode provides look.tokens()) {
                    SelectionPanel(
                        categories = highlights.categories,
                        currentId = current?.id,
                        canMark = controller != null && (mark != null || words != null),
                        dark = look.isDark,
                        leftHanded = leftHanded,
                        asList = prefersList(),
                        actions = SelectionActions(
                            // A reference to a local function counts as unchanged when only the words did, so the fan would keep old words.
                            onChoose = { choose(it) },
                            onRename = { newName = typedNewName(); naming = CategoryNaming(it, it.color); show(WordsStep.NAME) },
                            onNew = { highlights.categories.nextColor()?.let { naming = CategoryNaming(null, it, typedNewName()); show(WordsStep.NAME) } },
                            onNote = { withWords(mark, excerpt) { actions.onNote(words, own, it) } },
                            onLookup = { withWords(mark, excerpt) { actions.onLookup(it, words) } },
                            onCopy = { withWords(mark, excerpt) { actions.onCopy(it) } },
                            onMore = { show(WordsStep.MORE) },
                            onRemove = mark?.let { { controller?.removeMark(it.id) } },
                        ),
                    )
                }
            }
        }
    }
    LaunchedEffect(open) { if (!open) onPanelHeight(0) }
}

@Composable
private fun WordsMore(onSelectAll: (() -> Unit)?, onQuotePicture: () -> Unit) {
    val row = Modifier.fillMaxWidth()
    onSelectAll?.let { WordButton(stringResource(R.string.reader_select_all), it, row) }
    WordButton(stringResource(R.string.fan_quote_picture), onQuotePicture, row)
}

/** Why nothing was saved, with a way to try again. The chosen words stay. */
@Composable
private fun WordsProblem(failure: HighlightSaveFailure?, markError: Int?, unmappable: Boolean, controller: ReaderHighlightController?) {
    val message = failure?.messageRes ?: markError ?: R.string.highlight_unmappable.takeIf { unmappable && controller != null } ?: return
    FlowRow(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(horizontal = 28.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            stringResource(message),
            Modifier.align(Alignment.CenterVertically).semantics { liveRegion = LiveRegionMode.Polite },
            style = ReaderType.ui(fontSize = 16.sp, lineHeight = 22.sp),
        )
        if (failure != null) WordButton(stringResource(R.string.highlight_retry), { controller?.retry() })
    }
}

@Composable
private fun rememberMarkExcerpt(mark: HighlightEntity, controller: ReaderHighlightController?): String? = key(mark) {
    produceState<String?>(null, controller) { value = controller?.resolveExcerpt(mark).orEmpty() }.value
}
