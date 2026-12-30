package dev.readonmob.reader.notes

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.BinRow
import dev.readonmob.reader.BinRows
import dev.readonmob.reader.BookBack
import dev.readonmob.reader.ClosingCover
import dev.readonmob.reader.GlassButton
import dev.readonmob.reader.JOURNAL_BOARD
import dev.readonmob.reader.boardEdge
import kotlin.math.sin
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconMark
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.behindGlass
import dev.readonmob.reader.dragToShut
import dev.readonmob.reader.profile.fact
import dev.readonmob.reader.rememberBehindGlass
import dev.readonmob.reader.rememberBinRows
import dev.readonmob.reader.turned
import java.time.LocalDate
import kotlin.math.ceil
import kotlin.math.roundToInt

private val SPREAD_TOP_GAP = 19.dp
private val ENTRIES_TOP_GAP = 35.dp
private val BOTTOM_CLEARANCE = 128.dp

/** Actions reported by the Inside Cover screen. */
internal data class JournalInsideCoverActions(
    val onDressCover: () -> Unit,
    /** Turns the cover over the book and goes to the shelf. */
    val onShut: () -> Unit,
    val onOpenEntry: (String) -> Unit,
    val onWrite: () -> Unit,
    val onResumeDraft: (JournalDraftCard) -> Unit = {},
    val onDeleteEntry: (String) -> Unit = {},
    val onDeleteDraft: (JournalDraftCard) -> Unit = {},
)

/**
 * Screen 2a: Open journal book spread with a plain left inside cover, title and entry count
 * on the right page, and the list of entries below.
 * Matches docs/design/identity/approved/08-journal-inside-cover.jpg.
 */
@Composable
internal fun JournalInsideCoverScreen(
    book: JournalBookCard,
    drafts: List<JournalDraftCard>,
    actions: JournalInsideCoverActions,
    contentPadding: PaddingValues = PaddingValues(),
    listState: LazyListState = rememberLazyListState(),
    nowYear: Int = LocalDate.now().year,
    closing: ClosingCover? = null,
    /** It is the page that Back leaves, and not one that stands behind another. */
    isCurrent: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val leftHanded = LocalLeftHanded.current
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    BookBack(closing, isCurrent, actions.onShut)
    val bins = rememberBinRows(listState)
    val rowPlacement = journalRowPlacement()
    val glass = rememberBehindGlass()

    Box(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .then(if (closing == null) Modifier else Modifier.dragToShut(closing))
            .padding(contentPadding),
    ) {
        Column(Modifier.fillMaxSize().behindGlass(glass)) {
            JournalTopBar(
                startLabel = stringResource(R.string.journal_title),
                actionLabel = stringResource(R.string.journal_shut),
                onStart = actions.onShut,
                statusBar = statusBar,
            )
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().journalListFade(listState),
                contentPadding = PaddingValues(top = SPREAD_TOP_GAP, bottom = BOTTOM_CLEARANCE),
            ) {
                item(key = "spread", contentType = "spread") {
                    JournalOpenBookSpread(
                        book = book,
                        nowYear = nowYear,
                        onShut = actions.onShut,
                        onDressCover = actions.onDressCover,
                        closing = closing,
                    )
                    Spacer(Modifier.height(ENTRIES_TOP_GAP))
                }
                if (drafts.isNotEmpty()) {
                    items(drafts, key = { "draft-${it.id}" }, contentType = { "draft" }) { draft ->
                        JournalDraftRow(draft, date(draft.updatedAtMillis, nowYear), bins, onDelete = { actions.onDeleteDraft(draft) }, onClick = { actions.onResumeDraft(draft) }, modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = rowPlacement))
                    }
                }
                if (book.entries.isEmpty()) {
                    item(key = "empty", contentType = "empty") {
                        Text(
                            text = stringResource(R.string.journal_section_empty),
                            modifier = Modifier.padding(horizontal = 28.dp),
                            style = ReaderType.ui(fontSize = 16.sp, lineHeight = 24.sp).fullLines(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    items(book.entries, key = { it.id }, contentType = { "entry" }) { entry ->
                        JournalEntryListRow(
                            entry = entry,
                            nowYear = nowYear,
                            bins = bins,
                            onDelete = { actions.onDeleteEntry(entry.id) },
                            onClick = { actions.onOpenEntry(entry.id) },
                            modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = rowPlacement),
                        )
                    }
                }
            }
        }
        GlassButton(
            icon = ReaderIcon.PENCIL,
            label = stringResource(R.string.diary_write),
            onClick = actions.onWrite,
            modifier = Modifier.align(if (leftHanded) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight),
            leftHanded = leftHanded,
            onBar = true,
            behind = glass,
        )
    }
}

