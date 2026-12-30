package dev.readonmob.reader.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.readonmob.reader.GLASS_SIZE
import dev.readonmob.reader.GlassButton
import dev.readonmob.reader.glassBottom
import dev.readonmob.reader.LetterCursor
import dev.readonmob.reader.NoFieldCursor
import dev.readonmob.reader.PanelBack
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.behindGlass
import dev.readonmob.reader.cornerClear
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.CategoryChange
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.dragDownToClose
import dev.readonmob.reader.prefersList
import dev.readonmob.reader.rememberBehindGlass
import dev.readonmob.reader.rememberPanelDrag
import dev.readonmob.reader.text.CategoryNameField
import dev.readonmob.reader.text.CategoryNaming
import dev.readonmob.reader.text.LOW_WINDOW
import dev.readonmob.reader.text.PageTitle
import dev.readonmob.reader.text.besideSideBars
import dev.readonmob.reader.text.pageBar
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.launch

/** Everything the note panel can ask for. The caller owns the draft and the storage. */
internal data class NotePanelActions(
    val onChange: ((NoteEditorSessionState) -> NoteEditorSessionState) -> Unit,
    val onSave: () -> Unit,
    val onClose: () -> Unit,
    val onReloadLatest: () -> Unit,
    val onOverwrite: (Long) -> Unit,
    val onAddCategory: suspend (String) -> CategoryChange,
    val onReplaceMarks: () -> Unit,
    val onKeepMarks: () -> Unit,
)

/** COLOR is the wheel, and CATEGORIES the list that stands in for it and holds the choices about the kept words. */
private enum class NoteStep { WRITE, COLOR, CATEGORIES, NAME }

/**
 * A note under the passage it belongs to. [passage] draws the page's words with the chosen ones in the note's color. The panel
 * stands on the keyboard and grows with the note up to the top bar. Then the note scrolls. While the note is being saved, its
 * field takes no letters, so none can be lost without the reader seeing it. On a phone on its side the keyboard leaves too
 * little height for the page. The panel then takes all of it until the keyboard closes.
 */
