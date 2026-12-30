package dev.readonmob.reader

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A filled main button in the colors of the wide dark action. Blue stays free to mean the current place or choice. */
@Composable
internal fun MainButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape,
        colors = ButtonDefaults.buttonColors(containerColor = colors.inverseSurface, contentColor = colors.inverseOnSurface),
        content = content,
    )
}

@Composable
internal fun ActionTextButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    plus: Boolean = false,
    primaryFilled: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(ReaderTokens.Spacing.controlRadius)
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()

    val baseContent = when {
        !enabled -> colors.onSurface.copy(alpha = READER_DISABLED_LABEL_ALPHA)
        primaryFilled -> colors.inverseOnSurface
        else -> colors.primary
    }
    val displayContent = if (primaryFilled) {
        baseContent
    } else {
        pressShiftedTint(baseContent, isPressed, enabled, colors)
    }
    val baseBg = when {
        !primaryFilled -> Color.Transparent
        enabled -> colors.inverseSurface
        else -> colors.surfaceVariant
    }

    Row(
        modifier = modifier
            .widthIn(min = ReaderTokens.Spacing.minTouchTarget)
            .heightIn(min = ReaderTokens.Spacing.minTouchTarget)
            .readerInteractiveSurface(
                shape = shape,
                baseBackground = baseBg,
                baseBorder = Color.Transparent,
                focusBorderColor = colors.primary,
                pressedOverlay = if (primaryFilled) {
                    colors.inverseOnSurface.copy(alpha = 0.16f)
                } else {
                    colors.onSurface.copy(alpha = 0.08f)
                },
                focusedOverlay = if (primaryFilled) {
                    colors.inverseOnSurface.copy(alpha = 0.08f)
                } else {
                    colors.primary.copy(alpha = 0.10f)
                },
                isPressed = isPressed,
                isFocused = isFocused,
                enabled = enabled,
            )
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = if (primaryFilled) 16.dp else 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        if (plus) ReaderIconMark(ReaderIcon.ADD, color = displayContent)
        Text(
            text = label,
            style = ReaderType.ui(
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
            color = displayContent,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A quieter action as plain words, such as Cancel beside a main action. The words start at the left edge of its space, unless [contentAlignment] says otherwise. */
@Composable
internal fun WordButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
    enabled: Boolean = true,
    style: TextStyle = ReaderType.title(fontSize = 17.sp, lineHeight = 24.sp),
    contentAlignment: Alignment = Alignment.CenterStart,
) {
    Box(
        modifier
            .sizeIn(minWidth = ReaderTokens.Spacing.minTouchTarget, minHeight = ReaderTokens.Spacing.minTouchTarget)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = contentAlignment,
    ) {
        Text(label, color = if (enabled) color else color.copy(alpha = READER_DISABLED_LABEL_ALPHA), style = style)
    }
}

@Composable
internal fun PrimaryWideButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(ReaderTokens.Spacing.controlRadius)
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()

    val baseBg = if (enabled) colors.inverseSurface else colors.surfaceVariant
    val labelColor = if (enabled) {
        colors.inverseOnSurface
    } else {
        colors.onSurface.copy(alpha = READER_DISABLED_LABEL_ALPHA)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .readerInteractiveSurface(
                shape = shape,
                baseBackground = baseBg,
                baseBorder = Color.Transparent,
                focusBorderColor = colors.primary,
                pressedOverlay = colors.inverseOnSurface.copy(alpha = 0.16f),
                focusedOverlay = colors.inverseOnSurface.copy(alpha = 0.08f),
                isPressed = isPressed,
                isFocused = isFocused,
                enabled = enabled,
            )
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = ReaderType.ui(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium),
            color = labelColor,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun ReaderIconButton(
    icon: ReaderIcon,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    filled: Boolean = false,
    enabled: Boolean = true,
    stateDescription: String? = null,
    iconSize: Dp = 20.dp,
    holdLabel: String? = null,
    onHold: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()

    val targetTint = if (enabled) tint else tint.copy(alpha = ReaderTokens.Spacing.disabledAlpha)
    val tintSpec = rememberMotionSpec<Color>(
        baseMs = ReaderMotion.ICON_FILL_MS,
        easing = if (filled) ReaderMotion.enterEasing else ReaderMotion.exitEasing,
    )
    val animatedTint by animateColorAsState(
        targetValue = targetTint,
        animationSpec = tintSpec,
        label = "ReaderIconButtonTint",
    )
    val displayTint = pressShiftedTint(animatedTint, isPressed, enabled, colors)

    Box(
        modifier = modifier
            .sizeIn(
                minWidth = ReaderTokens.Spacing.minTouchTarget,
                minHeight = ReaderTokens.Spacing.minTouchTarget,
            )
            .readerGhostSurface(isPressed = isPressed, isFocused = isFocused, enabled = enabled)
            .combinedClickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onLongClickLabel = holdLabel,
                onLongClick = onHold,
                onClick = onClick,
            )
            .semantics {
                this.contentDescription = contentDescription
                stateDescription?.let { this.stateDescription = it }
            },
        contentAlignment = Alignment.Center,
    ) {
        ReaderIconMark(icon = icon, color = displayTint, filled = filled, size = iconSize)
    }
}

@Composable
private fun ReaderCheckboxMark(
    checked: Boolean,
    enabled: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(4.dp)
    val spec = rememberMotionSpec<Color>(
        baseMs = ReaderMotion.ICON_FILL_MS,
        easing = if (checked) ReaderMotion.enterEasing else ReaderMotion.exitEasing,
    )
    val targetFill = when {
        !checked -> Color.Transparent
        enabled -> colors.primary
        else -> colors.onSurface.copy(alpha = ReaderTokens.Spacing.disabledAlpha)
    }
    val targetBorder = when {
        checked -> targetFill
        enabled -> colors.onSurfaceVariant
        else -> colors.onSurface.copy(alpha = ReaderTokens.Spacing.disabledAlpha)
    }
    val fillColor by animateColorAsState(targetValue = targetFill, animationSpec = spec, label = "CheckboxFill")
    val borderColor by animateColorAsState(targetValue = targetBorder, animationSpec = spec, label = "CheckboxBorder")

    Box(
        modifier = Modifier
            .size(20.dp)
            .background(fillColor, shape)
            .border(1.dp, borderColor, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            ReaderIconMark(
                icon = ReaderIcon.CHECK,
                color = if (enabled) colors.onPrimary else colors.surface,
                size = 16.dp,
            )
        }
    }
}

@Composable
internal fun ReaderCheckboxRow(
    label: String,
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    minHeight: Dp = 52.dp,
    fontSizeSp: Int = 16,
    maxLines: Int = Int.MAX_VALUE,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val effectiveMinHeight = if (minHeight < ReaderTokens.Spacing.minTouchTarget) {
        ReaderTokens.Spacing.minTouchTarget
    } else {
        minHeight
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = effectiveMinHeight)
            .readerGhostSurface(isPressed = isPressed, isFocused = isFocused, enabled = enabled)
            .toggleable(
                value = checked,
                enabled = enabled,
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Checkbox,
                onValueChange = { onToggle() },
            )
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
            style = ReaderType.ui(fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp + 6).sp),
            color = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = READER_DISABLED_LABEL_ALPHA),
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
        ReaderCheckboxMark(checked = checked, enabled = enabled)
    }
}

