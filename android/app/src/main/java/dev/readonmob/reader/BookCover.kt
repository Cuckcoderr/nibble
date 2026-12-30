package dev.readonmob.reader

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.epub.AddedFiles
import dev.readonmob.reader.epub.LargeCovers
import dev.readonmob.reader.library.LibraryUiState
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/** The length and saved place of every book in the library, by book ID. Covers read it, so screens need not pass it along. */
internal val LocalCoverLooks = compositionLocalOf { emptyMap<String, CoverLook>() }

internal fun LibraryUiState.coverLooks(): Map<String, CoverLook> =
    (this as? LibraryUiState.Ready)?.allBooks.orEmpty().associate { it.book.id to it.coverLook() }

/**
 * A book as a hardcover, colored up to the saved place. It stands at the bottom left of a space of fixed size, so nothing
 * moves when the drawing arrives. Its shadow falls outside that space, so do not clip it.
 *
 * Pass [interactionSource] when the book can be pressed. The press then shows on the book and not on the space around it.
 */
@Composable
internal fun BookCover(
    coverFile: File?,
    title: String,
    author: String?,
    width: Dp,
    modifier: Modifier = Modifier,
    decorative: Boolean = true,
    editionId: String? = null,
    interactionSource: InteractionSource? = null,
) {
    // A cover lives in a folder named after its book.
    val bookId = editionId?.takeIf { it.isNotBlank() } ?: coverFile?.parentFile?.name.orEmpty()
    val density = LocalDensity.current.density
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    val look = (LocalCoverLooks.current[bookId] ?: CoverLook.Unknown).drawn
    val request = remember(coverFile, bookId, title, author, width, density, dark, look) {
        val (widthPx, heightPx) = BookCoverSizing.targetPixelSize(width.value, density)
        BookCoverRequest(coverFile, bookId, title, author, widthPx, heightPx, look, dark, density)
    }
    val book by drawnBook(request)
    val fit = book?.fit ?: remember(request) {
        Hardcover.fit(request.widthPx.toFloat(), request.heightPx.toFloat(), look.words, ratio = 1.5f)
    }

    Box(
        modifier = modifier
            .size(width, width * BookCoverSizing.COVER_HEIGHT_RATIO)
            .drawBehind {
                book?.let { drawImage(it.image, Offset(-it.left.toFloat(), size.height - fit.height - it.top)) }
            },
        contentAlignment = AbsoluteAlignment.BottomLeft,
    ) {
        // A child of its own, so TalkBack reads the author after the title that the caller sets.
        if (!decorative && !author.isNullOrBlank()) {
            Box(Modifier.matchParentSize().semantics { contentDescription = author })
        }
        val shape = RoundedCornerShape(ReaderTokens.Spacing.coverRadius)
        val waiting = book == null
        if (waiting || interactionSource != null) {
            Box(
                Modifier
                    .size((fit.span / density).dp, (fit.height / density).dp)
                    .clip(shape)
                    .then(if (waiting) Modifier.background(colors.surfaceVariant) else Modifier)
                    .then(if (interactionSource != null) Modifier.indication(interactionSource, LocalIndication.current) else Modifier),
            )
        }
    }
}

/**
 * A book on a shelf, exactly as wide and tall as [fit], in dp. The space is known before the cover is drawn, so books keep
 * even gaps and nothing moves. Its shadow falls outside that space, so do not clip it.
 */
