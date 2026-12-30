package dev.readonmob.reader

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private const val RIPPLE_MS = 600L

internal val RoundEnd = RoundedCornerShape(
    topStart = CornerSize(4.dp),
    topEnd = CornerSize(50),
    bottomEnd = CornerSize(50),
    bottomStart = CornerSize(4.dp),
)

/**
 * The same shape as [RoundEnd], drawn from two plain rounded boxes. The first use of a box with uneven corners, or of a
 * clip to one, is slow enough to delay the app's first screen. [color] must be solid because the two boxes overlap.
 */
internal fun Modifier.solidRoundEnd(color: Color): Modifier = drawBehind {
    val small = 4.dp.toPx()
    val end = size.height / 2
    if (size.width < size.height + 2 * small) {
        drawOutline(RoundEnd.createOutline(size, layoutDirection, this), color)
        return@drawBehind
    }
    val rtl = layoutDirection == LayoutDirection.Rtl
    val square = Size(size.width - end, size.height)
    val round = Size(size.width - small, size.height)
    drawRoundRect(color, Offset(if (rtl) end else 0f, 0f), square, CornerRadius(small))
    drawRoundRect(color, Offset(if (rtl) 0f else small, 0f), round, CornerRadius(end))
}

/** Tabs at the top of a screen. The current one is a blue shape with one round end. They scroll sideways when they do not fit, or [wrap] to a second row. [small] is for a screen under a title. */
@Composable
internal fun <T> RoundEndTabs(
    tabs: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    small: Boolean = false,
    wrap: Boolean = false,
) {
    val between = Arrangement.spacedBy(if (small) 2.dp else 4.dp)
    val all = @Composable {
        tabs.forEach { (id, label) ->
            RoundEndTab(label = label, active = id == selected, onClick = { onSelect(id) }, small = small, lines = if (wrap) 2 else 1)
        }
    }
    if (wrap) FlowRow(modifier.selectableGroup(), between) { all() }
    else Row(modifier.horizontalScroll(rememberScrollState()).selectableGroup(), between) { all() }
}

@Composable
private fun RoundEndTab(label: String, active: Boolean, onClick: () -> Unit, small: Boolean, lines: Int) {
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    var touched by remember { mutableStateOf(false) }
    LaunchedEffect(isPressed, isFocused) {
        if (isPressed || isFocused) {
            touched = true
        } else if (touched) {
            // The ripple still needs the clip. After it the plain boxes return, because a path costs time in every frame.
            delay(RIPPLE_MS)
            touched = false
        }
    }
    val inView = remember { BringIntoViewRequester() }
    LaunchedEffect(active) { if (active) inView.bringIntoView() }

    // The touch area is taller than the drawn tab, so the ripple and focus border follow the drawn shape.
    Box(
        modifier = Modifier
            .bringIntoViewRequester(inView)
            .sizeIn(minWidth = ReaderTokens.Spacing.minTouchTarget, minHeight = ReaderTokens.Spacing.minTouchTarget)
            .selectable(
                selected = active,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .heightIn(min = 40.dp)
                .then(
                    if (touched || isPressed || isFocused) {
                        Modifier.readerInteractiveSurface(
                            shape = RoundEnd,
                            baseBackground = if (active) colors.primary else Color.Transparent,
                            baseBorder = Color.Transparent,
                            focusBorderColor = if (active) colors.onSurface else colors.primary,
                            pressedOverlay = (if (active) colors.onPrimary else colors.onSurface).copy(alpha = 0.12f),
                            focusedOverlay = (if (active) colors.onPrimary else colors.primary).copy(alpha = 0.10f),
                            isPressed = isPressed,
                            isFocused = isFocused,
                            enabled = true,
                        )
                    } else if (active) {
                        Modifier.solidRoundEnd(colors.primary)
                    } else {
                        Modifier
                    },
                )
                .indication(interactionSource, LocalIndication.current)
                .padding(horizontal = if (small) 14.dp else 15.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = ReaderType.title(fontSize = if (small) 19.sp else 21.sp, lineHeight = 28.sp).copy(letterSpacing = (-0.2).sp),
                color = if (active) colors.onPrimary else colors.onSurfaceVariant,
                // Only a name wider than the whole row takes a second line.
                maxLines = lines,
                softWrap = lines > 1,
            )
        }
    }
}
