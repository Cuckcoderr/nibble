package dev.readonmob.reader

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.profile.mode

private val WordStyle = ReaderType.title(fontSize = 18.sp, lineHeight = 24.sp)
private val SmallWordStyle = WordStyle.copy(fontSize = 17.sp)

/** True for a reader who chose the left hand. Main actions then stand on the left. */
internal val LocalLeftHanded = staticCompositionLocalOf { false }

/**
 * The main action as a wide shape of glass with one round end, on a page that has no list under it. Place it flush to the right edge, or the left edge with [leftHanded].
 * [small] is dark and for a panel, where other actions stand beside it.
 */
@Composable
internal fun EdgeAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leftHanded: Boolean = false,
    enabled: Boolean = true,
    small: Boolean = false,
    side: Dp = 0.dp,
) {
    val inner = if (small) 28.dp else 32.dp
    val outer = (if (small) 40.dp else 60.dp) + side
    val shape = remember(leftHanded) {
        if (leftHanded) {
            AbsoluteRoundedCornerShape(topRightPercent = 50, bottomRightPercent = 50)
        } else {
            AbsoluteRoundedCornerShape(topLeftPercent = 50, bottomLeftPercent = 50)
        }
    }
    Box(
        modifier = modifier
            .sizeIn(minHeight = if (small) 60.dp else 64.dp)
            .mainAction(shape, enabled, onClick, glass = !small)
            .absolutePadding(
                left = if (leftHanded) outer else inner,
                right = if (leftHanded) inner else outer,
                top = 12.dp,
                bottom = 12.dp,
            ),
        contentAlignment = if (leftHanded) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft,
    ) {
        ActionWord(label, enabled, small)
    }
}

@Composable
private fun ActionWord(label: String, enabled: Boolean, small: Boolean) {
    val colors = MaterialTheme.colorScheme
    Text(
        text = label,
        style = if (small) SmallWordStyle else WordStyle,
        color = if (!enabled) colors.onSurfaceVariant else if (small) colors.inverseOnSurface else colors.mode.glass.ink,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Modifier.mainAction(shape: Shape, enabled: Boolean, onClick: () -> Unit, glass: Boolean): Modifier {
    val colors = MaterialTheme.colorScheme
    val look = colors.mode.glass
    val ink = if (glass) look.ink else colors.inverseOnSurface
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val fall = if (glass && enabled) Modifier.dropShadow(shape, Shadow(12.dp, look.shadow, offset = DpOffset(0.dp, 3.dp))) else Modifier
    return this
        .then(fall)
        .readerInteractiveSurface(
            shape = shape,
            baseBackground = if (!enabled) colors.surfaceVariant else if (glass) look.tint.compositeOver(colors.background) else colors.inverseSurface,
            baseBorder = if (glass && enabled) look.shine else Color.Transparent,
            focusBorderColor = colors.primary,
            pressedOverlay = ink.copy(alpha = 0.16f),
            focusedOverlay = ink.copy(alpha = 0.08f),
            isPressed = isPressed,
            isFocused = isFocused,
            enabled = enabled,
            fill = RectangleShape, // The shape already cuts it. A second round drawing costs a shader on the first page that has it.
        )
        .clickable(
            enabled = enabled,
            interactionSource = interactionSource,
            indication = LocalIndication.current,
            role = Role.Button,
            onClick = onClick,
        )
}
