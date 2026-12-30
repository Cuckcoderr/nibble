package dev.readonmob.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal const val PANEL_SCRIM_ALPHA = 0.28f
private const val PANEL_MAX_SCREEN_SHARE = 0.9f
private val PanelPadding = PaddingValues(start = 28.dp, end = 28.dp, top = 28.dp, bottom = 16.dp)

/**
 * A screen with a panel that rises from the bottom. The panel has one round corner on the reader's thumb side. A drag down
 * closes it as Back does.
 *
 * With [dims], the screen behind is darkened and cannot be touched, focused or read aloud until the panel closes.
 * Without it, the screen behind stays in use. Back closes the panel first, then focus returns to [opener].
 * [corner] holds a [GlassButton] in the panel's own bottom corner. It stays there while the panel scrolls, so the panel
 * leaves room for it under its last words. [list] replaces [panel] when the panel can hold more rows than a screen should build.
 */
@Composable
internal fun ReaderPanelHost(
    open: Boolean,
    title: String,
    onClose: () -> Unit,
    panel: @Composable ColumnScope.() -> Unit = {},
    modifier: Modifier = Modifier,
    opener: FocusRequester? = null,
    dims: Boolean = true,
    leftHanded: Boolean = false,
    insets: WindowInsets = WindowInsets.navigationBars.union(WindowInsets.ime),
    corner: (@Composable () -> Unit)? = null,
    list: (LazyListScope.() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val panelFocus = remember { FocusRequester() }
    var wasOpen by remember { mutableStateOf(open) }
    LaunchedEffect(open) {
        if (open) panelFocus.requestFocus() else if (wasOpen) opener?.requestFocus()
        wasOpen = open
    }
    val blocked = open && dims
    BoxWithConstraints(modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (blocked) Modifier.clearAndSetSemantics {} else Modifier)
                .focusProperties { onEnter = { if (blocked) cancelFocusChange() } }
                .focusGroup(),
            content = content,
        )
        if (dims) {
            AnimatedVisibility(
                visible = open,
                enter = fadeIn(rememberMotionSpec(ReaderMotion.SHEET_ENTER_MS)),
                exit = fadeOut(rememberMotionSpec(ReaderMotion.SHEET_EXIT_MS, ReaderMotion.exitEasing)),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.scrim.copy(alpha = PANEL_SCRIM_ALPHA))
                        .pointerInput(onClose) { detectTapGestures { onClose() } },
                )
            }
        }
        AnimatedVisibility(
            visible = open,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(rememberMotionSpec(ReaderMotion.SHEET_ENTER_MS)) { it },
            exit = slideOutVertically(rememberMotionSpec(ReaderMotion.SHEET_EXIT_MS, ReaderMotion.exitEasing)) { it },
        ) {
            val shape = if (leftHanded) {
                AbsoluteRoundedCornerShape(topLeft = 46.dp)
            } else {
                AbsoluteRoundedCornerShape(topRight = 46.dp)
            }
            val drag = rememberPanelDrag(onClose, isOpen = { open })
            val glass = if (corner == null) null else rememberBehindGlass(MaterialTheme.colorScheme.surfaceContainer)
            PanelBack(drag, enabled = open)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .dragDownToClose(drag)
                    .heightIn(max = this@BoxWithConstraints.maxHeight * PANEL_MAX_SCREEN_SHARE)
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .semantics {
                        paneTitle = title
                        dismiss { onClose(); true }
                    }
                    .focusRequester(panelFocus)
                    .focusGroup(),
            ) {
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                    if (list != null) {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().behindGlass(glass),
                            contentPadding = insets.asPaddingValues() + PanelPadding,
                            content = list,
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .behindGlass(glass)
                                .verticalScroll(rememberScrollState())
                                .windowInsetsPadding(insets)
                                .padding(PanelPadding),
                            content = panel,
                        )
                    }
                }
                corner?.let {
                    Box(Modifier.align(if (leftHanded) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight)) {
                        CompositionLocalProvider(LocalBehindGlass provides glass, content = it)
                    }
                }
            }
        }
    }
}
