package dev.readonmob.reader.notes

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconMark
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.SlipColors
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.rememberReaderHaptics
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val PASSAGE_LINES = 4
private const val NOTE_LINES = 6
private const val STAR = "star"

/** A line never breaks beside this mark of no width, so the star cannot start a line without the last word. */
private const val WORD_JOINER = "\u2060"
private const val NOTE_DOUBLE_TAP_MS = 250L
private const val PRESSED = 0.14f
private val LINE = 3.dp
private val SMALL_CORNER = 4.dp
private val OUTLINE = 2.5.dp

/** The style of a passage on a slip and in Search. */
@Composable
internal fun passageStyle(): TextStyle = ReaderType.book(fontSize = 17.sp, lineHeight = 26.sp).fullLines()

@Composable
private fun largePassageStyle(): TextStyle = ReaderType.book(fontSize = 18.sp, lineHeight = 27.sp).fullLines()

/**
 * One marked passage, a note, or both, on its category color. A tap opens it and a hold calls [onHold]. Long words are cut
 * and get Show more. [small] is the slip in Search. [outlined] marks the slip that Search opened.
 * [large] is the slip on the page of a finished book, with larger words and the category close under them.
 */
@Composable
internal fun NoteSlip(
    color: HighlightMarker,
    passage: String?,
    note: String?,
    category: String?,
    onOpen: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onHold: (() -> Unit)? = null,
    actions: List<CustomAccessibilityAction> = emptyList(),
    starred: Boolean = false,
    corner: Dp = 28.dp,
    find: String = "",
    small: Boolean = false,
    outlined: Boolean = false,
    large: Boolean = false,
    /** A tap opens the actions of the slip, and a hold its place in the book. */
    tapActs: Boolean = false,
    /** Two taps open the place in the book. One tap then opens the actions of the slip. */
    onDouble: (() -> Unit)? = null,
    /** The star and the quote sign at the foot of the slip. Without it only a star that is on shows, beside the words. */
    signs: SlipSigns? = null,
    draft: Boolean = false,
    /** A hold takes the slip into the hand, to drop it into a bin. */
    held: Modifier = Modifier,
    scrolling: () -> Boolean = { false },
) {
    val scheme = MaterialTheme.colorScheme
    val colors = ReaderTokens.slip(color, dark = scheme.background.luminance() < 0.5f)
    val touches = remember { MutableInteractionSource() }
    val pressed = touches.collectIsPressedAsState()
    val focused = touches.collectIsFocusedAsState()
    val config = LocalViewConfiguration.current
    val tapConfig = remember(config) {
        object : ViewConfiguration by config {
            override val doubleTapTimeoutMillis = NOTE_DOUBLE_TAP_MS
        }
    }
    var pendingTap by remember { mutableStateOf(false) }
    val isScrolling by rememberUpdatedState(scrolling)
    LaunchedEffect(touches, onDouble != null) {
        if (onDouble == null) return@LaunchedEffect
        var clear: Job? = null
        var secondTap = false
        touches.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> {
                    if (pendingTap) {
                        clear?.cancel()
                        pendingTap = false
                        secondTap = true
                    }
                }
                is PressInteraction.Release -> {
                    if (secondTap) {
                        secondTap = false
                    } else {
                        pendingTap = true
                        clear?.cancel()
                        clear = launch {
                            withTimeoutOrNull(NOTE_DOUBLE_TAP_MS) { snapshotFlow { isScrolling() }.first { it } }
                            pendingTap = false
                        }
                    }
                }
                is PressInteraction.Cancel -> {
                    clear?.cancel()
                    pendingTap = false
                    secondTap = false
                }
                else -> Unit
            }
        }
    }
    // The width where the words were too long, and 0 when they fit. A turned phone has another width.
    var cutAt by rememberSaveable(passage, note) { mutableIntStateOf(0) }
    val cut = cutAt != 0
    var whole by rememberSaveable(passage, note) { mutableStateOf(false) }
    val body = note?.takeIf { it.isNotBlank() }
    val words = passage?.takeIf { it.isNotBlank() }
    val passageLabel = stringResource(R.string.notes_open_passage)
    val actsLabel = stringResource(R.string.slip_actions)
    val starInline = starred && signs == null && !(cut && !whole)
    CompositionLocalProvider(LocalViewConfiguration provides if (onDouble != null) tapConfig else config) {
        Column(
            modifier
                .fillMaxWidth()
                .drawBehind {
                    slip(if (!scrolling() && (pressed.value || pendingTap)) colors.copy(fill = lerp(colors.fill, colors.text, PRESSED)) else colors, corner)
                    if (outlined || focused.value) outline(scheme.primary, corner)
                }
                .then(
                    if (onOpen == null) Modifier else Modifier.combinedClickable(
                        interactionSource = touches,
                        indication = null,
                        role = Role.Button,
                        onClickLabel = if (tapActs || onDouble != null) actsLabel else passageLabel,
                        onLongClickLabel = (if (tapActs) passageLabel else actsLabel).takeIf { onHold != null },
                        onLongClick = onHold,
                        onDoubleClick = onDouble?.let { open -> { pendingTap = false; open() } },
                        onClick = { pendingTap = false; if (!scrolling()) onOpen() },
                    ),
                )
                .then(held)
                // TalkBack uses two taps for itself, so it has the passage under two taps and a hold.
                .then(if (onDouble == null) Modifier else Modifier.semantics { onLongClick(passageLabel) { onDouble(); true } })
                .semantics(mergeDescendants = true) { if (actions.isNotEmpty()) customActions = actions }
                .heightIn(min = 48.dp)
                .then(
                    if (small) Modifier.padding(start = 14.dp, top = 11.dp, end = 18.dp, bottom = 14.dp)
                    // The picture has 22 at the end. With 29, "taking / a walk" breaks as drawn. No drawn line is long enough to show it.
                    else if (large) Modifier.padding(start = 16.dp, top = 10.dp, end = 29.dp, bottom = 16.6.dp)
                    else Modifier.padding(start = 16.dp, top = 13.dp, end = 20.dp, bottom = if (signs == null) 16.dp else 6.dp),
                ),
        ) {
            val passageStyle = if (large) largePassageStyle() else passageStyle()
            // At one width the answer only changes to too long. The star moves with it and would change it back.
            val onLaid = { layout: TextLayoutResult, lines: Int ->
                val width = layout.layoutInput.constraints.maxWidth
                if (layout.hasVisualOverflow || layout.lineCount > lines) cutAt = width else if (cutAt != width) cutAt = 0
            }
            if (words != null) {
                Words(words, passageStyle, colors.text, find, if (whole) Int.MAX_VALUE else PASSAGE_LINES, starInline && body == null, passage = true) { onLaid(it, PASSAGE_LINES) }
            } else if (body == null) {
                Text("", minLines = 2, style = passageStyle)
            }
            if (body != null) {
                val style = ReaderType.ui(fontSize = 15.sp, lineHeight = 22.sp).fullLines()
                Box(Modifier.padding(top = if (words != null) 8.dp else 0.dp)) {
                    Words(body, style, colors.text, find, if (whole) Int.MAX_VALUE else NOTE_LINES, starInline, passage = false) { onLaid(it, NOTE_LINES) }
                }
            }
            if (cut) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    WordButton(
                        label = stringResource(if (whole) R.string.notes_show_less else R.string.notes_show_more),
                        onClick = { whole = !whole },
                        color = colors.text,
                        style = ReaderType.title(fontSize = 15.sp, lineHeight = 22.sp),
                    )
                    if (starred && signs == null && !whole) SlipStar(colors.text)
                }
            }
            if (signs != null || draft) {
                val footer = Modifier.padding(top = if (cut) 0.dp else 4.dp)
                SlipFoot(category, draft, starred, signs, colors.text, if (signs == null) footer else footer.layout { measurable, constraints ->
                    val extra = 16.dp.roundToPx()
                    val row = measurable.measure(constraints.copy(maxWidth = constraints.maxWidth + extra))
                    layout(row.width - extra, row.height) { row.placeRelative(0, 0) }
                })
            } else if (category != null) {
                Text(
                    text = category,
                    modifier = Modifier.padding(top = if (cut) 0.dp else if (large) 3.dp else 9.dp),
                    color = colors.text,
                    style = (if (large) ReaderType.title(fontSize = 14.sp, lineHeight = 20.sp) else ReaderType.title(fontSize = 13.sp, lineHeight = 18.sp)).fullLines(),
                )
            }
        }
    }
}

