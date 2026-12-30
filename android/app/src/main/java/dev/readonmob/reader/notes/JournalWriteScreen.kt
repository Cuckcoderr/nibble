package dev.readonmob.reader.notes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.GLASS_SIZE
import dev.readonmob.reader.glassBottom
import dev.readonmob.reader.GlassButton
import dev.readonmob.reader.LetterCursor
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.NoFieldCursor
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderPanelHost
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.StatusNoticeBanner
import dev.readonmob.reader.TextPromptDialog
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.appearance.ReadingFont
import dev.readonmob.reader.appearance.ReadingFonts
import dev.readonmob.reader.behindGlass
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.profile.fact
import dev.readonmob.reader.rememberBehindGlass
import dev.readonmob.reader.text.PageTitle
import dev.readonmob.reader.text.besideSideBars
import dev.readonmob.reader.text.pageBar
import java.time.LocalDate

/** Free beside the words that stand at the height of the glass button. */
private val GLASS_SPACE = 112.dp

/** The date and "Draft saved" need a screen this many dp wide at the ordinary text size to share a line. */
private const val ONE_LINE_WIDTH = 360f

/** Passage attached to a journal entry being written. */
@Immutable
internal data class JournalAttachedPassage(
    val excerpt: String?,
    val bookTitle: String?,
    val noteBody: String? = null,
    val isOrphaned: Boolean = false,
    val marker: HighlightMarker = HighlightMarker.SKY,
    val source: JournalSource? = null,
)

/** Actions reported by the Journal Writing screen. */
internal data class JournalWriteActions(
    val onSave: () -> Unit,
    val onKeepDraft: () -> Unit,
    val onDiscard: () -> Unit,
    val onFlushDraft: () -> Unit,
    val onSelectBook: (String) -> Unit,
    val onCreateBook: (String) -> Unit,
    val onAttachNote: (SlipItem) -> Unit,
    val onRemovePassage: () -> Unit,
    val onSaveCopyToBook: (String) -> Unit,
    val onCloseConflict: () -> Unit,
    val onRetry: () -> Unit = onFlushDraft,
)

/**
 * Screen 3: Writing a journal entry. Date, optional passage slip, reader's writing in Literata via TextFieldState,
 * "Add from Notes" and the glass button Save above the keyboard.
 * Matches docs/design/identity/approved/09-journal-write.jpg.
 */
