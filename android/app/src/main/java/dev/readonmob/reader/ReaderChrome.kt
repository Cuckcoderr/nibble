package dev.readonmob.reader

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.text.besideSideBars

internal const val READER_DISABLED_LABEL_ALPHA = 0.45f

internal fun Modifier.readerInteractiveSurface(
    shape: Shape,
    baseBackground: Color,
    baseBorder: Color,
    focusBorderColor: Color,
    pressedOverlay: Color,
    focusedOverlay: Color,
    isPressed: Boolean,
    isFocused: Boolean,
    enabled: Boolean,
    fill: Shape = shape,
): Modifier {
    val surfaceColor = when {
        !enabled -> baseBackground
        isPressed -> pressedOverlay.compositeOver(baseBackground)
        isFocused -> focusedOverlay.compositeOver(baseBackground)
        else -> baseBackground
    }
    val borderModifier = when {
        enabled && isFocused -> Modifier.border(2.dp, focusBorderColor, shape)
        baseBorder != Color.Transparent -> Modifier.border(1.dp, baseBorder, shape)
        else -> Modifier
    }
    return this
        .clip(shape)
        .background(surfaceColor, fill)
        .then(borderModifier)
}

@Composable
internal fun Modifier.readerGhostSurface(
    isPressed: Boolean,
    isFocused: Boolean,
    enabled: Boolean = true,
): Modifier {
    val colors = MaterialTheme.colorScheme
    return readerInteractiveSurface(
        shape = RoundedCornerShape(ReaderTokens.Spacing.controlRadius),
        baseBackground = Color.Transparent,
        baseBorder = Color.Transparent,
        focusBorderColor = colors.primary,
        pressedOverlay = colors.onSurface.copy(alpha = 0.08f),
        focusedOverlay = colors.primary.copy(alpha = 0.10f),
        isPressed = isPressed,
        isFocused = isFocused,
        enabled = enabled,
    )
}

internal fun pressShiftedTint(
    baseTint: Color,
    isPressed: Boolean,
    enabled: Boolean,
    colors: ColorScheme,
): Color {
    if (!enabled || !isPressed) return baseTint
    val target = if (baseTint == colors.primary) colors.onSurface else colors.primary
    return lerp(baseTint, target, 0.35f)
}

@Composable
internal fun HairlineDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier,
        thickness = 1.dp,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = ReaderTokens.Spacing.hairlineAlpha),
    )
}

@Composable
internal fun BackBar(
    backLabel: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailingLabel: String? = null,
    onTrailing: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val hasTrailing = trailingLabel != null && onTrailing != null
    val iconColor = pressShiftedTint(colors.onSurfaceVariant, isPressed, enabled = true, colors = colors)
    val textColor = pressShiftedTint(colors.onSurface, isPressed, enabled = true, colors = colors)

    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .besideSideBars()
            .statusBarsPadding()
            .padding(horizontal = ReaderTokens.Spacing.pageEdge)
            .heightIn(min = ReaderTokens.Spacing.minTouchTarget),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .padding(end = if (hasTrailing) 8.dp else 0.dp)
                .widthIn(min = ReaderTokens.Spacing.minTouchTarget)
                .heightIn(min = ReaderTokens.Spacing.minTouchTarget)
                .readerGhostSurface(isPressed = isPressed, isFocused = isFocused)
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClick = onBack,
                )
                .padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ReaderIconMark(ReaderIcon.BACK, color = iconColor)
            Text(
                text = backLabel,
                style = ReaderType.ui(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (hasTrailing) {
            ActionTextButton(label = trailingLabel, onClick = onTrailing)
        }
    }
}

@Composable
internal fun RuledExcerpt(
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(
            Modifier
                .fillMaxHeight()
                .width(ReaderTokens.Spacing.quoteRuleWidth)
                .background(MaterialTheme.colorScheme.primary),
        )
        Text(
            text = text,
            modifier = Modifier.weight(1f),
            style = ReaderType.book(
                fontSize = 20.sp,
                lineHeight = 28.sp,
            ),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
