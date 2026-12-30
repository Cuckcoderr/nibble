package dev.readonmob.reader.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.LocalWheelMode
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderCheckboxRow
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.SlipColors
import dev.readonmob.reader.WheelGlass
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.nextColor
import dev.readonmob.reader.profile.mode
import dev.readonmob.reader.text.CategoryFan
import dev.readonmob.reader.text.CategoryRow
import dev.readonmob.reader.text.FanGeometry

/** The color square, the star and the quote sign, on the side away from the button. The square opens the colors. */
@Composable
internal fun NoteMarks(
    slip: SlipColors?, category: String?, starred: Boolean, quoted: Boolean, enabled: Boolean, leftHanded: Boolean,
    onStar: () -> Unit, onQuote: () -> Unit, onCategory: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val spoken = category?.let { stringResource(R.string.note_category_named, it) } ?: stringResource(R.string.note_category_none)
    CompositionLocalProvider(LocalLayoutDirection provides if (leftHanded) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(51.dp, 48.dp).clickable(enabled, role = Role.Button, onClick = onCategory).semantics { contentDescription = spoken },
                contentAlignment = BiasAlignment(-0.08f, 0f),
            ) {
                val fill = slip?.fill ?: colors.surfaceVariant
                val line = slip?.line ?: colors.onSurfaceVariant
                Box(
                    Modifier
                        .size(25.dp)
                        .clip(RoundedCornerShape(topStart = 7.dp, topEnd = 7.dp, bottomStart = 2.dp, bottomEnd = 2.dp))
                        .background(fill)
                        .drawBehind { drawRect(line, Offset(0f, size.height - 3.dp.toPx()), Size(size.width, 3.dp.toPx())) },
                )
            }
            Row {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    SlipSign(ReaderIcon.QUOTE, R.string.notes_quote_badge, quoted, colors.onSurface, onQuote, 24.dp, enabled)
                    SlipSign(ReaderIcon.SLIP_STAR, R.string.notes_star, starred, colors.onSurface, onStar, 24.dp, enabled)
                }
            }
        }
    }
}

/** The colors of the book on the same wheel as over chosen words. More has the choices about the kept words. */
@Composable
internal fun NoteWheel(
    categories: List<BookCategory>, currentId: String?, dark: Boolean, leftHanded: Boolean, modifier: Modifier,
    onChoose: (BookCategory) -> Unit, onNew: (HighlightMarker) -> Unit, onMore: () -> Unit, onDone: () -> Unit,
) {
    val density = LocalDensity.current
    val lift = FanGeometry.lift(WindowInsets.navigationBars.getBottom(density) / density.density)
    val thumb = if (leftHanded) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight
    val next = remember(categories) { categories.nextColor() }
    CompositionLocalProvider(LocalWheelMode provides MaterialTheme.colorScheme.mode) {
        Box(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).height((FanGeometry.PANEL + lift).dp)) {
            WordButton(
                stringResource(R.string.reader_page_more), onMore,
                Modifier.align(if (leftHanded) AbsoluteAlignment.BottomRight else AbsoluteAlignment.BottomLeft)
                    .padding(start = 28.dp, end = 28.dp, bottom = (lift + FanGeometry.SIDE_BOTTOM).dp),
            )
            CategoryFan(categories, currentId, next, dark, leftHanded, lift, onChoose, onRename = null, { next?.let(onNew) }, Modifier.align(thumb))
            WheelGlass(ReaderIcon.CHECK, stringResource(R.string.note_done), onDone, lift.dp, Modifier.align(thumb), leftHanded)
        }
    }
}

/** What the reader must know or decide before the note can go on. It stands above the words. */
@Composable
internal fun NoteMessages(session: NoteEditorSessionState, overlapWith: String?, actions: NotePanelActions, modifier: Modifier) {
    val stale = session.commitStatus as? NoteCommitStatus.StaleRevision
    val failed = session.commitStatus as? NoteCommitStatus.Failed
    when {
        overlapWith != null -> NoteMessage(
            modifier,
            stringResource(R.string.fan_overlap, overlapWith),
            R.string.fan_change to actions.onReplaceMarks,
            R.string.reader_cancel to actions.onKeepMarks,
        )
        stale != null -> NoteMessage(
            modifier,
            stringResource(R.string.note_changed_elsewhere),
            R.string.note_take_latest to actions.onReloadLatest,
            R.string.note_keep_mine to { actions.onOverwrite(stale.currentUpdatedAtMillis) },
        )
        failed != null -> NoteMessage(modifier, stringResource(R.string.note_not_saved), R.string.note_try_again to actions.onSave)
        session.draftStatus is DraftSaveStatus.Failed -> NoteMessage(modifier, stringResource(R.string.note_draft_not_saved))
    }
}

@Composable
private fun NoteMessage(modifier: Modifier, text: String, vararg choices: Pair<Int, () -> Unit>) = Column(modifier.padding(start = 28.dp, end = 28.dp, bottom = 6.dp)) {
    Text(
        text = text,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = ReaderType.ui(fontSize = 16.sp, lineHeight = 22.sp),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) { choices.forEach { (label, onClick) -> WordButton(stringResource(label), onClick) } }
}

/** The book's categories, + New, and the few choices that every note has. */
@Composable
internal fun NoteChoices(
    session: NoteEditorSessionState,
    categories: List<BookCategory>,
    excerpt: TextFieldState,
    dark: Boolean,
    onChange: ((NoteEditorSessionState) -> NoteEditorSessionState) -> Unit,
    under: Dp,
    clear: Dp,
    modifier: Modifier,
    onNew: (HighlightMarker) -> Unit,
) {
    val next = remember(categories) { categories.nextColor() }
    Column(
        // [clear] is the part of [under] that ends the scrolling above the corner. A list that fits looks the same.
        modifier.padding(bottom = clear).verticalScroll(rememberScrollState()).padding(start = 28.dp, end = 28.dp, bottom = (under - clear).coerceAtLeast(0.dp)),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        categories.forEach { category ->
            CategoryRow(category.name, category.color, dark, category.id == session.categoryId, Modifier.fillMaxWidth()) { onChange { it.withCategory(category.id) } }
        }
        if (next != null) {
            CategoryRow(stringResource(R.string.fan_new), next, dark, chosen = false, Modifier.fillMaxWidth()) { onNew(next) }
        } else {
            Text(stringResource(R.string.fan_full), Modifier.padding(vertical = 10.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = ReaderType.ui(fontSize = 16.sp, lineHeight = 22.sp))
        }
        if (excerpt.text.isNotBlank() || session.includeSelection) {
            ReaderCheckboxRow(stringResource(R.string.note_keep_words), session.includeSelection, { onChange { it.withIncludeSelection(!it.includeSelection) } })
        }
        if (session.includeSelection) {
            val label = stringResource(R.string.note_edit_words)
            Text(label, Modifier.clearAndSetSemantics { }, MaterialTheme.colorScheme.onSurfaceVariant, style = ReaderType.ui(fontSize = 15.sp, lineHeight = 20.sp))
            BasicTextField(
                state = excerpt,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = label },
                textStyle = ReaderType.book(fontSize = 18.sp, lineHeight = 27.sp, color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            )
        }
    }
}
