package dev.readonmob.reader.text

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconMark
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.WheelGlass
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.nextColor
import dev.readonmob.reader.data.of
import dev.readonmob.reader.prefersList
import kotlin.math.max
import kotlin.math.min

/** What the reader can do with chosen words or with a mark. [onRemove] is null while the words carry no mark. */
internal class SelectionActions(
    val onChoose: (BookCategory) -> Unit,
    val onRename: (BookCategory) -> Unit,
    val onNew: () -> Unit,
    val onNote: () -> Unit,
    val onLookup: () -> Unit,
    val onCopy: () -> Unit,
    val onMore: () -> Unit,
    val onRemove: (() -> Unit)? = null,
)

/**
 * Stands over the bottom of the page while words are chosen. The categories and Note are at the thumb, and the other actions
 * are at the far side. [asList] shows the same choices as rows, see [prefersList]. So does a window where those words cannot
 * stand clear of the fan, see [FanGeometry.side].
 */
@Composable
internal fun SelectionPanel(
    categories: List<BookCategory>,
    currentId: String?,
    canMark: Boolean,
    dark: Boolean,
    leftHanded: Boolean,
    asList: Boolean,
    actions: SelectionActions,
    modifier: Modifier = Modifier,
) {
    val name = stringResource(R.string.fan_panel)
    val newColor = remember(categories) { categories.nextColor() }
    val page = modifier
        .fillMaxWidth()
        .background(MaterialTheme.colorScheme.background)
        .pointerInput(Unit) { detectTapGestures { } }
        .semantics { paneTitle = name }
    if (asList) {
        SelectionList(categories, currentId, canMark, newColor, dark, actions, page)
        return
    }
    val density = LocalDensity.current
    val lift = FanGeometry.lift(WindowInsets.navigationBars.getBottom(density) / density.density)
    val thumb = if (leftHanded) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight
    // From the lowest row up, as they stand beside the fan.
    val words = listOfNotNull(
        stringResource(R.string.fan_remove_short).takeIf { actions.onRemove != null },
        stringResource(R.string.reader_page_more),
        stringResource(R.string.reader_copy),
        stringResource(R.string.reader_lookup).takeIf { actions.onRemove == null },
    )
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.merge(sideStyle())
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val side = if (!canMark) {
            FanGeometry.SIDE
        } else {
            with(density) {
                val widths = words.map { measurer.measure(it, style, maxLines = 1).size.width.toDp().value }
                val line = style.lineHeight.toDp().value
                FanGeometry.side(maxWidth.value, widths, row = maxOf(48f, line), line = line)
            }
        }
        if (side == null) {
            SelectionList(categories, currentId, canMark, newColor, dark, actions, page)
        } else {
            FanPanel(categories, currentId, canMark, newColor, dark, leftHanded, lift, thumb, side, actions, page)
        }
    }
}

@Composable
private fun FanPanel(
    categories: List<BookCategory>,
    currentId: String?,
    canMark: Boolean,
    newColor: HighlightMarker?,
    dark: Boolean,
    leftHanded: Boolean,
    lift: Float,
    thumb: Alignment,
    side: SidePlace,
    actions: SelectionActions,
    page: Modifier,
) {
    Box(page.height((FanGeometry.PANEL + lift).dp)) {
        // Above the fan's square, whose empty corner reaches the words in a narrow window.
        Column(
            Modifier
                .zIndex(1f)
                .align(if (leftHanded) AbsoluteAlignment.BottomRight else AbsoluteAlignment.BottomLeft)
                .padding(bottom = (lift + FanGeometry.SIDE_BOTTOM).dp),
        ) {
            val place = Modifier.absolutePadding(
                left = (if (leftHanded) side.end else side.space).dp,
                right = (if (leftHanded) side.space else side.end).dp,
            )
            val gap = side.gap.dp
            if (actions.onRemove == null) SideAction(ReaderIcon.BOOK, stringResource(R.string.reader_lookup), place, gap, actions.onLookup)
            SideAction(ReaderIcon.COPY, stringResource(R.string.reader_copy), place, gap, actions.onCopy)
            SideAction(ReaderIcon.MORE, stringResource(R.string.reader_page_more), place, gap, actions.onMore)
            actions.onRemove?.let {
                val spoken = stringResource(R.string.fan_remove)
                SideAction(ReaderIcon.BIN, stringResource(R.string.fan_remove_short), place.semantics { contentDescription = spoken }, gap, it, MaterialTheme.colorScheme.error)
            }
        }
        if (canMark) {
            CategoryFan(
                categories = categories,
                currentId = currentId,
                newColor = newColor,
                dark = dark,
                leftHanded = leftHanded,
                lift = lift,
                onChoose = actions.onChoose,
                onRename = actions.onRename,
                onNew = actions.onNew,
                modifier = Modifier.align(thumb),
            )
        }
        WheelGlass(ReaderIcon.NOTE, stringResource(R.string.fan_note), actions.onNote, lift.dp, Modifier.align(thumb), leftHanded)
    }
}

