package dev.readonmob.reader.text

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.fitBottomBar
import dev.readonmob.reader.readerGhostSurface

/** Below this window height the top bar gives its spare room to the passage. */
internal const val LOW_WINDOW = 480

/** The room between the bar of the slide and its words. */
internal val BAR_BELOW = 17.dp

/** Keeps content beside phone buttons that stand at a side of the screen. Upright and with gestures it changes nothing. */
@Composable
internal fun Modifier.besideSideBars(sides: WindowInsetsSides = WindowInsetsSides.Horizontal): Modifier =
    windowInsetsPadding(WindowInsets.navigationBars.only(sides))

/** The row at the top of the page and of the screens over it. [below] is the space under it. */
@Composable
internal fun Modifier.pageBar(below: Dp): Modifier {
    val low = LocalConfiguration.current.screenHeightDp < LOW_WINDOW
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    return fillMaxWidth()
        .besideSideBars()
        .padding(top = if (low) statusBar else maxOf(47.dp, statusBar), bottom = if (low) 0.dp else below)
        .heightIn(min = 48.dp)
}

/** The title between the two ends of [pageBar]. [spoken] replaces it for TalkBack. [tap] is what a tap on it does. */
@Composable
internal fun PageTitle(text: String, modifier: Modifier = Modifier, spoken: String? = null, tap: Modifier = Modifier) = Text(
    text = text,
    modifier = modifier
        .padding(horizontal = 60.dp)
        .then(tap)
        .then(if (spoken == null) Modifier.semantics { heading() } else Modifier.clearAndSetSemantics {
            heading()
            contentDescription = spoken
        }),
    style = ReaderType.title(fontSize = 16.sp, lineHeight = 22.sp),
    color = MaterialTheme.colorScheme.onSurface,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)

/** The top bar of a full-screen panel over the page, with a close icon on the left and a centered title. */
@Composable
internal fun ClosePageBar(title: String, below: Dp, onClose: () -> Unit) {
    Box(Modifier.pageBar(below = below)) {
        ReaderIconButton(
            icon = ReaderIcon.CROSS,
            contentDescription = stringResource(R.string.reader_close),
            onClick = onClose,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 10.dp),
            tint = MaterialTheme.colorScheme.onSurface,
            iconSize = 26.dp,
        )
        PageTitle(title, Modifier.align(Alignment.Center))
    }
}

/**
 * Back, the chapter's name and the bookmark. The rest of the page belongs to the book. A tap on the name opens Reading settings.
 * [free] is the room without words under the bar.
 */
@Composable
internal fun PageTopBar(
    bookTitle: String,
    chapter: TextChapter?,
    chapterIndex: Int,
    isBookmarked: Boolean,
    bookmarkEnabled: Boolean,
    onClose: () -> Unit,
    onToggleBookmark: () -> Unit,
    onBookmarks: () -> Unit,
    onSettings: () -> Unit,
    free: () -> Int = { 0 },
    /** What the arrow does, for TalkBack. */
    closeLabel: Int = R.string.reader_library,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val number = stringResource(R.string.reader_chapter_number, (chapter?.index ?: chapterIndex) + 1)
    val spoken = stringResource(R.string.reader_page_title_spoken, bookTitle, chapterHeaderTitle(chapter, chapterIndex))
    val settings = stringResource(R.string.reader_settings)
    Box(Modifier.pageBar(below = BAR_BELOW)) {
        ReaderIconButton(
            icon = ReaderIcon.PREVIOUS,
            contentDescription = stringResource(closeLabel),
            onClick = onClose,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 11.dp),
            tint = ink,
            iconSize = 26.dp,
        )
        PageTitle(
            chapter?.title?.takeIf { it.isNotBlank() } ?: number, Modifier.align(Alignment.Center), spoken,
            Modifier.heightIn(min = 48.dp).clickable(onClickLabel = settings, role = Role.Button, onClick = onSettings)
                .wrapContentHeight(),
        )
        if (isBookmarked) HangingBookmark(free, Modifier.align(Alignment.CenterEnd).padding(end = 11.dp))
        ReaderIconButton(
            icon = ReaderIcon.BOOKMARK,
            contentDescription = stringResource(if (isBookmarked) R.string.reader_bookmarked else R.string.reader_bookmark),
            onClick = onToggleBookmark,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 11.dp),
            // The bookmark hangs in its place then.
            tint = if (isBookmarked) Color.Transparent else ink,
            enabled = bookmarkEnabled,
            iconSize = 26.dp,
            holdLabel = stringResource(R.string.reader_bookmarks),
            onHold = onBookmarks,
        )
    }
}

