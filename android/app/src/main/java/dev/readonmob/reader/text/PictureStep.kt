package dev.readonmob.reader.text

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.epub.BookPicture
import dev.readonmob.reader.epub.decodePicture
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * How large a picture of [width] by [height] pixels stands: at most [maxWidth] by [maxHeight], and at most one dp for each
 * of its own pixels, so a small drawing is never blown up.
 */
internal fun pictureSize(width: Int, height: Int, maxWidth: Float, maxHeight: Float, density: Float): IntSize {
    val scale = minOf(maxWidth / width, maxHeight / height, density)
    return IntSize((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
}

/**
 * The most room that a picture takes on a page of a screen of [screen] pixels. In a [low] window it takes the page's
 * height between the bars, which is never more than the screen's.
 */
internal fun pictureRoom(screen: IntSize, low: Boolean = false): IntSize =
    IntSize(screen.width, if (low) screen.height else (screen.height * ReaderTokens.Picture.heightShare).roundToInt())

/** A picture that was read. [image] is null when it cannot be shown. */
internal class DrawnPicture(val image: ImageBitmap?, val seeThrough: Boolean)

internal fun Bitmap?.drawn() = DrawnPicture(this?.asImageBitmap(), this?.hasAlpha() == true)

/** The pictures one step away or nearer, by their place in the book. */
@Stable
internal class PagePictures {
    val drawn = mutableStateMapOf<BookPicture, DrawnPicture>()
}

/** Reads the current, next and previous pictures, no larger than the page shows them, and lets every other one go. */
@Composable
internal fun rememberPagePictures(state: TextReaderState.Ready): PagePictures {
    val window = LocalWindowInfo.current.containerSize
    val low = LocalConfiguration.current.screenHeightDp < LOW_WINDOW
    val book = state.bookFile
    val pictures = remember(book, window, low) { PagePictures() }
    val room = pictureRoom(window, low)
    // The one on the page comes first.
    val wanted = listOfNotNull(state.current.picture, state.next?.picture, state.previous?.picture)
    LaunchedEffect(pictures, wanted) {
        pictures.drawn.keys.retainAll(wanted.toSet())
        for (picture in wanted) {
            if (book == null || picture in pictures.drawn) continue
            pictures.drawn[picture] = withContext(Dispatchers.IO) {
                // While it is read it may be up to twice as wide and high, before it is made to fit.
                decodePicture(book, picture.entry, room.width, room.height, mostPixels = 4L * room.width * room.height).drawn()
            }
        }
    }
    return pictures
}

/**
 * A picture in a box of [size] pixels, centered between the margins. The box is there before the picture is, so nothing
 * moves when it arrives.
 */
@Composable
internal fun PictureFrame(
    drawn: DrawnPicture?,
    size: IntSize,
    gutter: Dp,
    modifier: Modifier = Modifier,
    frame: Modifier = Modifier,
    alpha: Float = 1f,
) {
    val box = with(LocalDensity.current) { Modifier.size(size.width.toDp(), size.height.toDp()) }
    Box(modifier.fillMaxWidth().padding(horizontal = gutter), contentAlignment = Alignment.TopCenter) {
        Box(box.then(frame).alpha(alpha)) {
            drawn?.image?.let { image ->
                Image(
                    bitmap = image,
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize()
                        .then(if (drawn.seeThrough) Modifier.background(ReaderTokens.Picture.paper) else Modifier),
                )
            }
        }
    }
}

/** The step where a picture stands in place of the passage. One that cannot be shown says so in words. */
@Composable
internal fun PictureStep(
    picture: BookPicture,
    drawn: DrawnPicture?,
    size: IntSize,
    gutter: Dp,
    actions: List<CustomAccessibilityAction>,
    onBounds: (Rect) -> Unit,
    onZoom: () -> Unit,
) {
    if (drawn != null && drawn.image == null) {
        Text(
            text = picture.description ?: stringResource(R.string.reader_picture_failed),
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = gutter)
                .semantics { customActions = actions },
            style = ReaderType.ui(fontSize = 16.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        return
    }
    val name = picture.description ?: stringResource(R.string.reader_picture)
    val zoom = stringResource(R.string.reader_picture_zoom)
    PictureFrame(
        drawn = drawn,
        size = size,
        gutter = gutter,
        frame = Modifier
            .onGloballyPositioned { onBounds(it.boundsInRoot()) }
            .semantics(mergeDescendants = true) {
                contentDescription = name
                role = Role.Image
                customActions = actions
                if (drawn?.image != null) onClick(zoom) { onZoom(); true }
            },
    )
}
