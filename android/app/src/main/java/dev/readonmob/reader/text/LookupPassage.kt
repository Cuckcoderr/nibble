package dev.readonmob.reader.text

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.text.ReaderHighlightGeometry.lineGlyphRects
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/** The passage above the look up panel. The looked up words are marked and in view, and a tap on another word looks that up. */
@Composable
internal fun LookupPassage(
    slide: TextSlide,
    look: PassageLook,
    marked: WordRange?,
    mark: Color,
    onWord: (String, WordRange) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    val layouts = remember(slide) { mutableStateMapOf<Int, TextLayoutResult>() }
    val places = remember(slide) { mutableStateMapOf<Int, LayoutCoordinates>() }
    var page by remember { mutableStateOf<LayoutCoordinates?>(null) }
    fun topLeft(paragraph: Int): Offset? {
        val outer = page?.takeIf { it.isAttached } ?: return null
        val inner = places[paragraph]?.takeIf { it.isAttached } ?: return null
        return outer.localPositionOf(inner, Offset.Zero)
    }
    fun rows(): List<Rect> = marked.orEmptyRows(slide, layouts, ::topLeft)
    val density = LocalDensity.current
    val tapped by rememberUpdatedState(onWord)
    var shown by remember(marked, slide) { mutableStateOf(false) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val window = constraints.maxHeight
        // While all words fit, nothing can scroll. A lower window may need it later, but never moves a page the reader has moved.
        LaunchedEffect(marked, slide, window) {
            if (marked == null || shown) return@LaunchedEffect
            val first = snapshotFlow { rows().firstOrNull() }.filterNotNull().first()
            // Words near the bottom would stand in the part that fades. One line above them stays in view.
            if (first.bottom > with(density) { CLEAR_PART.toPx() }) scroll.scrollTo((first.top - first.height).roundToInt())
            shown = scroll.maxValue > 0
        }
        Box(
            Modifier
                .fillMaxSize()
                .clipToBounds()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    val room = ROOM_BELOW.toPx()
                    // The scroll is read here, so scrolling only draws again.
                    val fade = passageFade(scroll.maxValue - scroll.value - room, room)
                    if (fade > 0f) {
                        val edge = Color.Black.copy(alpha = 1f - fade)
                        drawRect(Brush.verticalGradient(0.62f to Color.Black, 1f to edge), blendMode = BlendMode.DstIn)
                    }
                }
                .verticalScroll(scroll)
                .onGloballyPositioned { page = it }
                .drawBehind {
                    val reach = 3.dp.toPx()
                    val size = (look.fontSize * look.letterScale).sp.toPx()
                    rows().forEach { row ->
                        val (top, bottom) = markRow(row.top, row.bottom, size)
                        drawRoundRect(mark, Offset(row.left - reach, top - 2.dp.toPx()), Size(row.width + 2 * reach, bottom - top + 4.dp.toPx()), CornerRadius(4.dp.toPx()))
                    }
                }
                .pointerInput(slide) {
                    detectTapGestures { at ->
                        for ((index, layout) in layouts) {
                            val local = at - (topLeft(index) ?: continue)
                            if (local.y < 0 || local.y > layout.size.height) continue
                            val source = slide.paragraphs[index].source ?: continue
                            val letter = source.charStart + layout.getOffsetForPosition(local)
                            val word = source.words.firstOrNull { letter in it.charStart..it.charEndExclusive } ?: continue
                            val text = slide.paragraphs[index].text.substring(word.charStart - source.charStart, word.charEndExclusive - source.charStart)
                            tapped(text, WordRange(word.wordIndex, word.wordIndex + 1))
                            break
                        }
                    }
                },
        ) {
            Passage(
                slide = slide,
                look = look,
                modifier = Modifier.layout { measurable, room ->
                    val words = measurable.measure(room)
                    // From the words and the window alone, so the space cannot come and go.
                    val below = roomBelow(words.height, window, ROOM_BELOW.roundToPx())
                    layout(words.width, words.height + below) { words.place(0, 0) }
                },
                onParagraphLayout = { index, layout -> layouts[index] = layout },
                onParagraphPositioned = { index, place -> places[index] = place },
            )
        }
    }
}

/** Free space below the words, so the last line can be scrolled out of the fade. */
private val ROOM_BELOW = 72.dp

/** Words that fit the window get no free space, so they cannot scroll. All in pixels. */
internal fun roomBelow(words: Int, window: Int, room: Int): Int = if (words > window) room else 0

/** How strong the fade is: none with no words below the edge, full with [room] pixels of them or more. */
internal fun passageFade(hidden: Float, room: Float): Float = (hidden / room).coerceIn(0f, 1f)

/** The part of the passage above the fade. */
private val CLEAR_PART = 118.dp

private fun WordRange?.orEmptyRows(slide: TextSlide, layouts: Map<Int, TextLayoutResult>, topLeft: (Int) -> Offset?): List<Rect> {
    if (this == null) return emptyList()
    return slide.paragraphs.indices.flatMap { index ->
        val source = slide.paragraphs[index].source
        val words = source?.words?.filter { it.wordIndex in startWord until endWordExclusive }.orEmpty()
        val layout = layouts[index]
        val at = topLeft(index)
        if (source == null || words.isEmpty() || layout == null || at == null) {
            emptyList()
        } else {
            val letters = TextCharRange(words.first().charStart - source.charStart, words.last().charEndExclusive - source.charStart)
            lineGlyphRects(layout, letters).map { it.translate(at) }
        }
    }
}