@Composable
internal fun JournalWriteScreen(
    textFieldState: TextFieldState,
    bookName: String,
    canChangeBook: Boolean,
    books: List<JournalBookCard>,
    dateMillis: Long,
    passage: JournalAttachedPassage?,
    /** Read only while "Add from Notes" is open. */
    notes: @Composable () -> JournalNotes,
    status: WritingStatus,
    busy: Boolean,
    dirty: Boolean,
    canSave: Boolean,
    actions: JournalWriteActions,
    autoFocus: Boolean = true,
    nowYear: Int = LocalDate.now().year,
    modifier: Modifier = Modifier,
    currentJournalId: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    val leftHanded = LocalLeftHanded.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    var pickingNote by rememberSaveable { mutableStateOf(false) }
    val filter = rememberSaveable(saver = JournalNoteFilter.Saver) { JournalNoteFilter() }
    var choosingBook by rememberSaveable { mutableStateOf(false) }
    var creatingBook by rememberSaveable { mutableStateOf(false) }
    var showSource by rememberSaveable { mutableStateOf(false) }

    val conflict = status == WritingStatus.CONFLICT
    val linked = passage != null && (!passage.excerpt.isNullOrBlank() || !passage.bookTitle.isNullOrBlank() || passage.isOrphaned)
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val bottomInsets = if (keyboardOpen) {
        WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal)
    } else {
        WindowInsets.navigationBars
    }

    fun requestClose() {
        keyboard?.hide()
        when {
            pickingNote -> if (!filter.back()) pickingNote = false
            choosingBook -> choosingBook = false
            showSource -> showSource = false
            // The words are kept as a draft without a question. The bin beside the draft throws it away.
            dirty && canSave -> actions.onKeepDraft()
            else -> actions.onDiscard()
        }
    }

    BackHandler(onBack = ::requestClose)

    val panelOpen = pickingNote || choosingBook
    // The panel keeps its rows and its title until it has closed.
    val lastPanel = remember { mutableStateOf(pickingNote to passage.takeIf { linked }) }
    if (panelOpen) lastPanel.value = pickingNote to passage.takeIf { linked }
    val (showsNotes, attachment) = lastPanel.value
    val latestNotes = remember { mutableStateOf<JournalNotes?>(null) }
    if (pickingNote) latestNotes.value = notes()
    val pickable = latestNotes.value
    val shownNotes = remember(pickable?.list, filter.bookId) { pickable?.list?.newestFirst(filter.bookId).orEmpty() }
    val panelTitle = stringResource(if (showsNotes) R.string.journal_pick_note_title else R.string.journal_change_book)

    ReaderPanelHost(
        open = panelOpen,
        title = panelTitle,
        onClose = { pickingNote = false; choosingBook = false },
        leftHanded = leftHanded,
        list = {
            if (showsNotes && pickable != null) {
                notePicker(
                    notes = pickable,
                    shown = shownNotes,
                    filter = filter,
                    attachment = attachment,
                    onPick = { picked ->
                        pickingNote = false
                        actions.onAttachNote(picked)
                    },
                    onRemovePassage = {
                        pickingNote = false
                        actions.onRemovePassage()
                    },
                )
            } else {
                bookPicker(
                    books = books,
                    currentJournalId = currentJournalId,
                    onChoose = { id ->
                        choosingBook = false
                        actions.onSelectBook(id)
                    },
                    onCreate = {
                        choosingBook = false
                        creatingBook = true
                    },
                )
            }
        },
        modifier = modifier.fillMaxSize().background(colors.background),
    ) {
        val glass = rememberBehindGlass()
        Box(
            Modifier
                .fillMaxSize()
                .background(colors.background)
                .imePadding(),
        ) {
            Column(Modifier.fillMaxSize().behindGlass(glass)) {
                WriteTopBar(
                    bookName = bookName,
                    canChangeBook = canChangeBook,
                    onClose = ::requestClose,
                    onChooseBook = { keyboard?.hide(); choosingBook = true },
                )

                val scroll = rememberScrollState()
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .besideSideBars()
                        .verticalScroll(scroll)
                        .padding(start = 28.dp, end = 28.dp, top = 3.dp, bottom = 48.dp),
                ) {
                    WriteDateAndStatusRow(
                        dateText = JournalDates.writeHeaderDate(dateMillis, nowYear = nowYear),
                        status = status,
                        onRetry = actions.onRetry,
                    )
                    val shownPassage = passage.takeIf { linked }
                    if (shownPassage != null) {
                        Spacer(Modifier.height(14.dp))
                        JournalPassageSlip(
                            excerpt = shownPassage.excerpt,
                            bookTitle = shownPassage.bookTitle,
                            marker = shownPassage.marker,
                            note = shownPassage.noteBody,
                            onClick = { showSource = true },
                        )
                        Spacer(Modifier.height(16.dp))
                    } else {
                        Spacer(Modifier.height(16.dp))
                    }

                    val fieldLabel = stringResource(
                        if (linked) R.string.journal_reflection_optional_hint else R.string.journal_entry_hint,
                    )
                    val family = ReadingFonts.fontFamily(ReadingFont.LITERATA)
                    val proseStyle = ReaderType.ui(
                        fontSize = 21.sp,
                        lineHeight = 32.sp,
                        fontFamily = family,
                        color = colors.onSurface,
                    ).fullLines()

                    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
                    val interaction = remember { MutableInteractionSource() }
                    BasicTextField(
                        state = textFieldState,
                        readOnly = busy || conflict,
                        textStyle = proseStyle,
                        cursorBrush = NoFieldCursor,
                        interactionSource = interaction,
                        onTextLayout = { getResult -> textLayout = getResult() },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 160.dp)
                            .focusRequester(focus)
                            .semantics { if (textFieldState.text.isEmpty()) contentDescription = fieldLabel }
                            .onFocusChanged { if (!it.isFocused && dirty) actions.onFlushDraft() },
                        decorator = { inner ->
                            Box {
                                if (textFieldState.text.isEmpty()) {
                                    Text(
                                        text = fieldLabel,
                                        modifier = Modifier.clearAndSetSemantics {},
                                        style = proseStyle.copy(color = colors.onSurfaceVariant),
                                    )
                                }
                                LetterCursor(textFieldState, colors.primary, 21.sp, interaction, { textLayout }, enabled = !busy && !conflict) { inner() }
                            }
                        },
                    )
                }

                // Dedicated opaque footer keeps scrolling prose above "Add from Notes" at all font scales.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(colors.background)
                        .windowInsetsPadding(bottomInsets),
                ) {
                    val bar = with(LocalDensity.current) { bottomInsets.getBottom(this).toDp() }
                    val buttonCenter = glassBottom(bar.value, keyboardOpen).dp + (GLASS_SIZE / 2).dp
                    val footerHeight = (buttonCenter - bar) * 2
                    val cornerReserve = GLASS_SPACE
                    WordButton(
                        label = stringResource(R.string.journal_add_from_notes),
                        onClick = { keyboard?.hide(); filter.show(null); pickingNote = true },
                        modifier = Modifier
                            .align(if (leftHanded) AbsoluteAlignment.BottomRight else AbsoluteAlignment.BottomLeft)
                            .absolutePadding(
                                left = if (leftHanded) cornerReserve else 28.dp,
                                right = if (leftHanded) 28.dp else cornerReserve,
                            )
                            .heightIn(min = footerHeight),
                        color = colors.onSurface,
                        enabled = !busy && !conflict,
                        style = ReaderType.title(fontSize = 16.sp, lineHeight = 24.sp).fullLines(),
                        contentAlignment = if (leftHanded) Alignment.CenterEnd else Alignment.CenterStart,
                    )
                }
            }

            GlassButton(
                icon = ReaderIcon.CHECK,
                label = stringResource(R.string.look_up_save),
                onClick = actions.onSave,
                modifier = Modifier.align(if (leftHanded) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight),
                leftHanded = leftHanded,
                enabled = canSave && !busy && !conflict,
                behind = glass,
                insets = bottomInsets,
            )
        }
    }

    LaunchedEffect(autoFocus, conflict) {
        if (autoFocus && !conflict) focus.requestFocus()
    }

    if (creatingBook) {
        TextPromptDialog(
            title = stringResource(R.string.journal_new_section),
            label = stringResource(R.string.journal_section_title_hint),
            nameIsUsed = { name -> books.any { it.name.equals(name, ignoreCase = true) } },
            onDismiss = { creatingBook = false },
            onSave = { title ->
                creatingBook = false
                actions.onCreateBook(title)
            },
        )
    }

    if (showSource && passage != null) {
        WriteSourceDialog(
            passage = passage,
            onRemove = { showSource = false; actions.onRemovePassage() },
            onDismiss = { showSource = false },
        )
    }
    if (conflict) {
        WriteConflictDialog(
            books = books,
            onSaveCopyToBook = actions.onSaveCopyToBook,
            onCloseConflict = actions.onCloseConflict,
        )
    }
}

