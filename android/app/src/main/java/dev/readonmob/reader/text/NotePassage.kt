package dev.readonmob.reader.text

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.ImmutableBookSource
import dev.readonmob.reader.data.endPosition
import dev.readonmob.reader.data.startPosition
import dev.readonmob.reader.notes.ReaderNoteRequest
import dev.readonmob.reader.tokens

/** The part of the passage's space that fades at the top or the bottom, when more words stand beyond it. */
private const val FADE = 0.22f

/**
 * Where the passage starts: at its end, or higher when the note's words begin above that. One line stays over them, unless
 * [room] is so low that it would push them out.
 */
internal fun notePassageStart(markTop: Float?, line: Float, end: Int, room: Int = Int.MAX_VALUE): Int =
    if (markTop == null || markTop >= end) end else (markTop - if (room < line * 2.5f) 0f else line).toInt().coerceIn(0, end)

/**
 * Where the passage ends in a window from 0 to [edge]. Here [LineSpan.lettersEnd] is the middle of a row. A line with less
 * than half its row inside would show only the tops of letters, so it is left out. The first line in view always stays.
 */
internal fun notePassageEnd(rows: Sequence<LineSpan>, edge: Float): Float = wholeLinesEnd(rows.filter { it.lettersEnd > 0f }.drop(1), edge)

/**
 * Where the passage begins in a window from 0 to [edge], after a scroll. A line that has lost more than a quarter of its row
 * would show letters without their tops, so it is left out. It stays when no other line shows at least half of its row.
 */
internal fun notePassageTop(rows: Sequence<LineSpan>, edge: Float): Float =
    rows.firstOrNull { it.top >= (it.top - it.lettersEnd) / 2 }?.takeIf { it.lettersEnd <= edge }?.top?.coerceAtLeast(0f) ?: 0f

/** The lines of the passage as they stand in its window, which [content] has left by [scrolled]. */
private fun PassageGeometry.rows(content: LayoutCoordinates, scrolled: Int): Sequence<LineSpan> = layouts.keys.sorted().asSequence().flatMap { index ->
    val layout = layouts.getValue(index)
    val paragraph = coords[index]?.takeIf { it.isAttached } ?: return@flatMap emptySequence()
    val top = paragraph.positionInRoot().y - content.positionInRoot().y - scrolled
    (0 until layout.lineCount).asSequence().map { line ->
        LineSpan(top + layout.getLineTop(line), top + (layout.getLineTop(line) + layout.getLineBottom(line)) / 2)
    }
}

/** The words of the page with the note's own words in [color]. Nothing is stored until the note is saved. */
@Composable
internal fun NotePassage(
    slide: TextSlide,
    request: ReaderNoteRequest,
    color: HighlightMarker?,
    highlights: List<HighlightEntity>,
    settings: ReaderSettings,
    modifier: Modifier = Modifier,
) {
    val look = pageLook(settings)
    val words = remember(slide, request) { slide.wordsOf(request) }
    val marks = remember(words, color, highlights, request) { highlights.withNote(request, words, color) }
    val geometry = remember(slide) { PassageGeometry() }
    val scroll = rememberScrollState()
    val background = settings.theme.tokens().background
    val line = with(LocalDensity.current) { passageLine(look.fontSize, look.lineHeight).sp.toPx() }
    var room by remember { mutableIntStateOf(0) }
    var content by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(room, scroll.maxValue, geometry.layouts.size) {
        val top = content?.takeIf { it.isAttached }?.positionInRoot()?.y ?: return@LaunchedEffect
        scroll.scrollTo(notePassageStart(words?.let { geometry.boundsOf(slide.paragraphs, it) }?.let { it.top - top }, line, scroll.maxValue, room))
        placed = true
    }
    Column(
        modifier
            .onSizeChanged { room = it.height }
            .graphicsLayer { alpha = if (placed) 1f else 0f }
            .drawWithContent {
                // It only hides, so no word moves. The scroll is read here, so a scroll counts the lines again.
                val text = content?.takeIf { it.isAttached }
                val from = if (text != null && scroll.value > 0) notePassageTop(geometry.rows(text, scroll.value), size.height) else 0f
                val to = if (text != null && scroll.value < scroll.maxValue) notePassageEnd(geometry.rows(text, scroll.value), size.height) else size.height
                if (from > 0f || to < size.height) clipRect(top = from, bottom = to) { this@drawWithContent.drawContent() } else drawContent()
                val end = size.height * FADE
                if (scroll.value > 0) drawRect(Brush.verticalGradient(listOf(background, background.copy(alpha = 0f)), 0f, end), size = Size(size.width, end))
                if (scroll.value < scroll.maxValue) {
                    drawRect(Brush.verticalGradient(listOf(background.copy(alpha = 0f), background), size.height - end, size.height), Offset(0f, size.height - end), Size(size.width, end))
                }
            }
            .verticalScroll(scroll)
            .onGloballyPositioned { content = it },
    ) {
        Passage(
            slide = slide,
            look = look,
            highlights = marks,
            darkTheme = settings.theme.isDark,
            onParagraphLayout = geometry::onLayout,
            onParagraphPositioned = geometry::onPositioned,
        )
    }
}

/** The note's words on this page. Null when they are not whole words of it. */
internal fun TextSlide.wordsOf(request: ReaderNoteRequest): ExactTextSelection? {
    if (request.endWordExclusive <= request.startWord) return null
    val chapter = paragraphs.firstNotNullOfOrNull { it.source }?.chapterIndex ?: return null
    return ImmutableBookSource.fromParagraphs(request.endWordExclusive, paragraphs)
        .wholeWords(chapter, WordRange(request.startWord, request.endWordExclusive))
}

/** The page's marks with the note's words in [color]. Words of a new note show as marked before anything is stored. */
internal fun List<HighlightEntity>.withNote(request: ReaderNoteRequest, words: ExactTextSelection?, color: HighlightMarker?): List<HighlightEntity> {
    if (color == null) return this
    val own = filter { it.id == request.highlightId || request.noteId != null && it.noteId == request.noteId }
    if (own.isNotEmpty()) return map { if (it in own) it.copy(markerId = color.id) else it }
    if (!request.marksWords || words == null) return this
    val (start, end) = words.range.start to words.range.endExclusive
    val covered = filterNot { it.startPosition() < end && start < it.endPosition() }
    return covered + HighlightEntity(
        id = "note", originalMarkId = "note", bookId = request.bookId,
        startWord = request.startWord, endWordExclusive = request.endWordExclusive,
        startChapterIndex = start.chapterIndex, startBlockIndex = start.blockIndex, startCharOffset = start.charOffset,
        endChapterIndex = end.chapterIndex, endBlockIndex = end.blockIndex, endCharOffset = end.charOffset,
        markerId = color.id, createdAtMillis = 0L, updatedAtMillis = 0L,
    )
}
