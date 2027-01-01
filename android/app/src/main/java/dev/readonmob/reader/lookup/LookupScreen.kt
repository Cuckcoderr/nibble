package dev.readonmob.reader.lookup

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.readonmob.reader.GlassButton
import dev.readonmob.reader.PanelBack
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.behindGlass
import dev.readonmob.reader.dragDownToClose
import dev.readonmob.reader.prefersList
import dev.readonmob.reader.profile.VocabularySaveKey
import dev.readonmob.reader.profile.VocabularySaveResult
import dev.readonmob.reader.rememberBehindGlass
import dev.readonmob.reader.rememberMotionSpec
import dev.readonmob.reader.rememberPanelDrag
import dev.readonmob.reader.rememberReaderHaptics
import dev.readonmob.reader.searchedPart
import dev.readonmob.reader.text.ClosePageBar
import dev.readonmob.reader.text.besideSideBars
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The panel starts here in the approved picture, 14 under the passage. */
private val PASSAGE_HEIGHT = 190.dp
private const val PANEL_ENTER_MS = 200
private const val PANEL_EXIT_MS = 150

private val PANEL_TOP = 312.dp
private const val LOW_WINDOW = 480

/** How long the place in an answer waits for that answer after a turn of the phone. */
private const val ANSWER_COMES_MS = 1_000L

/**
 * The meaning of a word in a panel. In the reader, [passage] stays above the panel under [title], and it reports a tapped
 * word. Without it, as in Search, the screen behind is darkened. The reader chooses a meaning and then saves it.
 */