@Composable
internal fun NotePanel(
    session: NoteEditorSessionState,
    categories: List<BookCategory>,
    title: String,
    dark: Boolean,
    leftHanded: Boolean,
    asksOverlap: Boolean,
    actions: NotePanelActions,
    passage: @Composable (HighlightMarker?, Modifier) -> Unit,
) {
    val body = rememberTextFieldState(session.body)
    val excerpt = rememberTextFieldState(session.excerpt)
    val catchUp = fieldsLeadTheSession(session, body, excerpt, actions.onChange)
    // The session follows the fields a frame later. Leaving and saving must not miss the last letters.
    val caughtUp = actions.copy(
        onSave = { catchUp(); actions.onSave() },
        onClose = { catchUp(); actions.onClose() },
        onOverwrite = { catchUp(); actions.onOverwrite(it) },
        onReplaceMarks = { catchUp(); actions.onReplaceMarks() },
    )
    var step by rememberSaveable { mutableStateOf(NoteStep.WRITE) }
    var naming by rememberSaveable(stateSaver = CategoryNaming.Saver) { mutableStateOf<CategoryNaming?>(null) }
    val colors = if (prefersList()) NoteStep.CATEGORIES else NoteStep.COLOR
    if (step == NoteStep.NAME && naming == null || step == NoteStep.COLOR) step = colors
    val scope = rememberCoroutineScope()
    val doubleTap = LocalViewConfiguration.current.doubleTapTimeoutMillis
    val turn = remember(doubleTap) { TurnLock(doubleTap) }
    val category = categories.firstOrNull { it.id == session.categoryId }
    val slip = category?.let { ReaderTokens.slip(it.color, dark) }
    val saving = session.commitStatus is NoteCommitStatus.Saving || session.commitStatus is NoteCommitStatus.Saved
    // A low panel has no room for a question and the row under the words.
    val asks = asksOverlap || session.commitStatus is NoteCommitStatus.StaleRevision || session.commitStatus is NoteCommitStatus.Failed
    fun back() {
        when (step) {
            NoteStep.WRITE -> caughtUp.onClose()
            NoteStep.COLOR, NoteStep.CATEGORIES -> step = NoteStep.WRITE
            NoteStep.NAME -> step = colors
        }
    }
    fun addCategory() {
        val open = naming ?: return
        scope.launch {
            open.save(actions.onAddCategory, { _, _ -> CategoryChange.Missing }) { added ->
                actions.onChange { it.withCategory(added.id) }
                turn.turned()
                step = NoteStep.WRITE
                naming = null
            }
        }
    }
    fun name(color: HighlightMarker) {
        // A name that was typed and not added yet waits here.
        naming = CategoryNaming(null, color, naming?.field?.text?.toString().orEmpty())
        turn.turned()
        step = NoteStep.NAME
    }
    val drag = rememberPanelDrag({ back() }, enabled = !saving)
    PanelBack(drag)
    val pane = stringResource(if (session.isEditingExisting) R.string.note_editor_edit_note else R.string.notes_new_note)
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) { detectTapGestures { } }
            .semantics { paneTitle = pane }
            .imePadding(),
    ) {
        val room = maxHeight
        val low = room < LOW_ROOM
        // A phone on its side has little height and much width, so the categories can end beside the corner.
        val density = LocalDensity.current
        val direction = LocalLayoutDirection.current
        val bars = WindowInsets.navigationBars
        val bar = with(density) { (bars.getLeft(this, direction) + bars.getRight(this, direction)).toDp() }
        val listBeside = step == NoteStep.CATEGORIES && !low && LocalConfiguration.current.screenHeightDp < LOW_WINDOW &&
            cornerClear(maxWidth.value, bar.value, density.fontScale)
        Column(if (low) Modifier.fillMaxSize().statusBarsPadding() else Modifier.fillMaxSize()) {
            if (!low) {
                Box(Modifier.pageBar(below = 9.dp)) {
                    ReaderIconButton(
                        icon = ReaderIcon.CROSS,
                        contentDescription = stringResource(R.string.reader_close),
                        // Only the writing page draws the question about an unsaved note.
                        onClick = { step = NoteStep.WRITE; caughtUp.onClose() },
                        modifier = Modifier.align(Alignment.CenterStart).padding(start = 10.dp),
                        tint = MaterialTheme.colorScheme.onSurface,
                        iconSize = 26.dp,
                    )
                    PageTitle(title, Modifier.align(Alignment.Center))
                }
                passage(category?.color, Modifier.weight(1f).padding(bottom = 18.dp).besideSideBars())
            }
            if (step == NoteStep.COLOR) NoteWheel(
                categories, session.categoryId, dark, leftHanded, Modifier.dragDownToClose(drag).then(turn.modifier),
                onChoose = { chosen -> actions.onChange { it.withCategory(chosen.id) } },
                onNew = { name(it) },
                onMore = { turn.turned(); step = NoteStep.CATEGORIES },
                onDone = { turn.turned(); step = NoteStep.WRITE },
            ) else NotePaper(
                modifier = Modifier.dragDownToClose(drag).then(turn.modifier),
                leftHanded = leftHanded,
                room = if (low) room - WindowInsets.statusBars.asPaddingValues().calculateTopPadding() else room - BAR_HEIGHT,
                low = low,
                corner = stringResource(if (step == NoteStep.WRITE) if (saving) R.string.note_editor_saving else R.string.look_up_save else if (step == NoteStep.NAME) R.string.fan_add else R.string.note_done),
                enabled = if (step == NoteStep.WRITE) session.canSave && !saving else true,
                onCorner = {
                    when (step) {
                        NoteStep.WRITE -> caughtUp.onSave()
                        NoteStep.COLOR, NoteStep.CATEGORIES -> { turn.turned(); step = NoteStep.WRITE }
                        NoteStep.NAME -> addCategory()
                    }
                },
                asks = asks && step == NoteStep.WRITE,
                listBeside = listBeside,
                showMarks = step == NoteStep.WRITE && (!low || !asks),
            ) { short, question, listUnder, listClear ->
                when (step) {
                    NoteStep.WRITE -> {
                        NoteMessages(session, category?.name.takeIf { asksOverlap }, caughtUp, question)
                        NoteWords(body, saving, Modifier.weight(1f, fill = false))
                        if (!short && (!low || !asks)) NoteMarks(
                            slip, category?.name, session.starred, session.isQuote, !saving, leftHanded,
                            onStar = { actions.onChange { it.withStarred(!it.starred) } }, onQuote = { actions.onChange { it.withIsQuote(!it.isQuote) } },
                        ) { turn.turned(); step = colors }
                    }
                    NoteStep.CATEGORIES -> NoteChoices(session, categories, excerpt, dark, actions.onChange, listUnder, listClear, Modifier.weight(1f, fill = false)) { name(it) }
                    NoteStep.COLOR -> Unit
                    NoteStep.NAME -> naming?.let { open ->
                        // A small screen with its keyboard has too little height. A shown reason also ends above the corner.
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 28.dp)) {
                            CategoryNameField(open, dark, { addCategory() }, low, under = if (open.problem == null) 72.dp else 84.dp)
                        }
                    }
                }
            }
        }
    }
}

