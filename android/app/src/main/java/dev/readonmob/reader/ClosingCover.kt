package dev.readonmob.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A cover that a drag turns over an open book, and that then goes to its place on the shelf. The drag goes down, or to the right
 * with [sideways], the way a cover that hangs on the left side closes. Opening goes the same way back. Everything that moves is a
 * picture that was ready before. Only drawing follows the finger, so no page is measured or built during a turn.
 *
 * [turn] goes from 0, the open book, to 1, the closed one. [flown] then goes from 0 to 1, the place on the shelf.
 */
@Stable
internal class ClosingCover(private val scope: CoroutineScope, private val sideways: Boolean) : FingerDrag(vertical = !sideways) {
    var turn by mutableFloatStateOf(0f)
        private set
    var flown by mutableFloatStateOf(0f)
        private set

    /** From 0 to 1 the cover on its place gives way to the book on the shelf. */
    private var landed by mutableFloatStateOf(0f)

    /** The book whose cover is between the page and the shelf. Both stand behind it then. */
    var flying by mutableStateOf<String?>(null)
        private set
    var picture by mutableStateOf<CoverPicture?>(null)

    /** The book comes from its shelf. Its page counts as open only after that. */
    var opening by mutableStateOf(false)
        private set

    /** The cover lies over the whole screen, so the shelf under it can go and the page can be built. */
    var covers by mutableStateOf(false)
        private set

    /** The page of the opening book has its place under the cover. */
    var pageStands = false
    private var moves: Job? = null
    private var movement = 0

    /** Scrolls the shelf until this place is whole on it. The shelf is not to be seen then. Null for a shelf that stays as it is. */
    var bringWhole: (suspend (LayoutCoordinates) -> Unit)? = null

    /** What the closed cover lies on, and the place of the same book on the shelf. Both are asked while drawing. */
    var over: LayoutCoordinates? = null
    private val places = ArrayList<LayoutCoordinates>()
    private var place: LayoutCoordinates? = null

    // The newest values from the screen.
    var enabled = false
    var id = ""
    var onShut: () -> Unit = {}
    var still = false
    var motionScale: Float? = null
    var density = 1f
    var size = IntSize.Zero

    private val reach get() = if (sideways) size.width * REACH_ASIDE else size.height * REACH_DOWN
    private var dragging = false
    private var dragged = 0f

    override val moving get() = dragged > 0f
    override val far get() = goesOn(0f)
    override var onFar: () -> Unit = {}

    private fun goesOn(speed: Float) = SwipeRules.goesOn(dragged / density, speed / density, reach / density)

    override fun canGo(distance: Float) = enabled && flying == null && reach > 0f && (distance > 0f || turn > 0f)

    /** Starts a movement. The one before it ends where it is and may not put anything back after that. */
    private fun move(end: () -> Unit = ::rest, steps: suspend () -> Unit) {
        halt()
        val own = movement
        moves = scope.launch {
            try {
                steps()
            } finally {
                if (own == movement) end()
            }
        }
    }

    private fun halt() {
        movement++
        moves?.cancel()
    }

    override fun drag(by: Float) {
        halt()
        if (!dragging) {
            dragging = true
            // A cover that was still on its way is taken where it is.
            dragged = turn * reach
        }
        dragged = (dragged + by).coerceIn(0f, reach)
        if (!still) turn = dragged / reach
    }

    override fun release(speed: Float) {
        if (!dragging) return
        val goes = goesOn(speed)
        dragging = false
        if (goes) shut() else letGo()
    }

    /** The cover turns a little with Android's Back gesture. */
    fun pull(progress: Float) {
        if (still || !enabled || flying != null) return
        halt()
        turn = progress * PULLED
    }

    /** The cover goes back, and the page is open again. */
    fun letGo() {
        if (flying == null) move { turnTo(0f) }
    }

    /** The page is gone. A cover on its way to the shelf goes on. */
    fun leave() {
        enabled = false
        if (flying == null) stop()
    }

    /** The cover turns, [onShut] puts the shelf behind it, and it goes to its place there. */
    fun shut() {
        if (flying != null) return
        if (still) {
            onShut()
            return stop()
        }
        move {
            turnTo(1f)
            flying = id
            onShut()
            // The shelf is built now, behind a cover that lies still.
            awaitPlace(SHELF_FRAMES) { findPlace() }
            place?.let { bringWhole?.invoke(it) }
            flown = 0f
            fly(1f)
            Animatable(0f).animateTo(1f, ReaderMotion.tweenSpec(LAND_MS, LinearEasing, durationScaleOverride = motionScale)) { landed = value }
        }
    }