@Composable
internal fun LookupScreen(
    initialQuery: String?,
    onLookupDetailed: suspend (String, DictionaryQueryOptions) -> DictionaryLookupOutcome,
    onSaveVocabulary: (word: String, language: String, pronunciation: String?, definition: String) -> Unit,
    onAskAi: (String) -> Unit,
    onDismiss: () -> Unit,
    title: String = "",
    passage: (@Composable (onWord: (String) -> Unit, Modifier) -> Unit)? = null,
    passageText: String = "",
    leftHanded: Boolean = false,
    sourceBookId: String? = null,
    sourceStartWord: Int? = null,
    savedVocabularyKeys: Set<VocabularySaveKey> = emptySet(),
    onReadCredits: (suspend (String) -> DictionaryCreditsText?)? = null,
    onRepairBuiltIn: (suspend () -> DictionaryInstallResult)? = null,
    onSaveVocabularyConfirmed: (suspend (word: String, language: String, pronunciation: String?, definition: String) -> VocabularySaveResult)? = null,
    onOpenVocabulary: (() -> Unit)? = null,
    onManageDictionaries: (() -> Unit)? = null,
    /** The place in the book of the words in the field. Without it, every word has [sourceStartWord]. */
    placeOf: ((words: String) -> Int?)? = null,
    /** Gets the place of the word that is about to be saved. */
    onSavePlace: (Int?) -> Unit = {},
    /** The panel rises when the screen opens. Without this it stands there already. */
    rises: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    val controller = remember(onLookupDetailed) { DictionaryLookupController(scope = scope, executeLookup = onLookupDetailed) }
    DisposableEffect(controller) { onDispose { controller.cancel() } }
    // The field keeps the words, so no letter is lost while the dictionary answers.
    val field = rememberTextFieldState(initialQuery.orEmpty().trim())
    val query = field.text.toString()
    var typing by rememberSaveable { mutableStateOf(query.isEmpty()) }
    var chosenId by rememberSaveable(query) { mutableStateOf<String?>(null) }
    var asking by rememberSaveable { mutableStateOf(false) }
    var creditsId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(controller, query) { controller.submitQuery(query) }
    val result by controller.state.collectAsStateWithLifecycle()
    // Only the ID is saved. After a turn the credits come back with the answer, and close if it no longer has them.
    val credits = (result as? DictionaryQueryState.Match)?.results?.firstOrNull { it.editionId == creditsId }
    LaunchedEffect(result, creditsId) {
        if (credits == null && result != DictionaryQueryState.Idle && result !is DictionaryQueryState.Loading) creditsId = null
    }
    val place = remember(query, sourceStartWord, passageText) { if (placeOf == null) sourceStartWord else placeOf(searchedPart(query).trim()) }
    val answer = remember(result, sourceBookId, place) {
        (result as? DictionaryQueryState.Match)?.let { lookupAnswer(it.results, sourceBookId, place) }
    }
    val stored by rememberUpdatedState(
        remember(savedVocabularyKeys, sourceBookId, sourceStartWord, place) {
            savedAlsoAt(savedVocabularyKeys, sourceBookId, sourceStartWord, place)
        },
    )
    val save by rememberUpdatedState<suspend (LookupMeaning) -> VocabularySaveResult> { meaning ->
        val entry = meaning.entry
        onSavePlace(meaning.key.startWord)
        onSaveVocabularyConfirmed?.invoke(entry.headword, entry.language, entry.pronunciation, meaning.definition) ?: run {
            onSaveVocabulary(entry.headword, entry.language, entry.pronunciation, meaning.definition)
            VocabularySaveResult.Saved(meaning.key)
        }
    }
    val haptics = rememberReaderHaptics()
    val saves = remember { MeaningSaves(scope, { stored }, { save(it) }) { saved -> if (saved) haptics.done() else haptics.notPossible() } }
    val chosen = answer?.find(chosenId)

    val shown = remember { MutableTransitionState(!rises).apply { targetState = true } }
    fun lookUp(word: String) {
        field.setTextAndPlaceCursorAtEnd(word)
        typing = false
        asking = false
    }
    val dismiss by rememberUpdatedState(onDismiss)
    val close = { shown.targetState = false }
    val back = { if (asking) asking = false else close() }
    val drag = rememberPanelDrag(back, enabled = shown.targetState, isOpen = { shown.targetState })
    PanelBack(drag)
    LaunchedEffect(shown.targetState, shown.isIdle) {
        if (!shown.targetState && shown.isIdle) dismiss()
    }

    val low = LocalConfiguration.current.screenHeightDp < LOW_WINDOW
    // On a phone on its side each half touches one edge of the screen, and only a bar at that edge is its matter.
    val halves = passage != null && low
    val panelSides = if (!halves) WindowInsetsSides.Horizontal else if (leftHanded) WindowInsetsSides.Left else WindowInsetsSides.Right
    val passageSides = if (!halves) WindowInsetsSides.Horizontal else if (leftHanded) WindowInsetsSides.Right else WindowInsetsSides.Left
    val name = stringResource(R.string.reader_lookup)
    val words = remember(passageText) { OfflineDictionary.extractWords(passageText) }
    val panel = @Composable { modifier: Modifier ->
        AnimatedVisibility(
            shown,
            modifier,
            enter = slideInVertically(rememberMotionSpec(PANEL_ENTER_MS)) { it },
            exit = slideOutVertically(rememberMotionSpec(PANEL_EXIT_MS)) { it },
        ) {
            LookupPanel(
                name = name,
                leftHanded = leftHanded,
                sides = panelSides,
                icon = if (asking) ReaderIcon.SHARE else ReaderIcon.CHECK,
                action = stringResource(if (asking) R.string.look_up_send else R.string.look_up_save),
                enabled = if (asking) LocalAskAi.current.let { it == null || it.chosen != null } else chosen != null && saves.canSave(chosen.key),
                onAction = { if (asking) onAskAi(query.trim()) else chosen?.let(saves::save) },
                onDismiss = close,
                modifier = Modifier.dragDownToClose(drag),
                key = if (asking) "ask" else query,
            ) { roomHeight, cornerRoom ->
                if (asking) {
                    AskAiStep(query.trim())
                } else {
                    LookupResult(
                        field = field,
                        typing = typing,
                        state = result,
                        answer = answer,
                        chosen = chosen,
                        saves = saves,
                        words = if (passage != null && prefersList()) words else emptyList(),
                        canTapAbove = passage != null,
                        roomHeight = roomHeight,
                        cornerRoom = cornerRoom,
                        leftHanded = leftHanded,
                        onType = { typing = true },
                        onTyped = { if (query.isNotBlank()) typing = false },
                        onLookUp = ::lookUp,
                        onChoose = { chosenId = if (chosenId == it) null else it },
                        onSavedWords = onOpenVocabulary,
                        onAskAi = { asking = true },
                        onRetry = controller::retry,
                        onRepair = onRepairBuiltIn?.let { repair -> { scope.launch { repair(); controller.retry() } } },
                        onCredits = { creditsId = it.editionId },
                        onManage = onManageDictionaries,
                    )
                }
            }
        }
    }

    if (passage == null) {
        Column(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(if (low) 48.dp else PANEL_TOP)
                    .pointerInput(shown) { detectTapGestures { close() } },
            )
            panel(Modifier.weight(1f))
        }
    } else {
        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .pointerInput(Unit) { detectTapGestures { } }
                .semantics { paneTitle = name },
        ) {
            ClosePageBar(title = title, below = 13.dp, onClose = close)
            if (low) {
                Row(Modifier.weight(1f)) {
                    if (leftHanded) panel(Modifier.weight(1f))
                    passage(::lookUp, Modifier.weight(1f).fillMaxHeight().besideSideBars(passageSides))
                    if (!leftHanded) panel(Modifier.weight(1f))
                }
            } else {
                passage(::lookUp, Modifier.height(PASSAGE_HEIGHT).besideSideBars(passageSides))
                panel(Modifier.weight(1f).padding(top = 14.dp))
            }
        }
    }

    credits?.let { entry ->
        val content by produceState<DictionaryCreditsText?>(null, entry.editionId) { value = onReadCredits?.invoke(entry.editionId) }
        DictionaryCreditsDialog(entry.editionName, content, entry.provenance, onDismiss = { creditsId = null })
    }
}