/** What a tap on the two signs of a slip does. */
internal class SlipSigns(val quoted: Boolean, val onQuote: () -> Unit, val onStar: () -> Unit)

/** The category, the word Draft beside a pencil, and the quote sign and the star. An outline is off and a filled sign is on. */
@Composable
private fun SlipFoot(category: String?, draft: Boolean, starred: Boolean, signs: SlipSigns?, color: Color, modifier: Modifier) {
    val style = ReaderType.title(fontSize = 13.sp, lineHeight = 18.sp).fullLines()
    Row(modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        if (category != null) Text(category, Modifier.padding(end = 8.dp).weight(1f, fill = true), color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (draft) {
            ReaderIconMark(ReaderIcon.PENCIL, color = color, size = 16.dp)
            Text(stringResource(R.string.slip_draft), Modifier.padding(start = 4.dp), color, style = style, maxLines = 1)
        }
        if (category == null) Spacer(Modifier.weight(1f))
        if (signs != null) {
            SlipSign(ReaderIcon.QUOTE, R.string.notes_quote_badge, signs.quoted, color, signs.onQuote)
            SlipSign(ReaderIcon.SLIP_STAR, R.string.notes_star, starred, color, signs.onStar)
        }
    }
}

/** It is drawn small and takes touches from 48 dp around it. */
@Composable
internal fun SlipSign(icon: ReaderIcon, name: Int, on: Boolean, color: Color, onTap: () -> Unit, size: Dp = 20.dp, enabled: Boolean = true) {
    val haptics = rememberReaderHaptics()
    val said = stringResource(name)
    val touches = remember { MutableInteractionSource() }
    val pressed = touches.collectIsPressedAsState()
    val focused = touches.collectIsFocusedAsState()
    Box(
        Modifier.size(48.dp)
            .drawBehind {
                if (pressed.value || focused.value) {
                    val inset = 6.dp.toPx()
                    drawRoundRect(color.copy(alpha = PRESSED), Offset(inset, inset),
                        Size(this.size.width - 2 * inset, this.size.height - 2 * inset), CornerRadius(12.dp.toPx()))
                }
            }
            .toggleable(on, touches, indication = null, enabled = enabled, role = Role.Switch) { haptics.turned(it); onTap() }
            .semantics { contentDescription = said },
        contentAlignment = Alignment.Center,
    ) { ReaderIconMark(icon, color = color, filled = on, size = size) }
}

@Composable
private fun Words(text: String, style: TextStyle, color: Color, find: String, maxLines: Int, star: Boolean, passage: Boolean, onLaid: (TextLayoutResult) -> Unit) {
    if (!star) {
        FoundWords(text, find, style, color, maxLines = maxLines, passage = passage, onLaid = onLaid)
        return
    }
    val withStar = remember(text) {
        buildAnnotatedString {
            // After a space or a line break at the end, the star would stand alone again.
            append(text.trimEnd())
            append(WORD_JOINER)
            appendInlineContent(STAR, " ")
        }
    }
    val content = remember(color) {
        val room = Placeholder(width = 1.6.em, height = 1.134.em, placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter)
        mapOf(STAR to InlineTextContent(room) { SlipStar(color, Modifier.padding(start = 7.dp)) })
    }
    Text(
        text = withStar,
        color = color,
        style = style,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        inlineContent = content,
        onTextLayout = onLaid,
    )
}

@Composable
private fun SlipStar(color: Color, modifier: Modifier = Modifier) {
    ReaderIconMark(ReaderIcon.SLIP_STAR, modifier, color, filled = true, size = 17.dp, contentDescription = stringResource(R.string.notes_starred))
}

/**
 * The slip from plain rounded boxes, because one box with uneven corners is slow on its first frame. The boxes overlap, so the
 * fill must be solid.
 */
internal fun DrawScope.slip(colors: SlipColors, corner: Dp) {
    val small = CornerRadius(SMALL_CORNER.toPx())
    val round = corner.toPx().coerceAtMost(size.height / 2)
    if (corner <= SMALL_CORNER) {
        drawRoundRect(colors.fill, cornerRadius = small)
    } else {
        val rtl = layoutDirection == LayoutDirection.Rtl
        drawRoundRect(colors.fill, cornerRadius = CornerRadius(round))
        drawRoundRect(colors.fill, Offset(if (rtl) round else 0f, 0f), Size(size.width - round, size.height), small)
        drawRoundRect(colors.fill, Offset(0f, round), Size(size.width, size.height - round), small)
    }
    val line = LINE.toPx()
    clipRect(top = size.height - line) {
        drawRoundRect(colors.line, Offset(0f, size.height - 4 * line), Size(size.width, 4 * line), small)
    }
}

private fun DrawScope.outline(color: Color, corner: Dp) {
    val small = CornerRadius(SMALL_CORNER.toPx())
    val round = CornerRadius(corner.toPx())
    val rtl = layoutDirection == LayoutDirection.Rtl
    val edge = RoundRect(0f, 0f, size.width, size.height, if (rtl) round else small, if (rtl) small else round, small, small)
    drawPath(Path().apply { addRoundRect(edge) }, color, style = Stroke(OUTLINE.toPx()))
}