@Composable
internal fun StandingBook(
    coverFile: File?,
    bookId: String,
    title: String,
    author: String?,
    look: CoverLook,
    fit: Hardcover.Fit,
    modifier: Modifier = Modifier,
    interactionSource: InteractionSource? = null,
    journal: Boolean = false,
    journalFace: JournalCoverFace? = null,
) {
    val density = LocalDensity.current.density
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    val request = remember(coverFile, bookId, title, author, look, fit.coverWidth, density, dark, journal, journalFace) {
        val width = (fit.coverWidth * density).roundToInt().coerceAtLeast(1)
        BookCoverRequest(
            coverFile, bookId, title, author, width, width * 3 / 2, look.drawn, dark, density,
            onShelf = true, journal = journal, journalFace = journalFace,
        )
    }
    val book by drawnBook(request)
    val shape = RoundedCornerShape(ReaderTokens.Spacing.coverRadius)
    Box(
        modifier
            .coverPlace(bookId) { book }
            .size(fit.span.dp, fit.height.dp)
            .drawBehind {
                val drawn = book ?: return@drawBehind
                // A book that just got another size shows its last picture at the new size until the new one is drawn.
                val scale = if (abs(request.widthPx - drawn.fit.coverWidth) < 1f) 1f else request.widthPx / drawn.fit.coverWidth
                scale(scale, Offset(0f, size.height)) { drawImage(drawn.image, Offset(-drawn.left.toFloat(), size.height - drawn.fit.height - drawn.top)) }
            }
            .then(if (book == null) Modifier.background(colors.surfaceVariant, shape) else Modifier)
            .then(if (interactionSource != null) Modifier.clip(shape).indication(interactionSource, LocalIndication.current) else Modifier),
    )
}

/**
 * A pale book for one that is not in the library yet. [added] fills it with blue from the foot, from 0 to 1.
 * [plus] marks it as the place to add a book. It says nothing to TalkBack, so the caller names it.
 */
@Composable
internal fun BlankBook(coverWidth: Dp, modifier: Modifier = Modifier, added: Float = 0f, plus: Boolean = false) {
    val density = LocalDensity.current.density
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    val fit = remember(coverWidth) { Hardcover.standing(coverWidth.value, CoverLook.Unknown.words, Hardcover.ORDINARY_RATIO) }
    val request = remember(coverWidth, density, dark) {
        val width = (coverWidth.value * density).roundToInt().coerceAtLeast(1)
        BookCoverRequest(null, "blank", "", null, width, width * 3 / 2, dark = dark, density = density, onShelf = true, blank = true)
    }
    val book by drawnBook(request)
    Spacer(
        modifier.size(fit.span.dp, fit.height.dp).drawBehind {
            book?.let { drawImage(it.image, Offset(-it.left.toFloat(), -it.top.toFloat())) }
            val cover = Size(fit.width.dp.toPx(), size.height)
            if (added > 0f) {
                val top = cover.height * (1 - added.coerceAtMost(1f))
                clipRect(top = top) { drawRoundRect(ReaderTokens.Light.blue, size = cover, cornerRadius = CornerRadius(3.dp.toPx())) }
            }
            if (plus) {
                val center = Offset(cover.width / 2 + 5.dp.toPx(), cover.height / 2 + 3.dp.toPx())
                val arm = Size(32.6.dp.toPx(), 5.dp.toPx())
                val round = CornerRadius(1.dp.toPx())
                drawRoundRect(ReaderTokens.Light.blue, center - Offset(arm.width / 2, arm.height / 2), arm, round)
                drawRoundRect(ReaderTokens.Light.blue, center - Offset(arm.height / 2, arm.width / 2), Size(arm.height, arm.width), round)
            }
        },
    )
}

/** The drawing for [request], from memory at once when it is there. */
@Composable
private fun drawnBook(request: BookCoverRequest): State<DrawnBook?> {
    val context = LocalContext.current.applicationContext
    // A reused place in a list must not keep showing the book that was there before. The same book keeps its last picture.
    val shown = remember(request.bookId, request.dark) { mutableStateOf(BookCoverCache.peek(request)) }
    LaunchedEffect(shown, request) {
        BookCoverCache.peek(request)?.let { shown.value = it }
        // The file of a book can be added while its plain drawing shows, and the request stays the same then.
        AddedFiles.count.collect {
            shown.value = BookCoverCache.load(context, request)
            val file = request.coverFile
            if (file != null && LargeCovers.prepare(file, request.longEdge)) shown.value = BookCoverCache.load(context, request)
        }
    }
    return shown
}