/**
 * A new page of the panel takes no touches for [time] after the touch that opened it, so the second of two quick touches
 * does nothing there. TalkBack and a keyboard send no touches and never wait.
 */
private class TurnLock(private val time: Long) {
    private var touched = 0L
    private var until = 0L

    fun turned() {
        until = touched + time
    }

    val modifier = Modifier.pointerInput(this) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val locked = down.uptimeMillis < until
            var changes = listOf(down)
            while (true) {
                if (locked) changes.forEach { it.consume() }
                touched = changes.maxOf { it.uptimeMillis }
                if (changes.none { it.pressed }) break
                changes = awaitPointerEvent(PointerEventPass.Initial).changes
            }
        }
    }
}

/** The bar with the cross and the title, in the picture. */
private val BAR_HEIGHT = 104.dp

/** Below this height the bar, two lines of the passage and the panel do not fit together. */
private val LOW_ROOM = 260.dp

/** The corner's radius, which a low panel keeps free beside its words. */
private val CORNER = 92.dp

/** Above the panel's words, in the picture. */
private val TOP = 27.dp

/** The row with the color, the star and the quote sign, and the room under it. */
private val ROW = 64.dp

/** Where the note's words start, from the side of the panel. */
private val WORDS_START = 28.dp

/** Under the last row of the categories, in the picture. */
private val LIST_UNDER = 84.dp

/** Under the last row of a list that ends beside the corner. */
private val LIST_END = 8.dp

/** So much of the categories stays in view, two rows and a part of the next. */
private val LIST_SEEN = 120.dp

/** One line of the note. */
private val LINE = 30.sp

/**
 * The fields own their words and the session follows them. Writing the session back would undo newer letters.
 * Returns an action that gives the session what stands in the fields now.
 */
@Composable
private fun fieldsLeadTheSession(
    session: NoteEditorSessionState,
    body: TextFieldState,
    excerpt: TextFieldState,
    onChange: ((NoteEditorSessionState) -> NoteEditorSessionState) -> Unit,
): () -> Unit {
    val latestOnChange by rememberUpdatedState(onChange)
    var loaded by remember { mutableIntStateOf(session.textsLoaded) }
    LaunchedEffect(session.textsLoaded) {
        if (session.textsLoaded > 0) {
            excerpt.setTextAndPlaceCursorAtEnd(session.excerpt)
            body.setTextAndPlaceCursorAtEnd(session.body)
        }
        loaded = session.textsLoaded
    }
    LaunchedEffect(excerpt) {
        snapshotFlow { excerpt.text.toString() }.collect { words -> latestOnChange { if (it.excerpt == words) it else it.withExcerpt(words) } }
    }
    LaunchedEffect(body) {
        snapshotFlow { body.text.toString() }.collect { words -> latestOnChange { if (it.body == words) it else it.withBody(words) } }
    }
    return {
        val excerptNow = excerpt.text.toString()
        val bodyNow = body.text.toString()
        // Words that were just loaded reach the fields a frame later, so the fields are behind and must not win.
        latestOnChange { if (it.textsLoaded != loaded || it.excerpt == excerptNow && it.body == bodyNow) it else it.withExcerpt(excerptNow).withBody(bodyNow) }
    }
}

/** A low window gives the passage this much of the panel's usual height, so two lines of it stay in view. */
private val PASSAGE_ROOM = 110.dp

/**
 * The panel's shape with its corner. It is 216 high in the picture and never taller than [room]. A [low] one fills it.
 * While the panel [asks] something, the question takes the modifier that [content] is given, so it can scroll. When the
 * question and the row under the words do not fit together, the panel is short: the row gives way and the question ends
 * above the corner. A left hand's corner stands where the lines start, so [content] is also given the room to keep under
 * the words. The words keep one line when a small panel has less. [content] also gets the room that a list needs under its
 * last row, and how much of it stands outside the part that scrolls, so that nothing lies under the corner. With
 * [listBeside] the list ends beside the corner instead and takes the panel's whole height. The keyboard ends that.
 */