/** One word of [PageWordBar]. [open] marks the screen the reader is on. */
@Immutable
internal class PageWord(
    val label: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val open: Boolean = false,
)

/** The reader's actions as plain words. They stand where the words of the main bottom bar stand and never wrap. */
@Composable
internal fun PageWordBar(
    words: List<PageWord>,
    modifier: Modifier = Modifier,
    onLabelEdges: ((Dp, Dp) -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(modifier.fillMaxWidth().background(colors.background).navigationBarsPadding()) {
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        val labels = words.map { it.label }
        val widths = remember(labels, density, measurer) {
            val style = ReaderType.ui(fontSize = 16.sp, fontWeight = FontWeight.Bold)
            labels.map { measurer.measure(it, style, softWrap = false, density = density).size.width / density.density }
        }
        val fit = remember(widths, maxWidth) { fitBottomBar(maxWidth.value, widths.sum(), words.size) }
        val fontSize = with(density) { (16.sp.toPx() * fit.textScale).toSp() }
        if (onLabelEdges != null) SideEffect {
            onLabelEdges((fit.sideMargin + widths.first() * fit.textScale).dp, (fit.sideMargin + widths.last() * fit.textScale).dp)
        }
        Row(
            Modifier.fillMaxWidth().height(readerToolbarHeight()).padding(top = 16.dp)
                .selectableGroup().semantics { collectionInfo = CollectionInfo(1, words.size) },
        ) {
            words.forEachIndexed { index, word ->
                val before = if (index == 0) fit.sideMargin else fit.gap / 2
                val after = if (index == words.lastIndex) fit.sideMargin else fit.gap / 2
                val color = if (word.open) colors.onSurface else colors.onSurfaceVariant
                val interaction = remember { MutableInteractionSource() }
                val pressed by interaction.collectIsPressedAsState()
                val focused by interaction.collectIsFocusedAsState()
                val pressPadding = minOf(8f, before, after).dp
                Box(
                    modifier = Modifier
                        .width((before + widths[index] * fit.textScale + after).dp)
                        .fillMaxHeight()
                        .selectable(
                            selected = word.open, enabled = word.enabled, role = Role.Tab,
                            interactionSource = interaction, indication = null, onClick = word.onClick,
                        )
                        .semantics { collectionItemInfo = CollectionItemInfo(0, 1, index, 1) }
                        .padding(start = before.dp - pressPadding, bottom = 5.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = word.label,
                        modifier = Modifier
                            .readerGhostSurface(pressed, focused, word.enabled)
                            .padding(horizontal = pressPadding, vertical = 8.dp),
                        style = ReaderType.ui(fontSize = fontSize, fontWeight = if (word.open) FontWeight.Bold else FontWeight.Medium),
                        color = if (word.enabled) color else color.copy(alpha = ReaderTokens.Spacing.disabledAlpha),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/** The three words under the slide and under the pages beside it. [open] is the page the reader is on. */
@Composable
internal fun ReaderWordBar(
    hasWords: Boolean,
    onChapters: () -> Unit,
    onNotes: () -> Unit,
    onLookup: () -> Unit,
    open: BookPage = BookPage.SLIDE,
    onLabelEdges: ((Dp, Dp) -> Unit)? = null,
) = PageWordBar(
    listOf(
        PageWord(stringResource(R.string.reader_chapters), onChapters, open = open == BookPage.CHAPTERS),
        PageWord(stringResource(R.string.reader_notes), onNotes, enabled = hasWords, open = open == BookPage.NOTES),
        PageWord(stringResource(R.string.reader_lookup), onLookup, enabled = hasWords),
    ),
    onLabelEdges = onLabelEdges,
)
