package dev.readonmob.reader

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalCursorBlinkEnabled
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** Hides the cursor that the text field draws itself. [LetterCursor] draws it instead. */
internal val NoFieldCursor = SolidColor(Color.Transparent)

/**
 * The words of a text field with a cursor as tall as the letters, as in the approved pictures. The field's own cursor is as
 * tall as the line and touches the last letter. After the last letter of a paragraph this one stands 2 dp away from it,
 * on the left in a paragraph that runs from right to left.
 * Between two letters it stays exactly between them. Put it around the words in the field's decorator, and give the field
 * [NoFieldCursor], the same [interaction] and the same [scroll]. [layout] is read only while drawing.
 */
@Composable
internal fun LetterCursor(
    field: TextFieldState,
    color: Color,
    fontSize: TextUnit,
    interaction: InteractionSource,
    layout: () -> TextLayoutResult?,
    enabled: Boolean,
    scroll: ScrollState? = null,
    words: @Composable () -> Unit,
) {
    val focused by interaction.collectIsFocusedAsState()
    val active = enabled && focused && LocalWindowInfo.current.isWindowFocused
    val blinks = LocalCursorBlinkEnabled.current
    var lit by remember { mutableStateOf(true) }
    LaunchedEffect(active, blinks, field) {
        // Every letter and every move starts the blinking again, so the cursor never hides while the reader types.
        snapshotFlow { field.text.toString() to field.selection }.collectLatest {
            lit = true
            while (active && blinks) {
                delay(500)
                lit = !lit
            }
        }
    }
    Box(
        Modifier.drawWithContent {
            drawContent()
            val text = layout()
            if (!active || !lit || text == null || !field.selection.collapsed) return@drawWithContent
            val length = text.layoutInput.text.length
            val at = field.selection.end.coerceIn(0, length)
            val line = text.getLineForOffset(at)
            val letter = fontSize.toPx()
            val bottom = (text.getLineBaseline(line) + letter * 0.24f).coerceAtMost(text.getLineBottom(line))
            val top = (bottom - letter * 1.14f).coerceAtLeast(text.getLineTop(line))
            val afterLetter = at > text.getLineStart(line) && (at == length || text.layoutInput.text[at] == '\n')
            val wide = 2.dp.toPx()
            // The words are only as wide as their longest line, and the cursor may stand beside it.
            val room = maxOf(size.width, text.layoutInput.constraints.maxWidth.toFloat())
            val toLeft = afterLetter && text.getParagraphDirection(at) == ResolvedTextDirection.Rtl
            val away = if (toLeft) -2 * wide else if (afterLetter) wide else 0f
            // A short line that runs to the left ends at the edge of the words, so the cursor stands just outside them.
            val least = if (toLeft) -2 * wide else 0f
            val x = (text.getHorizontalPosition(at, usePrimaryDirection = true) + away)
                .coerceIn(least, (room - wide).coerceAtLeast(0f))
            val scrolled = scroll?.value ?: 0
            clipRect(left = least, right = room) { drawLine(color, Offset(x + wide / 2, top - scrolled), Offset(x + wide / 2, bottom - scrolled), wide) }
        },
    ) { words() }
}