    /** The same the other way round. [onOpen] puts the open book behind the cover. */
    fun open(book: String, onOpen: () -> Unit) {
        if (still) return onOpen()
        move {
            standOnShelf(book)
            over = null
            // The book on the shelf says where it stands after the next frame.
            repeat(2) { withFrameNanos { } }
            findPlace()
            onOpen()
            if (awaitPlace(PAGE_FRAMES) { picture != null && over?.isAttached == true } && place != null) {
                fly(0f)
                flying = null
                turnTo(0f)
            }
        }
    }

    /**
     * The same for a book whose page fills the screen. The shelf stays until the cover lies over it, and the page is built
     * after that, so no frame of the movement waits for either. A book that is not in view opens without this.
     */
    fun openOver(book: String) {
        if (still) return
        move {
            repeat(2) { withFrameNanos { } }
            if (!findPlace() || picture == null) return@move
            fly(0f, OPEN_FLY_MS)
            covers = true
            if (!awaitPlace(BUILD_FRAMES) { pageStands }) return@move
            flying = null
            turnTo(0f, OPEN_TURN_MS)
        }
        standOnShelf(book)
        pageStands = false
        opening = true
    }

    private fun standOnShelf(book: String) {
        if (picture?.bookId != book) picture = null
        flown = 1f
        turn = 1f
        flying = book
    }

    /** Something else needs the screen. */
    fun stop() {
        halt()
        rest()
    }

    private fun rest() {
        flying = null
        opening = false
        covers = false
        dragging = false
        dragged = 0f
        turn = 0f
        flown = 0f
        landed = 0f
        place = null
    }

    private suspend fun awaitPlace(frames: Int, isThere: () -> Boolean): Boolean {
        repeat(frames) { frame ->
            withFrameNanos { }
            if (frame > 0 && isThere()) return true
        }
        return false
    }

    /** The first copy of the book of which most is in view. On a shelf that brings it whole, a part or nothing of it is enough. */
    private fun findPlace(): Boolean {
        places.removeAll { !it.isAttached }
        place = if (bringWhole != null) places.firstOrNull { it.size.height > 0 } else places.firstOrNull {
            var root = it
            while (true) root = root.parentLayoutCoordinates ?: break
            val seen = root.localBoundingBoxOf(it, clipBounds = true)
            it.size.height > 0 && seen.height >= it.size.height * 0.6f && seen.width >= it.size.width * 0.6f
        }
        return place != null
    }

    private suspend fun turnTo(end: Float, ms: Int = TURN_MS) = Animatable(turn).animateTo(
        end, ReaderMotion.tweenSpec((ms * abs(end - turn)).roundToInt().coerceAtLeast(80), durationScaleOverride = motionScale),
    ) { turn = value }

    private suspend fun fly(end: Float, ms: Int = FLY_MS) = Animatable(flown).animateTo(
        end, ReaderMotion.tweenSpec(ms, FastOutSlowInEasing, durationScaleOverride = motionScale),
    ) { flown = value }

    fun stands(at: LayoutCoordinates) {
        if (at !in places) places += at
    }

    fun leaves(at: LayoutCoordinates?) {
        places.remove(at)
    }

    /** The book on the shelf waits until its cover is nearly there. */
    fun alphaOnShelf(at: LayoutCoordinates?) = if (at == place && flown < 1f) 0f else 1f

    /** The cover on its way. Without a place on the shelf it fades where it is. */
    fun DrawScope.drawFlight(room: LayoutCoordinates?, from: Rect, fill: Boolean) {
        val end = place?.takeIf { it.isAttached && room?.isAttached == true }
        val cover = picture
        if (end == null) {
            cover?.draw(this, from, 1f - flown, fill)
            return
        }
        val spot = room!!.localPositionOf(end, Offset.Zero)
        val face = Size(end.size.height * (cover?.shape ?: 1f), end.size.height.toFloat())
        cover?.draw(this, lerp(from, Rect(spot, face), flown), 1f - landed, fill)
    }

    companion object {
        /** A drag of this part of the page turns the cover all the way. */
        private const val REACH_DOWN = 0.36f
        private const val REACH_ASIDE = 0.7f

        /** How far Android's Back gesture turns it. */
        private const val PULLED = 0.22f
        private const val TURN_MS = 380
        private const val FLY_MS = 420
        private const val LAND_MS = 90

        /** Someone who opens a book wants to read, so this way is shorter. */
        private const val OPEN_FLY_MS = 240
        private const val OPEN_TURN_MS = 280
        private const val SHELF_FRAMES = 8
        private const val PAGE_FRAMES = 24

        /** A book that needs longer than this many frames shows that it loads. */
        private const val BUILD_FRAMES = 45

        /** How far the eye stands from a whole page and from a drawn book, in widths of the cover. As in the approved drawing. */
        const val PAGE_EYE = 3.5f
        const val BOOK_EYE = 7.3f
    }
}

/** The book that is closing or opening, for the shelf that holds its place. */
internal val LocalClosingCover = compositionLocalOf<ClosingCover?> { null }