/** The visual part of a switch. The labelled row owns its action and accessibility state. */
@Composable
internal fun ReaderSwitchMark(
    checked: Boolean,
    focused: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val trackShape = RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = 17.dp, bottomEnd = 17.dp)
    val knobShape = RoundedCornerShape(topStart = 3.dp, bottomStart = 3.dp, topEnd = 13.dp, bottomEnd = 13.dp)
    val knobOffset by animateDpAsState(
        targetValue = if (checked) 30.dp else 4.dp,
        animationSpec = rememberMotionSpec(ReaderMotion.ICON_FILL_MS, ReaderMotion.standardEasing),
        label = "SwitchKnobOffset",
    )
    val track = if (checked) colors.primary else colors.background
    val outline = when {
        focused -> Modifier.border(2.dp, if (checked) colors.onPrimary else colors.primary, trackShape)
        !checked -> Modifier.border(1.5.dp, colors.outline, trackShape)
        else -> Modifier
    }
    Box(
        modifier = modifier
            .size(width = 60.dp, height = 34.dp)
            .background(track, trackShape)
            .then(outline),
    ) {
        Box(
            Modifier
                .offset { IntOffset(knobOffset.roundToPx(), 4.dp.roundToPx()) }
                .size(26.dp)
                .background(if (checked) colors.onPrimary else colors.onSurfaceVariant, knobShape),
        )
    }
}