@Composable
private fun SideAction(
    icon: ReaderIcon,
    label: String,
    place: Modifier,
    gap: Dp,
    onClick: () -> Unit,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .then(place),
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ReaderIconMark(icon, color = color, size = FanGeometry.SIDE_ICON.dp)
        Text(label, color = color, style = sideStyle(), maxLines = 1)
    }
}

private fun sideStyle() = ReaderType.title(fontSize = 16.sp, lineHeight = 22.sp)

/** The fan as rows, for TalkBack, a keyboard, large text and low windows. */
@Composable
private fun SelectionList(
    categories: List<BookCategory>,
    currentId: String?,
    canMark: Boolean,
    newColor: HighlightMarker?,
    dark: Boolean,
    actions: SelectionActions,
    modifier: Modifier,
) {
    val half = (LocalConfiguration.current.screenHeightDp * 0.55f).dp
    Column(
        modifier
            .heightIn(max = half)
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 28.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (canMark) {
            val rename = stringResource(R.string.fan_rename)
            categories.forEach { category ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CategoryRow(category.name, category.color, dark, category.id == currentId, Modifier.weight(1f)) { actions.onChoose(category) }
                    val spoken = stringResource(R.string.fan_rename_named, category.name)
                    WordButton(rename, { actions.onRename(category) }, Modifier.semantics { contentDescription = spoken })
                }
            }
            if (newColor != null) {
                CategoryRow(stringResource(R.string.fan_new), newColor, dark, chosen = false, Modifier.fillMaxWidth(), actions.onNew)
            } else {
                Text(
                    text = stringResource(R.string.fan_full),
                    modifier = Modifier.padding(vertical = 10.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = ReaderType.ui(fontSize = 16.sp, lineHeight = 22.sp),
                )
            }
        }
        WordButton(stringResource(R.string.fan_note), actions.onNote)
        if (actions.onRemove == null) WordButton(stringResource(R.string.reader_lookup), actions.onLookup)
        WordButton(stringResource(R.string.reader_copy), actions.onCopy)
        WordButton(stringResource(R.string.reader_page_more), actions.onMore)
        actions.onRemove?.let { WordButton(stringResource(R.string.fan_remove), it, color = MaterialTheme.colorScheme.error) }
    }
}

/** A category's name on its own color, with its darker line under it. */
@Composable
internal fun CategoryRow(
    name: String,
    color: HighlightMarker,
    dark: Boolean,
    chosen: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = ReaderTokens.slip(color, dark)
    val blue = MaterialTheme.colorScheme.primary
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .then(if (chosen) Modifier.border(2.5.dp, blue, CategoryShape).padding(4.dp) else Modifier)
            .clip(CategoryShape)
            .background(colors.fill)
            .drawBehind { drawRect(colors.line, Offset(0f, size.height - 3.dp.toPx()), Size(size.width, 3.dp.toPx())) }
            .selectable(selected = chosen, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(name, color = colors.text, style = ReaderType.book(fontSize = 17.sp, lineHeight = 25.sp))
    }
}

private val CategoryShape = RoundedCornerShape(topStart = 7.dp, topEnd = 7.dp, bottomStart = 2.dp, bottomEnd = 2.dp)