@Composable
private fun NotePaper(
    modifier: Modifier,
    leftHanded: Boolean,
    room: Dp,
    low: Boolean,
    corner: String,
    enabled: Boolean,
    onCorner: () -> Unit,
    asks: Boolean,
    listBeside: Boolean,
    showMarks: Boolean,
    content: @Composable ColumnScope.(short: Boolean, question: Modifier, listUnder: Dp, listClear: Dp) -> Unit,
) {
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val insets = if (keyboard) WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal) else WindowInsets.navigationBars
    val least = if (low) room.coerceAtLeast(0.dp) else minOf(216.dp, (room - PASSAGE_ROOM).coerceAtLeast(0.dp))
    var height by remember { mutableIntStateOf(Int.MAX_VALUE) }
    var questionHeight by remember { mutableIntStateOf(0) }
    var cornerSize by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    // A bar at the side widens the corner. The words already leave that room, so it is taken off here.
    val direction = LocalLayoutDirection.current
    val cornerWide = cornerSize.width - if (leftHanded) insets.getLeft(density, direction) else insets.getRight(density, direction)
    // Large text makes the corner larger than its usual 92.
    val short = asks && !low && with(density) {
        val end = TOP.roundToPx() + questionHeight
        end + ROW.roundToPx() > height - insets.getBottom(this) ||
            cornerSize.height > CORNER.roundToPx() + 1 && end > height - cornerSize.height
    }
    val endBeside = listBeside && !keyboard
    val wideCorner = maxOf(CORNER, with(density) { cornerWide.toDp() })
    val beside = if (endBeside) wideCorner else if (!low) 0.dp else if (asks) wideCorner else CORNER
    val below = when {
        short -> maxOf(8.dp, with(density) { (cornerSize.height - insets.getBottom(this)).toDp() })
        showMarks -> with(density) {
            val bottomInset = insets.getBottom(this).toDp().value
            (glassBottom(bottomInset, keyboard) - bottomInset + GLASS_SIZE / 2 - 24f).dp
        }
        low -> 2.dp
        else -> 8.dp
    }
    // How high the corner reaches over the end of the panel's content, which has 8 under it.
    val cornerReach = with(density) { (cornerSize.height - insets.getBottom(this)).toDp() } - 8.dp
    // A low panel has its room beside the list.
    val listUnder = if (endBeside) LIST_END else if (low) LIST_UNDER else maxOf(LIST_UNDER, cornerReach)
    val listClear = if (low || endBeside) 0.dp else with(density) {
        val view = height - insets.getBottom(this) - TOP.roundToPx() - 8.dp.roundToPx()
        minOf(cornerReach.roundToPx(), view - LIST_SEEN.roundToPx()).coerceAtLeast(0).toDp()
    }
    // It is drawn over the words. So TalkBack gets all of a choice, also where the field's wider touch area reaches it.
    val question = Modifier.zIndex(1f).verticalScroll(rememberScrollState()).onSizeChanged { questionHeight = it.height }
    val glass = rememberBehindGlass(MaterialTheme.colorScheme.surfaceContainer)
    val shape = if (leftHanded) AbsoluteRoundedCornerShape(topLeft = 46.dp) else AbsoluteRoundedCornerShape(topRight = 46.dp)
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = least, max = room)
            .layout { measurable, constraints ->
                height = constraints.maxHeight
                val placed = measurable.measure(constraints)
                layout(placed.width, placed.height) { placed.place(0, 0) }
            }
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .testTag("note_panel"),
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            Column(
                Modifier.fillMaxWidth().behindGlass(glass).heightIn(min = least).windowInsetsPadding(insets)
                    .absolutePadding(left = if (leftHanded) beside else 0.dp, top = if (low || short) 10.dp else TOP, right = if (leftHanded) 0.dp else beside, bottom = below),
                verticalArrangement = Arrangement.SpaceBetween,
            ) { content(short, question, listUnder, listClear) }
        }
        GlassButton(
            icon = ReaderIcon.CHECK,
            label = corner,
            onClick = onCorner,
            modifier = Modifier.align(if (leftHanded) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight).onSizeChanged { cornerSize = it },
            leftHanded = leftHanded,
            enabled = enabled,
            insets = insets,
            behind = glass,
        )
    }
}

@Composable
private fun NoteWords(field: TextFieldState, saving: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val label = stringResource(R.string.notes_body_hint)
    val style = ReaderType.ui(fontSize = 20.sp, lineHeight = 30.sp)
    val focus = remember { FocusRequester() }
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val interaction = remember { MutableInteractionSource() }
    val scroll = rememberScrollState()
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        state = field,
        modifier = modifier
            .padding(start = WORDS_START, end = 42.dp)
            .fillMaxWidth()
            .focusRequester(focus)
            .semantics { contentDescription = label },
        readOnly = saving,
        textStyle = style.copy(color = colors.onSurface),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        cursorBrush = NoFieldCursor,
        interactionSource = interaction,
        scrollState = scroll,
        onTextLayout = { getResult -> textLayout = getResult() },
        decorator = { words ->
            Box {
                if (field.text.isEmpty()) Text(label, Modifier.clearAndSetSemantics { }, colors.onSurfaceVariant, style = style)
                LetterCursor(field, colors.primary, 20.sp, interaction, { textLayout }, enabled = !saving, scroll) { words() }
            }
        },
    )
}
