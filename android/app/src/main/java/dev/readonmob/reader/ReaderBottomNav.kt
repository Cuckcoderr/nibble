package dev.readonmob.reader

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One main screen with its word and its icon. */
internal data class BottomNavTab<T>(val id: T, val labelRes: Int, val icon: ReaderIcon)

private const val WORD = 12f
private const val AROUND_WORD = 4f

/**
 * The five main screens, each an icon above its word. All five have the same room, so nothing moves when another one is
 * chosen. The chosen word is bold. Large words get smaller until each fits its room, and never wrap.
 */
@Composable
internal fun <T> ReaderBottomNav(
    tabs: List<BottomNavTab<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    /** A panel standing on the bar shares its color with it. */
    background: Color = MaterialTheme.colorScheme.background,
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .background(background)
            .navigationBarsPadding(),
    ) {
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        val labels = tabs.map { stringResource(it.labelRes) }
        val widest = remember(labels, density, measurer) {
            val style = ReaderType.ui(fontSize = WORD.sp, fontWeight = FontWeight.Bold)
            labels.maxOf { measurer.measure(it, style, softWrap = false, density = density).size.width } / density.density
        }
        val scale = ((maxWidth.value / tabs.size - AROUND_WORD) / widest).coerceAtMost(1f)
        val fontSize = with(density) { (WORD.sp.toPx() * scale).toSp() }
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            tabs.forEachIndexed { index, tab ->
                val active = tab.id == selected
                val colors = MaterialTheme.colorScheme
                val interactionSource = remember { MutableInteractionSource() }
                val isPressed by interactionSource.collectIsPressedAsState()
                val isFocused by interactionSource.collectIsFocusedAsState()
                val color by animateColorAsState(
                    targetValue = if (active) colors.onSurface else colors.onSurfaceVariant,
                    animationSpec = rememberMotionSpec(
                        baseMs = ReaderMotion.TAB_FADE_MS,
                        easing = if (active) ReaderMotion.enterEasing else ReaderMotion.exitEasing,
                    ),
                    label = "BottomNavWord",
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp)
                        .readerGhostSurface(isPressed = isPressed, isFocused = isFocused)
                        .selectable(
                            selected = active,
                            interactionSource = interactionSource,
                            indication = LocalIndication.current,
                            role = Role.Tab,
                            onClick = { onSelect(tab.id) },
                        )
                        .padding(top = 3.dp, bottom = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    ReaderIconMark(tab.icon, color = color, size = 22.dp)
                    Text(
                        text = labels[index],
                        style = ReaderType.ui(fontSize = fontSize, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium),
                        color = color,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}
