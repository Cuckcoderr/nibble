package dev.readonmob.reader.text

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import dev.readonmob.reader.PanelBack
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.dragDownToClose
import dev.readonmob.reader.epub.BookPicture
import dev.readonmob.reader.epub.decodePicture
import dev.readonmob.reader.rememberPanelDrag
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MOST_ZOOM = 4f
private const val DOUBLE_TAP_ZOOM = 2.5f
private const val ZOOM_STEP = 1.5f
private const val PINCH_OPENS = 1.15f
private const val SHARP_EDGE = 2560
private const val SHARP_PIXELS = 6_500_000L

/** How large the zoomed picture is and how far it is moved from the middle. */
internal data class PictureView(val scale: Float = 1f, val offset: Offset = Offset.Zero) {
    /**
     * The view after a change of size by [factor] around [focus] and a drag by [pan]. Both are measured from the middle
     * of [room]. The picture, [fitted] at size 1, never leaves a gap that it could fill.
     */
    fun changed(factor: Float, focus: Offset, pan: Offset, fitted: Size, room: Size): PictureView {
        val next = (scale * factor).coerceIn(1f, MOST_ZOOM)
        val moved = focus - (focus - offset) * (next / scale) + pan
        val across = ((fitted.width * next - room.width) / 2f).coerceAtLeast(0f)
        val down = ((fitted.height * next - room.height) / 2f).coerceAtLeast(0f)
        return PictureView(next, Offset(moved.x.coerceIn(-across, across), moved.y.coerceIn(-down, down)))
    }
}

/** Opens the picture when two fingers spread on the page. One finger is left to the page turns. */
@Composable
internal fun Modifier.pinchOpens(enabled: () -> Boolean, onOpen: () -> Unit): Modifier {
    val may by rememberUpdatedState(enabled)
    val open by rememberUpdatedState(onOpen)
    return pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var zoom = 1f
            var opened = false
            do {
                val event = awaitPointerEvent()
                if (!opened && event.changes.count { it.pressed } >= 2 && may()) {
                    zoom *= event.calculateZoom()
                    if (zoom > PINCH_OPENS) {
                        opened = true
                        open()
                    }
                }
                if (opened) event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}

/**
 * The picture over the whole screen. Pinch or double tap changes its size and a drag moves it. The cross, Back or a drag down
 * from the whole picture closes it. [drawn] is the copy that the page shows, which stands here until the sharper one is read.
 */
@Composable
internal fun PictureZoomScreen(picture: BookPicture, drawn: DrawnPicture?, book: File?, onClose: () -> Unit) {
    var sharp by remember(picture) { mutableStateOf<DrawnPicture?>(null) }
    LaunchedEffect(picture, book) {
        if (book == null) return@LaunchedEffect
        sharp = withContext(Dispatchers.IO) {
            decodePicture(book, picture.entry, SHARP_EDGE, SHARP_EDGE, SHARP_PIXELS, SHARP_EDGE).drawn()
        }.takeIf { it.image != null }
    }
    // Kept when the phone turns.
    var scale by rememberSaveable(picture.entry) { mutableFloatStateOf(1f) }
    var across by rememberSaveable(picture.entry) { mutableFloatStateOf(0f) }
    var down by rememberSaveable(picture.entry) { mutableFloatStateOf(0f) }
    var room by remember { mutableStateOf(IntSize.Zero) }
    val shown = sharp ?: drawn
    val image = shown?.image

    // Zoomed in, a drag moves the picture.
    val closing = rememberPanelDrag(onClose, enabled = scale == 1f, leaves = true)
    PanelBack(closing)
    Surface(Modifier.dragDownToClose(closing, first = true).fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            Box(Modifier.pageBar(below = 17.dp)) {
                ReaderIconButton(
                    icon = ReaderIcon.CROSS,
                    contentDescription = stringResource(R.string.reader_close),
                    onClick = onClose,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 10.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                    iconSize = 26.dp,
                )
            }
            val space = room.toSize()
            val fitted = if (image == null || room == IntSize.Zero) {
                Size.Zero
            } else {
                val fit = minOf(space.width / image.width, space.height / image.height)
                Size(image.width * fit, image.height * fit)
            }
            // The gestures below started with an earlier frame, so they read the newest sizes from here.
            val latestFitted by rememberUpdatedState(fitted)
            val latestSpace by rememberUpdatedState(space)
            // The kept place may lie past the edge after the phone turned.
            fun view() = PictureView(scale, Offset(across, down)).changed(1f, Offset.Zero, Offset.Zero, latestFitted, latestSpace)
            fun change(factor: Float, focus: Offset = Offset.Zero, pan: Offset = Offset.Zero) {
                val next = view().changed(factor, focus, pan, latestFitted, latestSpace)
                scale = next.scale
                across = next.offset.x
                down = next.offset.y
            }
            val zoomIn = stringResource(R.string.reader_picture_zoom_in)
            val zoomOut = stringResource(R.string.reader_picture_zoom_out)
            val name = picture.description ?: stringResource(R.string.reader_picture)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .clipToBounds()
                    .onSizeChanged { room = it }
                    .semantics(mergeDescendants = true) {
                        contentDescription = name
                        role = Role.Image
                        customActions = listOf(
                            CustomAccessibilityAction(zoomIn) { change(ZOOM_STEP); true },
                            CustomAccessibilityAction(zoomOut) { change(1f / ZOOM_STEP); true },
                        )
                    }
                    .pointerInput(picture) {
                        detectTapGestures(onDoubleTap = { at ->
                            val focus = at - Offset(size.width / 2f, size.height / 2f)
                            change(if (scale > 1f) 1f / scale else DOUBLE_TAP_ZOOM, focus)
                        })
                    }
                    .pointerInput(picture) {
                        detectTransformGestures { centroid, pan, zoom, _ ->
                            change(zoom, centroid - Offset(size.width / 2f, size.height / 2f), pan)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (image != null) {
                    val box = with(LocalDensity.current) { Modifier.requiredSize(fitted.width.toDp(), fitted.height.toDp()) }
                    Image(
                        bitmap = image,
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        modifier = box
                            .graphicsLayer {
                                val view = view()
                                scaleX = view.scale
                                scaleY = view.scale
                                translationX = view.offset.x
                                translationY = view.offset.y
                            }
                            .then(if (shown.seeThrough) Modifier.background(ReaderTokens.Picture.paper) else Modifier),
                    )
                }
            }
        }
    }
}
