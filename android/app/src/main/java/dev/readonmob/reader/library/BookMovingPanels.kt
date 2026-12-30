package dev.readonmob.reader.library

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.HairlineDivider
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.LeavesByItself
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.StandingBook
import dev.readonmob.reader.TextPromptDialog
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.coverLook
import dev.readonmob.reader.rememberMotionSpec
import dev.readonmob.reader.notes.NoticeBar
import java.io.File
import kotlin.math.roundToInt

private const val TILT = -4f
private const val SMALL_COVER = 40f
private const val FAN = 3
private const val LARGE_TEXT = 1.3f

/** What the panel of picked books needs below the last shelf, beyond the bar and the words above it. */
internal val PICKING_ROOM = 90.dp

private val DropShape = RoundedCornerShape(topStart = 6.dp, topEnd = 30.dp, bottomEnd = 30.dp, bottomStart = 6.dp)

/** Stands over the whole page: the book in the hand with the buttons it can be dropped on, and the panel of the picked books. */
@Composable
internal fun BookMovingPanels(moving: BookMoving, coverFile: (String) -> File) {
    WhileCarrying(moving)
    DisposableEffect(moving) { onDispose { moving.leave() } }
    if (moving.carrying) Carrying(moving, coverFile)
    if (moving.picking) {
        BackHandler { moving.stopPicking() }
        Box(Modifier.fillMaxSize()) { PickedBooks(moving, coverFile, Modifier.align(Alignment.BottomCenter)) }
    }
    if (moving.naming != null) {
        TextPromptDialog(
            title = stringResource(R.string.library_new_shelf),
            label = stringResource(R.string.library_shelf_name_hint),
            onDismiss = { moving.name(null) },
            onSave = { moving.name(it) },
            nameIsUsed = { name -> moving.rows.any { it.shelf?.shelf?.name.equals(name, ignoreCase = true) } },
        )
    }
}

@Composable
private fun Carrying(moving: BookMoving, coverFile: (String) -> File) {
    val held = moving.carried ?: return
    val item = held.book.item
    val blue = MaterialTheme.colorScheme.primary
    Box(
        Modifier.fillMaxSize().onPlaced { moving.pageAt = it.positionInRoot() }.drawBehind {
            val room = if (moving.isLanding) null else moving.gapRoom()
            if (room != null) {
                val at = room.bottomLeft + moving.listAt - moving.pageAt
                drawRoundRect(blue, Offset(at.x, at.y + 9.dp.toPx()), Size(room.width, 4.dp.toPx()), CornerRadius(2.dp.toPx()))
            }
        },
    ) {
        if (!moving.isLanding) DropButtons(moving, takeOff = held.shelfId != null, Modifier.align(Alignment.BottomCenter))
        StandingBook(
            remember(item.book.id) { coverFile(item.book.id) }, item.book.id, item.book.title, item.book.author, remember(item) { item.coverLook() }, held.book.fit,
            Modifier
                .offset { moving.carriedAt().let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }
                .graphicsLayer { rotationZ = TILT * moving.lifted() }
                .dropShadow(RoundedCornerShape(3.dp), Shadow(20.dp, Color.Black, offset = DpOffset(0.dp, 10.dp), alpha = 0.28f)),
        )
    }
}

@Composable
private fun DropButtons(moving: BookMoving, takeOff: Boolean, modifier: Modifier) {
    val labels = listOfNotNull(
        DropButton.PICK_MORE to stringResource(R.string.moving_pick_more),
        DropButton.NEW_SHELF to stringResource(R.string.library_new_shelf),
        if (takeOff) DropButton.TAKE_OFF to stringResource(R.string.moving_take_off) else null,
    )
    DisposableEffect(moving) { onDispose { moving.buttons.clear() } }
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().background(colors.background).navigationBarsPadding().padding(horizontal = 14.dp).padding(top = 12.dp, bottom = 20.dp).height(IntrinsicSize.Max),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for ((button, label) in labels) {
            val over = moving.button == button
            Box(
                Modifier
                    .weight(1f).fillMaxHeight().heightIn(min = 78.dp)
                    .onPlaced { moving.buttons[button] = it.boundsInRoot() }
                    .background(if (over) colors.primary else colors.surfaceContainer, DropShape)
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = if (over) colors.onPrimary else colors.onSurface, textAlign = TextAlign.Center, style = ReaderType.ui(16.sp, 21.sp, FontWeight.Medium).fullLines())
            }
        }
    }
}