@Composable
private fun WriteTopBar(
    bookName: String,
    canChangeBook: Boolean,
    onClose: () -> Unit,
    onChooseBook: () -> Unit,
) {
    val chooseLabel = stringResource(R.string.journal_change_book)
    Box(Modifier.pageBar(below = 8.dp)) {
        ReaderIconButton(
            icon = ReaderIcon.CROSS,
            contentDescription = stringResource(R.string.journal_close_editor),
            onClick = onClose,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 10.dp),
            tint = MaterialTheme.colorScheme.onSurface,
            iconSize = 26.dp,
        )
        val titleModifier = if (canChangeBook) {
            Modifier
                .align(Alignment.Center)
                .clickable(role = Role.Button, onClickLabel = chooseLabel, onClick = onChooseBook)
                .heightIn(min = 48.dp)
        } else {
            Modifier.align(Alignment.Center)
        }
        Box(titleModifier, contentAlignment = Alignment.Center) {
            PageTitle(bookName)
        }
    }
}

@Composable
private fun WriteDateAndStatusRow(
    dateText: String,
    status: WritingStatus,
    onRetry: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    if (status == WritingStatus.FAILED) {
        StatusNoticeBanner(
            message = stringResource(R.string.diary_failed),
            actionLabel = stringResource(R.string.diary_retry),
            onAction = onRetry,
        )
        Spacer(Modifier.height(10.dp))
    }
    val statusRes = when (status) {
        WritingStatus.SAVING -> R.string.diary_saving
        WritingStatus.SAVED -> R.string.diary_saved
        else -> null
    }
    val date = @Composable { modifier: Modifier ->
        Text(dateText, modifier, style = ReaderType.ui(fontSize = 16.sp, lineHeight = 22.sp).fullLines(), color = colors.fact)
    }
    val saved = @Composable {
        if (statusRes != null) {
            Text(
                text = stringResource(statusRes),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = ReaderType.ui(fontSize = 14.sp, lineHeight = 20.sp).fullLines(),
                color = colors.fact,
                maxLines = 1,
            )
        }
    }
    val fontScale = LocalDensity.current.fontScale
    if (LocalConfiguration.current.screenWidthDp / fontScale >= ONE_LINE_WIDTH) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            date(Modifier.weight(1f, fill = false))
            saved()
        }
    } else {
        date(Modifier)
        // The line is there before its words, so the writing does not move while it is saved.
        Box(Modifier.heightIn(min = with(LocalDensity.current) { 20.sp.toDp() })) { saved() }
    }
}
