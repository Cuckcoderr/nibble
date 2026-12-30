package dev.readonmob.reader.text

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.appearance.ReadingFonts
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.tokens
import kotlin.math.roundToInt

/** The part of a neighbor's space that fades. */
private const val FADE_SHARE = 0.55f

/** How the words of a passage look. Two passages with the same look and width break their lines alike. */
@Immutable
internal data class PassageLook(
    val fontSize: Int,
    val fontFamily: FontFamily,
    val lineHeight: Float,
    val textAlign: TextAlign,
    val gutter: Dp,
    val ink: Color,
    /** The size of the drawn letters for each step of [fontSize]. The lines keep the height that [fontSize] gives. */
    val letterScale: Float = 1f,
) {
    /** The quiet passages above and below stand 14 further in, in smaller letters. Every font is as large there. */
    fun neighbor(ink: Color): PassageLook =
        copy(fontSize = neighborSize(fontSize), gutter = gutter + 14.dp, ink = ink, letterScale = 1f)
}

/** The look of the page the reader has chosen. */
internal fun pageLook(settings: ReaderSettings) = PassageLook(
    fontSize = settings.fontSize,
    fontFamily = ReadingFonts.fontFamily(settings.font),
    lineHeight = settings.lineHeight.multiplier,
    textAlign = settings.alignment.textAlign(),
    gutter = settings.margin.horizontalDp.dp,
    ink = settings.theme.tokens().ink,
    letterScale = ReadingFonts.letterScale(settings.font),
)

internal fun TextAlignment.textAlign(): TextAlign = when (this) {
    TextAlignment.LEFT -> TextAlign.Left
    TextAlignment.RIGHT -> TextAlign.Right
    TextAlignment.JUSTIFY -> TextAlign.Justify
}

/** The line height, in whole sp so that every line of a passage stands on the same step. */
internal fun passageLine(fontSize: Int, lineHeight: Float): Int = (fontSize * lineHeight).roundToInt()

/** The passages above and below are 16 when the one being read is 23. */
internal fun neighborSize(fontSize: Int): Int = (fontSize * 16f / 23f).roundToInt()

/** Lets a test find the passage below. Its words are hidden from TalkBack. */
internal const val NEXT_PASSAGE_TAG = "next passage"

/**
 * A quiet passage beside the one being read. The one above stands on the bottom of its space and fades only when it does
 * not fit. The one below always fades towards the bottom bar. With less room than two lines, neither shows a cut line.
 * [hidden] is how much of the space above a moved page has left the window, so the fade starts where the reader sees it.
 */
@Composable
internal fun NeighborPassage(
    slide: TextSlide,
    look: PassageLook,
    background: Color,
    above: Boolean,
    hidden: () -> Float = { 0f },
    /** Gets the height of the words that show, before they are placed. */
    onWords: (Int) -> Unit = {},
    /** Draws the neighbor in place of words, for a picture. It fades and hides as words do. */
    picture: (@Composable (Modifier) -> Unit)? = null,
) {
    var wordsHeight by remember { mutableIntStateOf(0) }
    val quiet = Modifier
        .fillMaxSize()
        .clipToBounds()
        .clearAndSetSemantics { if (!above) testTag = NEXT_PASSAGE_TAG }
        .drawWithContent {
            val from = hidden()
            val seen = size.height - from
            if (from > 0f && seen < 2 * passageLine(look.fontSize, look.lineHeight).sp.toPx()) return@drawWithContent
            drawContent()
            val end = seen * FADE_SHARE
            if (!above) {
                drawRect(Brush.verticalGradient(listOf(background.copy(alpha = 0f), background), size.height - end, size.height), Offset(0f, size.height - end))
            } else if (wordsHeight > seen) {
                drawRect(Brush.verticalGradient(listOf(background, background.copy(alpha = 0f)), from, from + end), Offset(0f, from), Size(size.width, end))
            }
        }
        .layout { measurable, room ->
            val words = measurable.measure(Constraints(room.maxWidth, room.maxWidth))
            wordsHeight = words.height
            val twoLines = 2 * passageLine(look.fontSize, look.lineHeight).sp.toPx()
            onWords(if (room.maxHeight >= twoLines) words.height else 0)
            layout(room.maxWidth, room.maxHeight) {
                if (room.maxHeight >= twoLines) words.place(0, if (above) room.maxHeight - words.height else 0)
            }
        }
    if (picture != null) picture(quiet) else Passage(slide = slide, look = look, modifier = quiet)
}