/** The books the reader picked, small, and where they can go. A tap on the blue name of a shelf moves them there. */
@Composable
private fun PickedBooks(moving: BookMoving, coverFile: (String) -> File, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val count = moving.picked.size
    val large = LocalDensity.current.fontScale > LARGE_TEXT
    Column(modifier.fillMaxWidth().background(colors.background).pointerInput(Unit) {}.navigationBarsPadding()) {
        HairlineDivider()
        Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 16.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!large) SmallCovers(moving.picked.takeLast(FAN), coverFile)
            Column(Modifier.weight(1f).padding(start = if (large) 6.dp else 16.dp)) {
                Text(
                    pluralStringResource(R.plurals.moving_picked, count, count), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, colors.onSurface,
                    style = ReaderType.ui(17.sp, 24.sp, FontWeight.Medium).fullLines(),
                )
                Text(
                    stringResource(if (count == 0) R.string.moving_tap_books else R.string.moving_tap_name), color = colors.onSurfaceVariant,
                    style = ReaderType.ui(15.sp, 21.sp).fullLines(),
                )
            }
            WordButton(stringResource(R.string.reader_cancel), moving::stopPicking, Modifier.padding(start = 8.dp), colors.primary, contentAlignment = Alignment.Center)
        }
        val buttons: @Composable (Modifier) -> Unit = { room ->
            PanelButton(stringResource(R.string.library_new_shelf), count > 0, room, moving::nameShelfForPicked)
            PanelButton(stringResource(R.string.moving_take_off), moving.picked.any { it.shelfId != null }, room) { moving.movePicked(MoveTo.OffShelf) }
        }
        val around = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 14.dp)
        if (large) Column(around, Arrangement.spacedBy(8.dp)) { buttons(Modifier.fillMaxWidth()) }
        else Row(around, Arrangement.spacedBy(6.dp)) { buttons(Modifier.weight(1f)) }
    }
}

@Composable
private fun PanelButton(label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.heightIn(min = 48.dp).background(colors.surfaceContainer, DropShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (enabled) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.6f), textAlign = TextAlign.Center, style = ReaderType.ui(16.sp, 22.sp, FontWeight.Medium).fullLines())
    }
}

/** The last picked books, one half over the other. */
@Composable
private fun SmallCovers(books: List<BookOnShelf>, coverFile: (String) -> File) {
    Box(Modifier.width(102.dp).height(74.dp)) {
        books.forEachIndexed { i, picked ->
            val book = picked.book.item.book
            val ratio = picked.book.fit.height / picked.book.fit.width
            StandingBook(
                remember(book.id) { coverFile(book.id) }, book.id, book.title, book.author, remember(picked) { picked.book.item.coverLook() },
                remember(picked) { Hardcover.standing(SMALL_COVER, book.wordCount, ratio) },
                Modifier.align(Alignment.BottomStart).offset(x = (i * 25).dp).graphicsLayer { rotationZ = (i - 1) * 5f },
            )
        }
    }
}

/** Says where the books went, with Undo beside it. */
@Composable
internal fun MovedBar(mover: BookMover, modifier: Modifier = Modifier) {
    val notice = mover.notice
    var shown by remember(mover) { mutableStateOf(notice) }
    if (notice != null) {
        LeavesByItself(notice, mover::forget)
        SideEffect { shown = notice }
    }
    val fade = rememberMotionSpec<Float>(120)
    AnimatedVisibility(visible = notice != null, modifier = modifier, enter = fadeIn(fade), exit = fadeOut(fade)) {
        (notice ?: shown)?.let {
            val message = it.shelf?.let { shelf -> stringResource(R.string.moving_moved, shelf) }
                ?: stringResource(R.string.moving_taken_off)
            NoticeBar(message, mover::forget, mover::undo)
        }
    }
}
