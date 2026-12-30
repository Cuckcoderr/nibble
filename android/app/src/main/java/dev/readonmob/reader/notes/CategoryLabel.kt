package dev.readonmob.reader.notes

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.data.BookCategory

private val LINE = 2.5.dp

/** A category's name on its color. With [onChoose] it can be chosen, and the chosen one has a blue ring. */
@Composable
internal fun CategoryLabel(category: BookCategory, modifier: Modifier = Modifier, chosen: Boolean = false, onChoose: (() -> Unit)? = null, horizontalPadding: Dp = 9.dp) {
    val scheme = MaterialTheme.colorScheme
    val colors = ReaderTokens.slip(category.color, dark = scheme.background.luminance() < 0.5f)
    val touches = remember { MutableInteractionSource() }
    val focused by touches.collectIsFocusedAsState()
    Box(
        modifier.then(
            if (onChoose == null) Modifier else Modifier
                .sizeIn(minWidth = ReaderTokens.Spacing.minTouchTarget, minHeight = ReaderTokens.Spacing.minTouchTarget)
                .selectable(selected = chosen, interactionSource = touches, indication = null, role = Role.RadioButton, onClick = onChoose),
        ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = category.name,
            modifier = Modifier
                .drawBehind {
                    label(colors.fill, colors.line)
                    if (chosen || focused) ring(if (chosen) scheme.primary else scheme.onSurface, away = LINE, corner = 12.dp, lower = 7.dp)
                }
                .padding(start = horizontalPadding, top = 3.dp, end = horizontalPadding, bottom = 5.dp),
            color = colors.text,
            style = ReaderType.book(fontSize = 17.sp, lineHeight = 25.sp).fullLines(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A line around something chosen. It starts [away] from its edge. [corner] and [lower] are the corners of its outer side. */
internal fun DrawScope.ring(color: Color, away: Dp, corner: Dp, lower: Dp = corner) {
    val half = LINE.toPx() / 2
    val out = away.toPx() + half
    val top = CornerRadius(corner.toPx() - half)
    val foot = CornerRadius(lower.toPx() - half)
    val line = Path().apply { addRoundRect(RoundRect(Rect(-out, -out, size.width + out, size.height + out), top, top, foot, foot)) }
    drawPath(line, color, style = Stroke(LINE.toPx()))
}

/** The upper corners are rounder than the lower ones. Plain boxes draw it, because one box with uneven corners is slow. */
private fun DrawScope.label(fill: Color, line: Color) {
    val upper = CornerRadius(7.dp.toPx())
    val lower = CornerRadius(2.dp.toPx())
    val half = size.height / 2
    drawRoundRect(fill, size = Size(size.width, size.height - lower.x), cornerRadius = upper)
    drawRoundRect(fill, Offset(0f, half), Size(size.width, half), lower)
    clipRect(top = size.height - LINE.toPx()) { drawRoundRect(line, Offset(0f, half), Size(size.width, half), lower) }
}
