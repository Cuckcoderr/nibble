package dev.readonmob.reader.text

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.LeavesByItself
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.rememberMotionSpec
import dev.readonmob.reader.swipeAway

/** Says what just happened to a mark, with Undo beside it. The next passage or another mark closes it. */
@Composable
internal fun MarkUndoBar(
    banner: HighlightUndoBanner?,
    leftHanded: Boolean,
    thumbLabelEdge: Dp,
    previewHeight: Dp?,
    onUndo: () -> Unit,
    onGone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var last by remember { mutableStateOf<HighlightUndoBanner?>(null) }
    if (banner != null) SideEffect { last = banner }
    AnimatedVisibility(
        visible = banner != null,
        modifier = modifier,
        enter = fadeIn(rememberMotionSpec(120)),
        exit = fadeOut(rememberMotionSpec(120)),
    ) {
        val shown = banner ?: last ?: return@AnimatedVisibility
        if (transition.currentState == EnterExitState.Visible && banner != null && banner.errorMessageRes == null && !banner.isUndoing) {
            LeavesByItself(banner, onGone)
        }
        val context = LocalContext.current
        val accessibility = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
        var touchExploration by remember(accessibility) { mutableStateOf(accessibility?.isTouchExplorationEnabled == true) }
        DisposableEffect(accessibility) {
            val listener = AccessibilityManager.TouchExplorationStateChangeListener { touchExploration = it }
            accessibility?.addTouchExplorationStateChangeListener(listener)
            onDispose { accessibility?.removeTouchExplorationStateChangeListener(listener) }
        }
        val edge = if (touchExploration || previewHeight != null) 22.dp else thumbLabelEdge + 16.dp
        val bottom = if (previewHeight != null) previewHeight + 8.dp else if (touchExploration) readerToolbarHeight() else 0.dp
        MarkNotice(
            shown, leftHanded, onUndo = { if (banner != null) onUndo() }, onGone = onGone,
            modifier = Modifier.besideSideBars().absolutePadding(
                left = if (leftHanded) edge else 22.dp,
                right = if (leftHanded) 22.dp else edge,
                bottom = bottom,
            ),
        )
    }
}

@Composable
private fun MarkNotice(banner: HighlightUndoBanner, leftHanded: Boolean, onUndo: () -> Unit, onGone: () -> Unit, modifier: Modifier) {
    val message = banner.errorMessageRes?.let { stringResource(it) }
        ?: banner.category?.let { stringResource(R.string.fan_marked, it.name) }
        ?: stringResource(R.string.fan_removed)
    val colors = MaterialTheme.colorScheme
    val shape = if (leftHanded) AbsoluteRoundedCornerShape(50, 8, 8, 50) else AbsoluteRoundedCornerShape(8, 50, 50, 8)
    val action: @Composable () -> Unit = {
        if (banner.errorMessageRes != null) {
            ReaderIconButton(ReaderIcon.CROSS, stringResource(R.string.reader_notice_dismiss), onGone)
        } else {
            WordButton(
                stringResource(R.string.highlight_undo), onUndo,
                color = colors.primary, enabled = !banner.isUndoing, contentAlignment = Alignment.Center,
            )
        }
    }
    Row(
        modifier.fillMaxWidth().swipeAway(onGone).shadow(6.dp, shape)
            .background(colors.surfaceContainer, shape).heightIn(min = 56.dp)
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leftHanded) action()
        Text(
            text = message,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }.padding(vertical = 4.dp),
            color = colors.onSurface,
            textAlign = if (leftHanded) TextAlign.End else TextAlign.Start,
            style = ReaderType.ui(fontSize = 16.sp, lineHeight = 22.sp),
        )
        if (!leftHanded) action()
    }
}
