package dev.readonmob.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.GlassButton
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.behindGlass
import dev.readonmob.reader.rememberBehindGlass
import dev.readonmob.reader.text.LOW_WINDOW

/** The wheel's settings as named rows. Choices are a radio group, a slider has minus and plus, and an action is a row. */
@Composable
internal fun WheelList(settings: List<WheelSetting>, action: String, onAction: () -> Unit, leftHanded: Boolean, modifier: Modifier = Modifier) {
    val glass = rememberBehindGlass()
    BoxWithConstraints(modifier) {
        // In a low window the rows that the corner could cover end beside it.
        val density = LocalDensity.current
        val direction = LocalLayoutDirection.current
        val bars = WindowInsets.navigationBars
        val bar = with(density) { (bars.getLeft(this, direction) + bars.getRight(this, direction)).toDp() }
        val clear = LocalConfiguration.current.screenHeightDp < LOW_WINDOW && cornerClear(maxWidth.value, bar.value, density.fontScale)
        val window = maxHeight
        val row: @Composable (Int) -> Unit = { index ->
            val setting = settings[index]
            when (val outer = setting.outer) {
                is WheelOuter.Choices -> ChoiceRow(setting.name, outer)
                is WheelOuter.Slider -> StepRow(setting, outer)
                is WheelOuter.Action -> WordButton(outer.label, outer.onRun, Modifier.fillMaxWidth().padding(vertical = 4.dp))
            }
        }
        val scrolled = Modifier
            .fillMaxSize()
            .behindGlass(glass)
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
        if (clear) {
            Box(scrolled) { RowsBesideCorner(settings.size, window, leftHanded, row) }
        } else {
            Column(scrolled.padding(start = LIST_SIDE.dp, end = LIST_SIDE.dp, bottom = 112.dp)) {
                settings.indices.forEach { row(it) }
            }
        }
        GlassButton(
            icon = ReaderIcon.CHECK,
            label = action,
            onClick = onAction,
            modifier = Modifier.align(if (leftHanded) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight),
            leftHanded = leftHanded,
            behind = glass,
        )
    }
}

/** The rows of a low window. Each is first measured at both widths, unseen, to know which of them the corner could cover. */
@Composable
private fun RowsBesideCorner(count: Int, window: Dp, leftHanded: Boolean, row: @Composable (Int) -> Unit) {
    val bottom = WindowInsets.navigationBars.getBottom(LocalDensity.current)
    SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
        val side = LIST_SIDE.dp.roundToPx()
        val end = CORNER_ROW_END.dp.roundToPx()
        val full = Constraints(maxWidth = constraints.maxWidth - side * 2)
        val short = Constraints(maxWidth = constraints.maxWidth - side - end)
        val heights = mutableMapOf<Pair<Int, Boolean>, Int>()
        val beside = rowsBesideCorner(count, window.roundToPx(), cornerReach(bottom.toDp().value).dp.roundToPx(), side + bottom) { index, narrow ->
            heights.getOrPut(index to narrow) {
                val unseen = subcompose(index to narrow) { Box(Modifier.clearAndSetSemantics {}) { row(index) } }
                unseen.first().measure(if (narrow) short else full).height
            }
        }
        val rows = List(count) { subcompose(it) { row(it) }.first().measure(if (beside[it]) short else full) }
        layout(constraints.maxWidth, rows.sumOf { it.height } + side) {
            var y = 0
            rows.forEachIndexed { index, placeable ->
                placeable.place(if (leftHanded && beside[index]) end else side, y)
                y += placeable.height
            }
        }
    }
}

private val RowName = ReaderType.title(fontSize = 17.sp, lineHeight = 24.sp)

@Composable
private fun ChoiceRow(name: String, choices: WheelOuter.Choices) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(vertical = 8.dp)) {
        Text(name, style = RowName)
        FlowRow(
            modifier = Modifier.padding(top = 4.dp).semantics { contentDescription = name }.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            choices.items.forEach { item ->
                val chosen = item.id == choices.chosenId
                val fill = item.colors?.fill ?: if (chosen) colors.primary else colors.surfaceVariant
                val ink = item.colors?.ink ?: if (chosen) colors.onPrimary else colors.onSurface
                Box(
                    modifier = Modifier
                        .then(if (item.colors != null && chosen) Modifier.border(4.dp, colors.primary, RoundEnd).padding(6.dp) else Modifier)
                        .heightIn(min = 48.dp)
                        .background(fill, RoundEnd)
                        .clip(RoundEnd)
                        .selectable(selected = chosen, enabled = item.enabled, role = Role.RadioButton) { choices.onChoose(item.id) }
                        .semantics { contentDescription = item.name }
                        .padding(start = 16.dp, end = 24.dp, top = 8.dp, bottom = 8.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(item.name, color = if (item.enabled) ink else ink.copy(alpha = 0.4f), style = RowName, fontFamily = item.font)
                }
            }
        }
    }
}

@Composable
private fun StepRow(setting: WheelSetting, slider: WheelOuter.Slider) {
    fun moved(steps: Int) = slider.onChange((slider.value + steps * slider.step).coerceIn(slider.range))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = setting.name
                stateDescription = setting.value
                progressBarRangeInfo = ProgressBarRangeInfo(
                    slider.value.toFloat(),
                    slider.range.first.toFloat()..slider.range.last.toFloat(),
                    // One swipe in TalkBack is one step.
                    steps = ((slider.range.last - slider.range.first) / slider.step - 1).coerceAtLeast(0),
                )
                setProgress { target ->
                    slider.onChange(WheelGeometry.nearestStep(target, slider.range, slider.step))
                    true
                }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(setting.name, style = RowName)
            Text(setting.value, color = MaterialTheme.colorScheme.onSurfaceVariant, style = ReaderType.ui(fontSize = 16.sp, lineHeight = 24.sp))
        }
        StepButton("−", stringResource(R.string.wheel_less, setting.name), slider.value > slider.range.first) { moved(-1) }
        StepButton("+", stringResource(R.string.wheel_more, setting.name), slider.value < slider.range.last) { moved(1) }
    }
}

@Composable
private fun StepButton(sign: String, name: String, enabled: Boolean, onClick: () -> Unit) {
    WordButton(
        label = sign,
        onClick = onClick,
        modifier = Modifier.semantics { contentDescription = name },
        enabled = enabled,
        style = ReaderType.title(fontSize = 24.sp, lineHeight = 28.sp),
        contentAlignment = Alignment.Center,
    )
}