@Composable
internal fun Passage(
    slide: TextSlide,
    look: PassageLook,
    modifier: Modifier = Modifier,
    encodeSelectionOffsets: Boolean = false,
    bookSearchQuery: String? = null,
    highlights: List<HighlightEntity> = emptyList(),
    darkTheme: Boolean = false,
    animatedHighlightIds: Set<String> = emptySet(),
    inkProgressProvider: () -> Float = { 1f },
    onParagraphLayout: ((Int, TextLayoutResult) -> Unit)? = null,
    onParagraphPositioned: ((Int, LayoutCoordinates) -> Unit)? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = look.gutter),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (slide.pageBreakBefore) {
            HorizontalDivider(color = look.ink.copy(alpha = 0.3f))
            slide.pageBreakLabel?.takeIf { it.isNotBlank() }?.let {
                DisableSelection { Text(it, color = look.ink, style = MaterialTheme.typography.labelSmall) }
            }
        }
        slide.paragraphs.forEachIndexed { index, paragraph ->
            val heading = paragraph.headingLevel != null
            val paragraphSize = if (heading) (look.fontSize * ReaderTokens.Typography.headingScale).roundToInt() else look.fontSize
            val displayText = remember(index, paragraph.text, encodeSelectionOffsets, bookSearchQuery) {
                if (encodeSelectionOffsets) {
                    PassageSelectionCodec.encodeParagraph(paragraph.text, index).withSearchUnderlines(bookSearchQuery)
                } else AnnotatedString(paragraph.text)
            }
            val paragraphSlices = remember(paragraph, highlights) {
                ReaderHighlightGeometry.slicesForParagraph(paragraph, highlights)
            }
            var localLayout by remember(index, paragraph.text) { mutableStateOf<TextLayoutResult?>(null) }
            val (settled, fresh) = remember(paragraphSlices, darkTheme, animatedHighlightIds) {
                val (new, old) = paragraphSlices.partition { it.highlight.id in animatedHighlightIds }
                old.toMarks(darkTheme) to new.toMarks(darkTheme)
            }
            val paragraphModifier = (if (heading) Modifier.semantics { heading() } else Modifier)
                .fillMaxWidth()
                .drawMarks(settled, { localLayout })
                .drawMarks(fresh, { localLayout }, inkProgressProvider)
                .then(
                    if (onParagraphPositioned != null) {
                        Modifier.onGloballyPositioned { coords -> onParagraphPositioned(index, coords) }
                    } else {
                        Modifier
                    },
                )
            Text(
                text = displayText,
                color = look.ink,
                fontFamily = look.fontFamily,
                fontSize = (paragraphSize * look.letterScale).sp,
                fontWeight = if (heading) FontWeight.SemiBold else FontWeight.Normal,
                lineHeight = passageLine(paragraphSize, look.lineHeight).sp,
                style = LocalTextStyle.current.fullLines(),
                textAlign = look.textAlign,
                onTextLayout = { layout ->
                    localLayout = layout
                    onParagraphLayout?.invoke(index, layout)
                },
                modifier = paragraphModifier,
            )
        }
    }
}

/** The words of the passage with an empty line between paragraphs. */
internal fun TextSlide.plainText(): String = paragraphs.joinToString("\n\n") { it.text }
