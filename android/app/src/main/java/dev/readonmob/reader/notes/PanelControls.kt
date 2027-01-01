package dev.readonmob.reader.notes

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.relocation.BringIntoViewModifierNode
import androidx.compose.ui.relocation.bringIntoView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.GlassButton
import dev.readonmob.reader.LeavesByItself
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderSwitchMark
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.rememberReaderHaptics
import dev.readonmob.reader.rememberMotionSpec
import dev.readonmob.reader.swipeAway
import kotlin.math.max
import kotlin.math.min

/** The space that ReaderPanelHost leaves at the sides and the top of its panel. */
private val PANEL_SPACE = 28.dp

/** The most of the screen's height that ReaderPanelHost gives its panel. */
private const val PANEL_SCREEN_SHARE = 0.9f

/** The words of a panel whose rows run to the edges of the screen. Each child adds its own space at the sides and the top. */
@Composable
internal fun WidePanel(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.layout { measurable, constraints ->
            val space = PANEL_SPACE.roundToPx()
            val width = constraints.maxWidth + 2 * space
            val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
            layout(constraints.maxWidth, (placeable.height - space).coerceAtLeast(0)) { placeable.place(-space, -space) }
        },
        content = content,
    )
}

/** Reaches the sides of a panel whose rows keep the space of ReaderPanelHost. */
internal fun Modifier.toPanelSides(): Modifier = layout { measurable, constraints ->
    val space = PANEL_SPACE.roundToPx()
    val placeable = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + 2 * space, maxWidth = constraints.maxWidth + 2 * space))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-space, 0) }
}

/** Moves something up over the free space of the row above it. */
internal fun Modifier.pullUp(by: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val up = by.roundToPx()
    layout(placeable.width, (placeable.height - up).coerceAtLeast(0)) { placeable.place(0, -up) }
}

/** A switch with its name. The name is part of the touch area. */
@Composable
internal fun PanelSwitch(label: String, on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val touches = remember { MutableInteractionSource() }
    val focused by touches.collectIsFocusedAsState()
    val haptics = rememberReaderHaptics()
    Row(
        modifier
            .toggleable(value = on, interactionSource = touches, indication = null, role = Role.Switch) { haptics.turned(it); onChange(it) }
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(label, Modifier.weight(1f, fill = false), style = ReaderType.title(fontSize = 17.sp, lineHeight = 24.sp).fullLines(), color = colors.onSurface)
        ReaderSwitchMark(on, focused)
    }
}

/** The room beside the glass button in a panel, in dp. */
private const val CORNER_WIDTH = 122f

/** A panel's main action in its bottom corner, above an open keyboard. Put it in the corner of a ReaderPanelHost. */
@Composable
internal fun PanelCorner(icon: ReaderIcon, label: String, onClick: () -> Unit, enabled: Boolean = true) {
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    GlassButton(
        icon, label, onClick, Modifier.imePadding(), LocalLeftHanded.current, enabled,
        // Phone buttons at the side stay there while the keyboard is open.
        insets = if (keyboard) WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal) else WindowInsets.navigationBars,
    )
}

/** With larger text the last row needs the whole width, so it moves above the button. */
@Composable
internal fun cornerNeedsItsOwnRow(): Boolean = LocalDensity.current.fontScale >= 1.29f

/** Free space under a panel's last row when the row stands above the glass button. */
internal val CORNER_ROOM = 128.dp

/** A row beside the glass button. It stands on the other side of the panel. */
@Composable
internal fun BesideCorner(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val leftHanded = LocalLeftHanded.current
    val corner = if (cornerNeedsItsOwnRow()) PANEL_SPACE else (CORNER_WIDTH + 8).dp
    Box(
        modifier.fillMaxWidth().absolutePadding(left = if (leftHanded) corner else PANEL_SPACE, right = if (leftHanded) PANEL_SPACE else corner),
        contentAlignment = if (leftHanded) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft,
    ) { content() }
}

/**
 * The last rows of a panel that has a text field. The keyboard makes the panel longer than its room, and the rows then scroll
 * under the glass button. They keep free of its side only while the keyboard is open. They always take the whole width, so a
 * control at the far edge stays there.
 */
