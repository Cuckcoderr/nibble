package dev.readonmob.reader.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.BookCoverCache
import dev.readonmob.reader.BookCoverRequest
import dev.readonmob.reader.CoverLook
import dev.readonmob.reader.GlassButton
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.TextPromptDialog
import dev.readonmob.reader.library.BookPageRow
import dev.readonmob.reader.profile.mode
import dev.readonmob.reader.text.PageTitle
import dev.readonmob.reader.text.besideSideBars
import dev.readonmob.reader.text.pageBar
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.conflate

/** The book keeps this much room for its shadow and the controls under it. */
private const val BOOK_FOOT = 29f

/** The most room that the color wheel takes, and what the Done button needs beside it. */
private val WHEEL = 188.dp
private val DONE_ROOM = 104.dp

/** The book stands a little left of the middle, because its shadow falls to the right. */
private val LargeBookPlace = BiasAbsoluteAlignment(-0.143f, -1f)

/**
 * One journal book, as large as the screen allows, above its name and its color. The reader can change nothing else on it.
 * [onColor] follows the finger over the wheel, and [onColorDone] asks to store what it chose.
 */
@Composable
internal fun JournalCoverScreen(
    book: JournalBookCard,
    failed: Boolean,
    onColor: (String) -> Unit,
    onColorDone: () -> Unit,
    onName: (String) -> Unit,
    onClose: () -> Unit,
    onDone: () -> Unit = onClose,
    onDelete: (() -> Unit)? = null,
    nameIsUsed: (String) -> Boolean = { false },
) {
    val leftHanded = LocalLeftHanded.current
    var naming by rememberSaveable { mutableStateOf(false) }
    val pane = stringResource(R.string.journal_dress_cover)
    val controls = @Composable { modifier: Modifier -> CoverControls(book, leftHanded, onColor, onColorDone, { naming = true }, modifier) }
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .pointerInput(Unit) { detectTapGestures { } }
                .semantics { paneTitle = pane },
        ) {
            Column(Modifier.fillMaxSize()) {
                DressingBar(book.name, failed, below = 9, onClose, onDelete)
                if (LocalConfiguration.current.screenHeightDp < 480) {
                    // Each half touches one edge of the screen, and only a bar at that edge is its matter.
                    val bookSide = if (leftHanded) WindowInsetsSides.Right else WindowInsetsSides.Left
                    val side = if (leftHanded) WindowInsetsSides.Left else WindowInsetsSides.Right
                    val half = Modifier.weight(1f).besideSideBars(side).verticalScroll(rememberScrollState())
                    Row(Modifier.fillMaxWidth()) {
                        if (leftHanded) controls(half)
                        LargeBook(book, Modifier.weight(1f).besideSideBars(bookSide))
                        if (!leftHanded) controls(half)
                    }
                } else {
                    LargeBook(book, Modifier.weight(1f).besideSideBars())
                    controls(Modifier.besideSideBars())
                }
            }
            GlassButton(
                icon = ReaderIcon.CHECK,
                label = stringResource(R.string.diary_done),
                onClick = onDone,
                modifier = Modifier.align(if (leftHanded) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight),
                leftHanded = leftHanded,
            )
        }
        if (naming) {
            TextPromptDialog(
                title = stringResource(R.string.journal_rename_section),
                label = stringResource(R.string.journal_section_title_hint),
                initialValue = book.name,
                nameIsUsed = nameIsUsed,
                onDismiss = { naming = false },
                onSave = {
                    onName(it)
                    naming = false
                },
            )
        }
    }
}

/** The name, the six colors that a journal can start with, and the wheel for every other color. */
@Composable
private fun CoverControls(
    book: JournalBookCard,
    leftHanded: Boolean,
    onColor: (String) -> Unit,
    onColorDone: () -> Unit,
    onRename: () -> Unit,
    modifier: Modifier,
) = BoxWithConstraints(modifier.fillMaxWidth()) {
    val wheel = (maxWidth - EDGE - DONE_ROOM - LIGHT_BAR - WHEEL_GAP).coerceIn(96.dp, WHEEL)
    val swatchWidth = minOf(48.dp, ((maxWidth - (EDGE - 9.dp) * 2) / COLORS.size).coerceAtLeast(0.dp))
    Column {
        BookPageRow(stringResource(R.string.journal_name), book.name, onClick = onRename)
        Text(
            stringResource(R.string.journal_color),
            Modifier.padding(horizontal = EDGE).padding(top = 8.dp).semantics { heading() },
            style = ReaderType.title(fontSize = 17.sp, lineHeight = 24.sp),
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = EDGE - 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            for ((id, name) in COLORS) {
                val said = stringResource(name)
                Swatch(id, said, chosen = JournalBookAppearance.clothArgb(id) == JournalBookAppearance.clothArgb(book.cloth), Modifier.width(swatchWidth)) {
                    onColor(id)
                    onColorDone()
                }
            }
        }
        ColorWheel(
            argb = JournalBookAppearance.clothArgb(book.cloth),
            onColor = { onColor(JournalBookAppearance.clothOf(it)) },
            onDone = onColorDone,
            wheel = wheel,
            leftHanded = leftHanded,
            modifier = Modifier
                .align(if (leftHanded) AbsoluteAlignment.Right else AbsoluteAlignment.Left)
                .padding(horizontal = EDGE)
                .padding(top = 8.dp, bottom = 24.dp)
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
        )
    }
}

