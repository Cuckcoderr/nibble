package dev.readonmob.reader.text

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.BinRow
import dev.readonmob.reader.LeavesByItself
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.data.BookmarkEntity
import dev.readonmob.reader.rememberBinRows
import dev.readonmob.reader.rememberMotionSpec
import dev.readonmob.reader.tokens

/** The bookmarks as the sentences they stand on. A deleted one leaves Undo in its row for a short time. */
@Composable
internal fun BookmarkList(
    state: TextReaderState.Ready,
    rows: List<BookmarkRow>,
    sentenceAt: suspend (Int) -> String?,
    onOpen: (Int) -> Unit,
    onDelete: (BookmarkEntity) -> Unit,
    onUndo: (BookmarkEntity) -> Unit,
    onUndoOver: (BookmarkEntity) -> Unit,
    onBackToPlace: () -> Unit,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val faint = state.settings.theme.tokens().neighbor
    val quiet = ReaderType.ui(fontSize = 16.sp, lineHeight = 22.sp).fullLines()
    Column(Modifier.fillMaxSize()) {
        if (rows.isEmpty()) {
            Text(
                text = stringResource(R.string.reader_bookmarks_none),
                modifier = Modifier.weight(1f).padding(start = 28.dp, end = 28.dp, top = 4.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = ReaderType.ui(fontSize = 17.sp, lineHeight = 26.sp),
            )
        } else {
            val list = rememberLazyListState()
            val bins = rememberBinRows(list)
            LazyColumn(
                Modifier.weight(1f).chapterListFade(MaterialTheme.colorScheme.background) { list.canScrollForward },
                list,
                contentPadding = PaddingValues(top = 3.dp),
            ) {
                items(rows, key = { it.bookmark.id }) { row ->
                    val bookmark = row.bookmark
                    val item = remember(bookmark, state.chapters) { buildBookmarkDisplayItems(listOf(bookmark), state.chapters).single() }
                    val chapter = item.chapterNumber?.let { chapterName(it, item.chapterTitle) }
                    val placement = rememberMotionSpec<IntOffset>(150)
                    Column(Modifier.animateItem(fadeInSpec = null, placementSpec = placement, fadeOutSpec = null)) {
                        if (row.removed) {
                            LeavesByItself(bookmark.id) { onUndoOver(bookmark) }
                            RemovedRow(state.settings.leftHanded) { onUndo(bookmark) }
                        } else {
                            val sentence by produceState(item.snippet, bookmark.wordOffset) { sentenceAt(bookmark.wordOffset)?.let { value = it } }
                            val remove = when {
                                chapter == null -> stringResource(R.string.chapter_bookmarks_delete)
                                sentence == null -> stringResource(R.string.chapter_bookmarks_delete_for, chapter)
                                else -> stringResource(R.string.chapter_bookmarks_delete_for_snippet, chapter, sentence.orEmpty())
                            }
                            BinRow(bins, bookmark.id, remove, { onDelete(bookmark) }, below = 32.dp) {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable(onClickLabel = stringResource(R.string.chapter_bookmarks_open_action)) { onOpen(bookmark.wordOffset) }
                                        .semantics { customActions = listOf(CustomAccessibilityAction(remove) { onDelete(bookmark); true }) }
                                        .padding(start = 28.dp, end = 84.dp, bottom = 32.dp),
                                ) {
                                    sentence?.let { Text(it, color = ink, style = ReaderType.book(fontSize = 20.sp, lineHeight = 29.sp).fullLines()) }
                                    chapter?.let { Text(it, Modifier.padding(top = 4.dp), faint, style = quiet) }
                                }
                            }
                        }
                    }
                }
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onBackToPlace)
                .padding(start = 28.dp, end = 28.dp, top = 12.dp),
        ) {
            Text(stringResource(R.string.reader_back_to_place), color = ink, style = ReaderType.title(fontSize = 17.sp, lineHeight = 24.sp).fullLines())
            Text(savedChapterName(state), color = faint, style = quiet.copy(lineHeight = 24.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(8.dp))
    }
}

internal fun Modifier.chapterListFade(background: Color, moreBelow: () -> Boolean): Modifier = drawWithCache {
    val height = 32.dp.toPx().coerceAtMost(size.height)
    val top = size.height - height
    val fade = Brush.verticalGradient(listOf(background.copy(alpha = 0f), background), top, size.height)
    onDrawWithContent {
        drawContent()
        if (height > 0f && moreBelow()) {
            drawRect(fade, topLeft = Offset(0f, top), size = Size(size.width, height))
        }
    }
}

@Composable
private fun RemovedRow(leftHanded: Boolean, onUndo: () -> Unit) {
    val undo: @Composable () -> Unit = {
        WordButton(
            stringResource(R.string.chapter_bookmarks_undo), onUndo,
            color = MaterialTheme.colorScheme.primary, contentAlignment = Alignment.Center,
        )
    }
    Row(
        Modifier.fillMaxWidth().padding(start = if (leftHanded) 24.dp else 28.dp, end = if (leftHanded) 28.dp else 24.dp, bottom = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leftHanded) undo()
        Text(
            text = stringResource(R.string.reader_bookmark_removed),
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = if (leftHanded) TextAlign.End else TextAlign.Start,
            style = ReaderType.ui(fontSize = 17.sp, lineHeight = 24.sp),
        )
        if (!leftHanded) undo()
    }
}

/** "41. Moby Dick", or "Chapter 41" for a chapter with no name. */
@Composable
internal fun chapterName(number: Int, title: String?): String =
    if (title == null) stringResource(R.string.reader_chapter_number, number) else stringResource(R.string.reader_chapter_named, number, title)

@Composable
internal fun savedChapterName(state: TextReaderState.Ready): String {
    val number = state.savedChapterIndex + 1
    return chapterName(number, stripRedundantChapterPrefix(number, state.chapters.firstOrNull { it.index == state.savedChapterIndex }?.title))
}

/** The sentence a bookmark stands on, from the book's own file. A bookmark on a heading takes the first sentence under it. */
internal fun bookmarkSentence(index: TextBookIndex, chapters: List<TextChapter>, word: Int): String? {
    val chapter = SavedPlaceResolver.chapterForWord(chapters, word) ?: return null
    // A limit of one word gives one sentence for each passage.
    val sentences = index.slides(chapter, 1)
    val at = sentences.indexOfFirst { it.startWord != null && it.endWordExclusive != null && word < it.endWordExclusive }
    if (at < 0) return null
    return sentences.drop(at).flatMap { it.paragraphs }.firstOrNull { it.headingLevel == null }?.text?.trim()?.takeIf { it.isNotEmpty() }
}