@Composable
internal fun RowsAboveKeyboard(spacing: Dp, content: @Composable ColumnScope.() -> Unit) {
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val corner = if (keyboard) (CORNER_WIDTH + 8).dp - PANEL_SPACE else 0.dp
    val leftHanded = LocalLeftHanded.current
    Column(
        Modifier.fillMaxWidth().absolutePadding(left = if (leftHanded) corner else 0.dp, right = if (leftHanded) 0.dp else corner),
        verticalArrangement = Arrangement.spacedBy(spacing),
        content = content,
    )
}

/**
 * For a text field in a panel. The panel scrolls in a box that runs on behind the keyboard, so the typed line can end up behind
 * the keyboard or the glass button. While the keyboard is open, the field asks for that much free room under its cursor.
 */
@Composable
internal fun Modifier.cursorAboveCorner(): Modifier {
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime.getBottom(density)
    return this then RoomUnderCursor(if (keyboard > 0) keyboard + with(density) { CORNER_ROOM.roundToPx() } else 0)
}

private data class RoomUnderCursor(val room: Int) : ModifierNodeElement<RoomUnderCursorNode>() {
    override fun create() = RoomUnderCursorNode(room)

    override fun update(node: RoomUnderCursorNode) {
        node.room = room
    }
}

private class RoomUnderCursorNode(var room: Int) : Modifier.Node(), BringIntoViewModifierNode {
    override suspend fun bringIntoView(childCoordinates: LayoutCoordinates, boundsProvider: () -> Rect?) {
        bringIntoView {
            boundsProvider()?.takeIf { isAttached && childCoordinates.isAttached }?.let { asked ->
                val own = requireLayoutCoordinates()
                val line = asked.translate(own.localPositionOf(childCoordinates, Offset.Zero))
                // A phone on its side has less room than this. Asking for no more than the panel's height puts the line at the top.
                val most = line.top + own.findRootCoordinates().size.height * PANEL_SCREEN_SHARE
                if (room == 0) line else line.copy(bottom = max(line.bottom, min(line.bottom + room, most)))
            }
        }
    }
}

/** Room under a panel's last line, so the glass button covers nothing. */
@Composable
internal fun panelFoot(drawn: Dp): Dp {
    val inset = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }
    return (drawn - 16.dp - inset).coerceAtLeast(0.dp)
}

/** Says what just happened, above the bottom bar, with the way back. */
@Composable
internal fun NotesNoticeBar(notice: NotesNotice?, onUndo: () -> Unit, onDismiss: () -> Unit) {
    if (notice?.undo != null) LeavesByItself(notice, onDismiss)
    var shown by remember { mutableStateOf(notice) }
    if (notice != null) shown = notice
    val fade = rememberMotionSpec<Float>(120)
    AnimatedVisibility(visible = notice != null, enter = fadeIn(fade), exit = fadeOut(fade)) {
        shown?.let {
            NoticeBar(stringResource(it.message), onDismiss, onUndo.takeIf { _ -> it.undo != null })
        }
    }
}

/** One message in a plain bar with a cross, and **Undo** if there is a way back. */
@Composable
internal fun NoticeBar(message: String, onDismiss: () -> Unit, onUndo: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val left = LocalLeftHanded.current
    val shape = if (left) RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp, topEnd = 4.dp, bottomEnd = 4.dp)
    else RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = 28.dp, bottomEnd = 28.dp)
    val action: @Composable () -> Unit = {
        if (onUndo != null) {
            WordButton(stringResource(R.string.notes_undo), onUndo, Modifier.padding(horizontal = 8.dp), colors.primary, contentAlignment = Alignment.Center)
        } else ReaderIconButton(ReaderIcon.CLOSE, stringResource(R.string.import_dismiss), onDismiss)
    }
    Row(
        Modifier
            .swipeAway(onDismiss)
            .padding(horizontal = 22.dp, vertical = 8.dp)
            .fillMaxWidth()
            .shadow(6.dp, shape, clip = false)
            .background(colors.surfaceContainer, shape)
            .heightIn(min = 56.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (left) action()
        Text(
            text = message,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = ReaderType.ui(fontSize = 16.sp, lineHeight = 22.sp),
            color = colors.onSurface,
        )
        if (!left) action()
    }
}