/**
 * Physical open hardcover spread matching round-36-build.py:
 * at 390 dp wide, outer boards sit at x = 18..378 (360 dp wide), height 286 dp (inner 276 dp),
 * left kraft endpaper 183 dp wide, right cream first page 167 dp wide, spine crease shadow 44 dp wide.
 */
@Composable
internal fun JournalOpenBookSpread(
    book: JournalBookCard,
    nowYear: Int,
    onShut: () -> Unit,
    onDressCover: () -> Unit,
    modifier: Modifier = Modifier,
    closing: ClosingCover? = null,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val boardColor = remember(book.cloth) { JournalBookAppearance.boardRimColor(book.cloth) }
    val shutLabel = stringResource(R.string.journal_shut)
    val dressLabel = stringResource(R.string.journal_dress_cover)

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 12.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        val spreadWidth = maxWidth.coerceAtMost(460.dp)
        val scale = spreadWidth.value / 360f
        val baseOuterHeight = (286f * scale).dp
        val border = (5f * scale).dp
        val leftBoardW = (188f * scale).dp
        val rightBoardW = spreadWidth - leftBoardW
        val endpaperW = (leftBoardW - border).coerceAtLeast(1.dp)
        val firstPageW = (rightBoardW - border).coerceAtLeast(1.dp)
        val gutterHalf = (22f * scale).dp
        val density = LocalDensity.current.density
        val shadowBitmap = remember(spreadWidth, baseOuterHeight, dark, density) {
            if (dark) null else createSpreadShadow(
                widthPx = ((spreadWidth.value - 16f * scale) * density).roundToInt().coerceAtLeast(1),
                heightPx = ((276f * scale) * density).roundToInt().coerceAtLeast(1),
                blurPx = (9f * scale * density).coerceAtLeast(1f),
                radiusPx = 6f * scale * density,
                colorArgb = ReaderTokens.JournalCloth.spreadShadow.toArgb(),
            )
        }

        Box(
            modifier = Modifier
                .size(width = spreadWidth, height = baseOuterHeight)
                .heightIn(min = baseOuterHeight)
                .then(if (closing == null) Modifier else Modifier.turningCover(closing, leftBoardW))
                .drawBehind {
                    val boardR = CornerRadius(4.dp.toPx() * scale)
                    val pageR = CornerRadius(1.5.dp.toPx() * scale)
                    val borderPx = border.toPx()
                    val leftBoardPx = leftBoardW.toPx()
                    val rightBoardPx = size.width - leftBoardPx
                    if (shadowBitmap != null) {
                        val pad = (shadowBitmap.bitmap.width - (size.width - 16f * scale * density)) / 2f
                        drawImage(
                            shadowBitmap.bitmap,
                            Offset(8f * scale * density - pad, borderPx + 8f * scale * density - pad),
                        )
                    } else {
                        val edgeStroke = Stroke(1.dp.toPx())
                        drawRoundRect(
                            ReaderTokens.JournalCloth.darkSpreadEdge,
                            Offset(-0.5.dp.toPx(), -0.5.dp.toPx()),
                            Size(leftBoardPx + 0.5.dp.toPx(), size.height + 1.dp.toPx()),
                            boardR,
                            style = edgeStroke,
                        )
                        drawRoundRect(
                            ReaderTokens.JournalCloth.darkSpreadEdge,
                            Offset(leftBoardPx, -0.5.dp.toPx()),
                            Size(rightBoardPx + 0.5.dp.toPx(), size.height + 1.dp.toPx()),
                            boardR,
                            style = edgeStroke,
                        )
                    }
                    // Left and right cloth boards meeting at the spine.
                    drawRoundRect(boardColor, Offset.Zero, Size(leftBoardPx, size.height), boardR)
                    drawRoundRect(boardColor, Offset(leftBoardPx, 0f), Size(rightBoardPx, size.height), boardR)
                    // Left kraft inside cover and right cream page.
                    val pageH = (size.height - 2 * borderPx).coerceAtLeast(1f)
                    drawRoundRect(
                        ReaderTokens.JournalCloth.endpaper,
                        Offset(borderPx, borderPx),
                        Size(leftBoardPx - borderPx, pageH),
                        pageR,
                    )
                    drawRoundRect(
                        ReaderTokens.JournalCloth.firstPage,
                        Offset(leftBoardPx, borderPx),
                        Size(rightBoardPx - borderPx, pageH),
                        pageR,
                    )
                },
        ) {
            // Left inside cover.
            Spacer(
                modifier = Modifier
                    .offset(x = border, y = border)
                    .size(width = endpaperW, height = baseOuterHeight - border * 2)
                    .clipToBounds()
                    .clickable(role = Role.Button, onClickLabel = shutLabel, onClick = onShut)
                    .semantics { contentDescription = shutLabel },
            )

            // Center gutter shadow across the book crease (under page text).
            Spacer(
                modifier = Modifier
                    .offset(x = leftBoardW - gutterHalf, y = border)
                    .size(width = gutterHalf * 2, height = baseOuterHeight - border * 2)
                    .drawBehind {
                        drawRect(
                            Brush.horizontalGradient(
                                0f to Color.Transparent,
                                0.5f to ReaderTokens.JournalCloth.spreadGutter,
                                1f to Color.Transparent,
                            ),
                        )
                    },
            )

            // Right page: book title, entry count and first entry date.
            val countText = pluralStringResource(R.plurals.diary_count, book.entryCount, book.entryCount)
            Column(
                modifier = Modifier
                    .offset(x = leftBoardW, y = border)
                    .size(width = firstPageW, height = baseOuterHeight - border * 2)
                    .padding(start = (22f * scale).dp, end = (14f * scale).dp, top = (30.5f * scale).dp, bottom = (12f * scale).dp)
                    .semantics(mergeDescendants = true) {
                        customActions = listOf(CustomAccessibilityAction(dressLabel) { onDressCover(); true })
                    },
            ) {
                Text(
                    text = book.name,
                    modifier = Modifier.semantics { heading() },
                    style = ReaderType.book(fontSize = 26.sp, lineHeight = 34.sp, color = ReaderTokens.JournalCloth.pageInk).fullLines(),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height((14.5f * scale).dp))
                JournalCoverDate(countText, book.firstEntryMillis, nowYear)

            }
        }
    }
}