@Composable
private fun Swatch(id: String, name: String, chosen: Boolean, modifier: Modifier, onChoose: () -> Unit) {
    val mode = MaterialTheme.colorScheme.mode
    val color = Color(JournalBookAppearance.clothArgb(id))
    Spacer(
        modifier
            .height(48.dp)
            .selectable(chosen, role = Role.RadioButton, onClick = onChoose)
            .semantics { contentDescription = name }
            .drawBehind {
                drawCircle(color, 15.dp.toPx())
                drawCircle(mode.outline, 15.dp.toPx(), style = Stroke(1.dp.toPx()))
                if (chosen) drawCircle(mode.blue, 20.dp.toPx(), style = Stroke(3.dp.toPx()))
            },
    )
}

/** The cross and the name of what is being changed, with a line under them while a change could not be stored. */
@Composable
internal fun DressingBar(title: String, failed: Boolean, below: Int, onClose: () -> Unit, onDelete: (() -> Unit)? = null) {
    Column(Modifier.pageBar(below = below.dp)) {
        Box(Modifier.fillMaxWidth()) {
            ReaderIconButton(
                icon = ReaderIcon.CROSS,
                contentDescription = stringResource(R.string.reader_close),
                onClick = onClose,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 10.dp),
                tint = MaterialTheme.colorScheme.onSurface,
                iconSize = 26.dp,
            )
            PageTitle(title, Modifier.align(Alignment.Center))
            if (onDelete != null) {
                ReaderIconButton(
                    icon = ReaderIcon.BIN,
                    contentDescription = stringResource(R.string.library_shelf_delete_named, title),
                    onClick = onDelete,
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
                    tint = MaterialTheme.colorScheme.error,
                    iconSize = 26.dp,
                )
            }
        }
        if (failed) {
            Text(
                text = stringResource(R.string.diary_failed),
                modifier = Modifier.padding(horizontal = 28.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error,
                style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp).fullLines(),
            )
        }
    }
}

@Composable
private fun LargeBook(book: JournalBookCard, modifier: Modifier) = BoxWithConstraints(modifier.fillMaxWidth()) {
    val words = JournalBookRows.equivalentWords(book)
    val span = Hardcover.standing(1f, words, Hardcover.ORDINARY_RATIO).span
    val width = minOf(maxWidth.value * 238f / 390f, (maxHeight.value - BOOK_FOOT) / Hardcover.ORDINARY_RATIO, (maxWidth.value - 56f) / span)
        .coerceAtLeast(40f)
    val fit = remember(width, words) { Hardcover.standing(width, words, Hardcover.ORDINARY_RATIO) }
    val density = LocalDensity.current.density
    val dark = MaterialTheme.colorScheme.mode === ReaderTokens.Dark
    val request = remember(book.sectionId, book.name, book.cloth, width, words, density, dark) {
        val pixels = (width * density).roundToInt()
        BookCoverRequest(
            coverFile = null, bookId = "journal-large-${book.sectionId}", title = book.name, author = null,
            widthPx = pixels, heightPx = pixels * 3 / 2, look = CoverLook(words, 1f), dark = dark, density = density,
            onShelf = true, journal = true, journalFace = JournalBookAppearance.coverFace(book.cloth),
        )
    }
    val context = LocalContext.current.applicationContext
    // The last book stays until the new one is drawn, so nothing blinks. While the finger moves over the wheel, each drawing is
    // finished and shown, and then only the newest color is drawn.
    var drawn by remember { mutableStateOf(BookCoverCache.peek(request)) }
    val newest by rememberUpdatedState(request)
    LaunchedEffect(Unit) {
        snapshotFlow { newest }.conflate().collect { next -> BookCoverCache.load(context, next)?.let { drawn = it } }
    }
    Spacer(
        Modifier.align(LargeBookPlace).size(fit.span.dp, fit.height.dp).testTag("large_book").drawBehind {
            drawn?.let { drawImage(it.image, Offset(-it.left.toFloat(), size.height - it.fit.height - it.top)) }
        },
    )
}

private val EDGE = 28.dp

private val COLORS = listOf(
    "navy" to R.string.diary_navy, "chestnut" to R.string.diary_chestnut, "sand" to R.string.diary_sand,
    "forest" to R.string.diary_forest, "oxblood" to R.string.diary_oxblood, "charcoal" to R.string.diary_charcoal,
)