@Composable
internal fun rememberClosingCover(sideways: Boolean = false): ClosingCover {
    val scope = rememberCoroutineScope()
    val cover = remember { ClosingCover(scope, sideways) }
    val still = rememberReducedMotion()
    val motionScale = LocalReaderMotionScale.current
    val density = LocalDensity.current.density
    val haptics = rememberReaderHaptics()
    SideEffect {
        cover.still = still
        cover.motionScale = motionScale
        cover.density = density
        cover.onFar = haptics::farEnough
    }
    return cover
}

/**
 * Draws the large picture of a cover. After [waitMs], so a page that opens without its cover is not slower. The picture stays as
 * long as the book is open. A reader who read on gets it with the new place, drawn when the cover starts to turn.
 */
@Composable
internal fun PrepareCover(cover: ClosingCover, request: BookCoverRequest, waitMs: Long = 0) {
    val context = LocalContext.current.applicationContext
    val latest by rememberUpdatedState(request)
    val drawnLook = remember(cover, request.bookId) { arrayOfNulls<CoverLook>(1) }
    suspend fun draw() {
        val wanted = latest
        cover.picture = CoverPicture.load(context, wanted) ?: cover.picture
        drawnLook[0] = wanted.look
    }
    LaunchedEffect(cover, request.bookId, request.words, request.dark, request.widthPx) {
        if (cover.picture?.bookId != request.bookId) cover.picture = null
        delay(waitMs)
        draw()
    }
    val turning by remember(cover) { derivedStateOf { cover.turn > 0f && cover.flying == null && !cover.opening } }
    LaunchedEffect(turning) { if (turning && drawnLook[0] != latest.look) draw() }
}

/** A drag over this turns the cover. A list inside scrolls first. */
internal fun Modifier.dragToShut(cover: ClosingCover): Modifier = this
    .onSizeChanged { cover.size = it }
    .nestedScroll(cover)
    .pointerInput(cover) { with(cover) { follow(first = false) } }

/**
 * The place of a book on a shelf. Only the book that is closing or opening is watched. What the shelf shows of it, [drawn], is the
 * cover until the large picture is there.
 */
@Composable
internal fun Modifier.coverPlace(bookId: String, drawn: () -> DrawnBook?): Modifier {
    val cover = LocalClosingCover.current ?: return this
    val watched by remember(cover, bookId) { derivedStateOf { cover.flying == bookId } }
    if (!watched) return this
    val at = remember(cover) { arrayOfNulls<LayoutCoordinates>(1) }
    SideEffect { if (cover.picture == null) cover.picture = drawn()?.let { CoverPicture(bookId, it) } }
    DisposableEffect(cover) { onDispose { cover.leaves(at[0]) } }
    return onGloballyPositioned { at[0] = it; cover.stands(it) }.graphicsLayer { alpha = cover.alphaOnShelf(at[0]) }
}

/** The cover that turns over the whole page of an open book, and then goes to its shelf. */
@Composable
internal fun PageCover(cover: ClosingCover) {
    val layer = rememberGraphicsLayer()
    val plain = MaterialTheme.colorScheme.surfaceVariant
    Spacer(
        Modifier.fillMaxSize().onGloballyPositioned { cover.over = it }.drawBehind {
            val turn = cover.turn
            val room = Rect(Offset.Zero, size)
            if (cover.flying != null) {
                with(cover) { drawFlight(cover.over, room, fill = false) }
            } else if (turn > 0f) {
                drawRect(Color.Black, alpha = 0.38f * turn)
                val degrees = -90f * (1 - turn)
                turned(layer, room, degrees, atLeft = true, ClosingCover.PAGE_EYE, 0.38f) { cover.picture?.draw(this, room) ?: drawRect(plain) }
                // The edge comes in from the side of the screen, so it does not appear all at once.
                val thick = PAGE_BOARD.toPx() * (turn / 0.08f).coerceAtMost(1f)
                boardEdge(room, degrees, atLeft = true, ClosingCover.PAGE_EYE, thick, cover.picture?.board ?: plain)
            }
        },
    )
}

/** Draws [face] in [room] on a board that hangs on its left or right side. The board gets darker as it stands up. */
internal fun DrawScope.turned(layer: GraphicsLayer, room: Rect, degrees: Float, atLeft: Boolean, eye: Float, shade: Float, face: DrawScope.() -> Unit) {
    layer.record(size = IntSize(room.width.roundToInt(), room.height.roundToInt())) {
        face()
        drawRect(Color.Black, alpha = shade * (1 - cos(Math.toRadians(degrees.toDouble())).toFloat()))
    }
    layer.clip = true
    layer.rotationY = degrees
    layer.pivotOffset = Offset(if (atLeft) 0f else room.width, room.height / 2)
    // Android counts this distance in units of 72 pixels.
    layer.cameraDistance = room.width * eye / 72f
    translate(room.left, room.top) { drawLayer(layer) }
}