/** The panel's shape, its scrolling words and its corner. It stands above the keyboard. [key] starts a new answer at its top. */
@Composable
private fun LookupPanel(
    name: String,
    leftHanded: Boolean,
    /** The edges of the screen that the panel touches. */
    sides: WindowInsetsSides,
    icon: ReaderIcon,
    action: String,
    enabled: Boolean,
    onAction: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier,
    key: String,
    /** [cornerRoom] is the width the corner covers beside the words while the keyboard is open, and 0 without it. */
    content: @Composable ColumnScope.(roomHeight: Dp, cornerRoom: Dp) -> Unit,
) {
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime.getBottom(density) > 0
    // Measured, because the corner grows with its word and the text size.
    var cornerWidth by remember { mutableStateOf(0.dp) }
    val shape = if (leftHanded) AbsoluteRoundedCornerShape(topLeft = 46.dp) else AbsoluteRoundedCornerShape(topRight = 46.dp)
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .imePadding()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .pointerInput(Unit) { detectTapGestures { } }
            .testTag("look_up_panel")
            .semantics {
                paneTitle = name
                dismiss { onDismiss(); true }
            },
    ) {
        val room = maxHeight
        val glass = rememberBehindGlass(MaterialTheme.colorScheme.surfaceContainer)
        val scroll = rememberScrollState()
        var place by rememberSaveable(key) { mutableIntStateOf(0) }
        LaunchedEffect(key) {
            val before = place
            scroll.scrollTo(0)
            if (before > 0) {
                // After a turn of the phone the answer comes again. It can be shorter than before, so this does not wait for ever.
                withTimeoutOrNull(ANSWER_COMES_MS) { snapshotFlow { scroll.maxValue }.first { it in before until Int.MAX_VALUE } }
                if (scroll.value == 0) scroll.scrollTo(before)
            }
            snapshotFlow { scroll.value }.collect { place = it }
        }
        // The words stand beside a bar, so only the rest of the corner covers room beside them.
        val bars = WindowInsets.navigationBars
        val direction = LocalLayoutDirection.current
        val bar = with(density) { (if (leftHanded) bars.getLeft(this, direction) else bars.getRight(this, direction)).toDp() }
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            Column(Modifier.fillMaxSize().behindGlass(glass).besideSideBars(sides).verticalScroll(scroll).padding(top = 22.dp, bottom = 102.dp)) {
                content(room - 22.dp, if (keyboard) (cornerWidth - bar).coerceAtLeast(0.dp) else 0.dp)
                // The last row can be touched 1 dp below what it draws, and that must still count as the content.
                Spacer(Modifier.height(2.dp))
            }
        }
        GlassButton(
            icon = icon,
            label = action,
            onClick = onAction,
            modifier = Modifier
                .align(if (leftHanded) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight)
                .onSizeChanged { cornerWidth = with(density) { it.width.toDp() } },
            leftHanded = leftHanded,
            enabled = enabled,
            insets = if (keyboard) WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal) else WindowInsets.navigationBars,
            behind = glass,
        )
    }
}

/** A word saved from this book at [earlier] also counts as saved at [place], so there is no second copy of it. */
internal fun savedAlsoAt(keys: Set<VocabularySaveKey>, bookId: String?, earlier: Int?, place: Int?): Set<VocabularySaveKey> =
    if (bookId == null || earlier == place) {
        keys
    } else {
        keys + keys.filter { it.bookId == bookId && it.startWord == earlier }.map { it.copy(startWord = place) }
    }

/** What happened to each meaning the reader saved. A meaning counts as saved only after storage says so. */
@Stable
internal class MeaningSaves(
    private val scope: CoroutineScope,
    private val stored: () -> Set<VocabularySaveKey>,
    private val store: suspend (LookupMeaning) -> VocabularySaveResult,
    private val onResult: (saved: Boolean) -> Unit = {},
) {
    private val savedNow = mutableStateMapOf<VocabularySaveKey, Unit>()
    private val saving = mutableStateMapOf<VocabularySaveKey, Unit>()
    private val failed = mutableStateMapOf<VocabularySaveKey, String>()

    fun isSaved(key: VocabularySaveKey) = key in stored() || key in savedNow
    fun isSaving(key: VocabularySaveKey) = key in saving
    fun failure(key: VocabularySaveKey): String? = failed[key]
    fun canSave(key: VocabularySaveKey) = !isSaved(key) && !isSaving(key)

    fun save(meaning: LookupMeaning) {
        val key = meaning.key
        if (!canSave(key)) return
        saving[key] = Unit
        failed.remove(key)
        scope.launch {
            // Closing the panel must not stop a save that has started.
            withContext(NonCancellable) {
                val result = runCatching { store(meaning) }.getOrElse { VocabularySaveResult.Failed(key, it.message ?: "Could not save meaning") }
                if (result is VocabularySaveResult.Failed) failed[key] = result.message else savedNow[key] = Unit
                saving.remove(key)
                onResult(result !is VocabularySaveResult.Failed)
            }
        }
    }
}