@Composable
private fun JournalCoverDate(count: String, millis: Long?, nowYear: Int) {
    val style = ReaderType.ui(fontSize = 16.sp, lineHeight = 24.sp, color = ReaderTokens.JournalCloth.pageQuiet).fullLines()
    val measurer = rememberTextMeasurer()
    BoxWithConstraints {
        val width = constraints.maxWidth
        val date = millis?.let {
            listOf(false, true).firstNotNullOfOrNull { short ->
                JournalDates.coverDate(it, short, nowYear).takeIf { label ->
                    !measurer.measure(label, style, softWrap = false, maxLines = 1,
                        constraints = Constraints(maxWidth = width)).didOverflowWidth
                }
            }
        }
        Text(
            text = if (date == null) count else stringResource(R.string.journal_since, count, date),
            style = style,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The left half of the drawn book turns over the right one. */
@Composable
private fun Modifier.turningCover(closing: ClosingCover, leftWidth: Dp): Modifier {
    val board = rememberGraphicsLayer()
    val plain = MaterialTheme.colorScheme.surfaceVariant
    return onGloballyPositioned { closing.over = it }.drawWithContent {
        val turn = closing.turn
        val spine = leftWidth.toPx()
        when {
            closing.flying != null -> Unit
            turn <= 0f -> drawContent()
            else -> {
                clipRect(left = spine, right = size.width * 1.1f, bottom = size.height * 1.1f) { this@drawWithContent.drawContent() }
                val page = Rect(spine, 0f, size.width, size.height)
                drawRect(Color.Black, page.topLeft, page.size, 0.27f * (turn - 0.35f).coerceAtLeast(0f))
                val thick = JOURNAL_BOARD.toPx()
                val cloth = closing.picture?.board ?: plain
                if (turn < 0.5f) {
                    val inside = Rect(0f, 0f, spine, size.height)
                    turned(board, inside, 180f * turn, atLeft = false, ClosingCover.BOOK_EYE, 0.3f) { this@drawWithContent.drawContent() }
                    boardEdge(inside, 180f * turn, atLeft = false, ClosingCover.BOOK_EYE, thick, cloth)
                } else {
                    val degrees = -180f * (1 - turn)
                    // The front stands one thickness beside the inside, so the edge stays in its place when the sides change.
                    val front = page.translate(thick * sin(Math.toRadians(degrees.toDouble())).toFloat(), 0f)
                    turned(board, front, degrees, atLeft = true, ClosingCover.BOOK_EYE, 0.3f) {
                        val room = Rect(Offset.Zero, page.size)
                        closing.picture?.draw(this, room, fill = true) ?: drawRect(plain)
                    }
                    boardEdge(front, degrees, atLeft = true, ClosingCover.BOOK_EYE, thick, cloth)
                }
            }
        }
    }
}

/** Where the closed cover lies on the drawn book, seen from [room]. */
internal fun ClosingCover.rightHalf(room: LayoutCoordinates?): Rect? {
    val spread = over?.takeIf { it.isAttached && room?.isAttached == true } ?: return null
    val spot = room!!.localPositionOf(spread, Offset.Zero)
    val spine = spread.size.width * (188f / 360f)
    return Rect(spot.x + spine, spot.y, spot.x + spread.size.width, spot.y + spread.size.height)
}

private fun date(millis: Long, nowYear: Int) = JournalDates.entryListDate(millis, nowYear = nowYear)

/** An entry that is not saved yet. It looks like any other, with a pencil and the word Draft. [below] stands under its words. */
@Composable
internal fun JournalDraftRow(draft: JournalDraftCard, below: String, bins: BinRows, onDelete: () -> Unit, onClick: () -> Unit, modifier: Modifier = Modifier) =
    EntryRow("draft-${draft.id}", draft.preview, below, stringResource(R.string.diary_delete_draft), draft = true, bins, onDelete, onClick, modifier)

@Composable
private fun JournalEntryListRow(entry: JournalEntryCard, nowYear: Int, bins: BinRows, onDelete: () -> Unit, onClick: () -> Unit, modifier: Modifier) {
    val day = remember(entry.createdAtMillis, nowYear) { date(entry.createdAtMillis, nowYear) }
    EntryRow(entry.id, entry.headline, day, stringResource(R.string.diary_delete_entry), draft = false, bins, onDelete, onClick, modifier)
}

@Composable
private fun EntryRow(id: String, headline: String, below: String, remove: String, draft: Boolean, bins: BinRows, onDelete: () -> Unit, onClick: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    BinRow(bins, id, remove, onDelete, modifier = modifier, below = 20.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { customActions = listOf(CustomAccessibilityAction(remove) { onDelete(); true }) }
                .heightIn(min = 66.dp)
                .padding(start = 28.dp, end = 28.dp, bottom = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = headline.ifBlank { stringResource(R.string.journal_untitled_entry) },
                    modifier = Modifier.weight(1f, fill = false),
                    color = colors.onSurface,
                    style = ReaderType.title(fontSize = 17.sp, lineHeight = 25.sp).fullLines(),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (draft) {
                    ReaderIconMark(ReaderIcon.PENCIL, Modifier.padding(start = 10.dp), colors.onSurfaceVariant, size = 16.dp)
                    Text(
                        stringResource(R.string.slip_draft), Modifier.padding(start = 4.dp), colors.onSurfaceVariant,
                        style = ReaderType.title(fontSize = 15.sp, lineHeight = 21.sp).fullLines(), maxLines = 1,
                    )
                }
            }
            Text(
                text = below,
                color = colors.fact,
                style = ReaderType.ui(fontSize = 15.sp, lineHeight = 21.sp).fullLines(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private class CachedShadow(val bitmap: ImageBitmap)

private fun createSpreadShadow(
    widthPx: Int,
    heightPx: Int,
    blurPx: Float,
    radiusPx: Float,
    colorArgb: Int,
): CachedShadow {
    val pad = ceil(blurPx * 2.5f).toInt().coerceAtLeast(2)
    val bitmap = Bitmap.createBitmap(widthPx + pad * 2, heightPx + pad * 2, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colorArgb
        maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
    }
    canvas.drawRoundRect(
        RectF(pad.toFloat(), pad.toFloat(), (pad + widthPx).toFloat(), (pad + heightPx).toFloat()),
        radiusPx,
        radiusPx,
        paint,
    )
    return CachedShadow(bitmap.asImageBitmap().also { it.prepareToDraw() })
}
