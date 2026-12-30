package dev.readonmob.reader.notes

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import dev.readonmob.reader.rememberMotionSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines

private val JOURNAL_TOP_BAR_START = 48.dp

@Composable
internal fun JournalTopBar(
    startLabel: String,
    onStart: () -> Unit,
    statusBar: Dp,
    actionLabel: String? = null,
    beforeEnd: @Composable () -> Unit = {},
) {
    val topPad = (JOURNAL_TOP_BAR_START - statusBar).coerceAtLeast(0.dp)
    val style = ReaderType.title(fontSize = 16.sp, lineHeight = 24.sp).fullLines()
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = topPad, start = 28.dp, end = 28.dp)
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.weight(1f, fill = false).heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClickLabel = actionLabel, onClick = onStart),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(startLabel, color = quiet, style = style)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            beforeEnd()
        }
    }
}

@Composable
internal fun journalRowPlacement(): FiniteAnimationSpec<IntOffset> = rememberMotionSpec(150)

@Composable
internal fun Modifier.journalListFade(state: LazyListState): Modifier {
    val background = MaterialTheme.colorScheme.background
    return drawWithContent {
        drawContent()
        if (state.canScrollForward) {
            val height = 32.dp.toPx().coerceAtMost(size.height)
            drawRect(
                Brush.verticalGradient(listOf(background.copy(alpha = 0f), background), size.height - height, size.height),
                topLeft = Offset(0f, size.height - height),
                size = Size(size.width, height),
            )
        }
    }
}
