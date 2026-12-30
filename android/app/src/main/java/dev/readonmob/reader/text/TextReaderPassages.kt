package dev.readonmob.reader.text

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.toTextSourceRange
import dev.readonmob.reader.epub.BookPicture
import dev.readonmob.reader.tokens

private enum class PassageSlot { Previous, Focused, Next, YourPlace }

/** The space between the passage and the ones above and below it. */
private val NEIGHBOR_GAP = 26.dp

/** A line of the page: where its row begins and how low its letters reach. */
internal class LineSpan(val top: Float, val lettersEnd: Float)

/** Where the page ends above a panel that begins at [edge], so that no letter is cut. [lines] run from top to bottom. */
internal fun wholeLinesEnd(lines: Sequence<LineSpan>, edge: Float): Float =
    lines.firstOrNull { it.lettersEnd > edge }?.top?.coerceAtMost(edge) ?: edge

/** Where the page begins under an upper edge at [edge]: the first line that starts there or lower, or [end] with no such line. */
internal fun wholeLinesStart(lines: Sequence<LineSpan>, edge: Float, end: Float): Float =
    lines.firstOrNull { it.top >= edge }?.top ?: end

private fun PassageGeometry.lines(): Sequence<LineSpan> = layouts.keys.sorted().asSequence().flatMap { index ->
    val layout = layouts.getValue(index)
    val top = coords[index]?.takeIf { it.isAttached }?.positionInRoot()?.y ?: return@flatMap emptySequence()
    (0 until layout.lineCount).asSequence().map { line ->
        // Descenders end about half way between the baseline and the bottom of the row.
        LineSpan(top + layout.getLineTop(line), top + (layout.getLineBaseline(line) + layout.getLineBottom(line)) / 2)
    }
}

/**
 * While a panel covers the page, a line of the passage is drawn whole or not at all. That counts above the panel and, when the
 * page has moved up, under the upper edge of its window at [windowTop]. It only hides, so no word moves.
 */
private fun Modifier.wholeLinesAbovePanel(
    panelTop: () -> Float,
    windowTop: () -> Float,
    ownTop: MutableFloatState,
    geometry: PassageGeometry,
    scroll: ScrollState,
): Modifier = onGloballyPositioned { ownTop.floatValue = it.positionInRoot().y }.drawWithContent {
    val edge = panelTop()
    if (edge.isInfinite()) {
        drawContent()
    } else {
        // A scroll moves the lines, so they are counted again.
        scroll.value
        val own = ownTop.floatValue
        val upper = windowTop()
        val from = if (upper > own) wholeLinesStart(geometry.lines(), upper, own + size.height) - own else 0f
        // A rectangle that ends above its start would be turned round, so it ends at its start at least.
        val to = (wholeLinesEnd(geometry.lines(), edge) - own).coerceAtLeast(from)
        clipRect(top = from, bottom = to) { this@drawWithContent.drawContent() }
    }
}

@Composable
internal fun FocusedPassages(
    state: TextReaderState.Ready,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onScrollExposure: (Float) -> Unit,
    onAttachNote: (String) -> Unit,
    onLookupSelection: (String) -> Unit,
    modifier: Modifier = Modifier,
    onSelectionRangeChanged: (ExactTextSelection?) -> Unit = {},
    onAttachNoteSelection: ((ExactTextSelection) -> Unit)? = null,
    onExposedWordRanges: (List<WordRange>) -> Unit = {},
    highlights: List<HighlightEntity> = emptyList(),
    animatedHighlightIds: Set<String> = emptySet(),
    inkAnimationToken: Long = 0L,
    clearSelectionToken: Long = 0L,
    selectAllToken: Long = 0L,
    keepSelection: Boolean = false,
    onSelectionSettled: (Boolean) -> Unit = {},
    onSelectionTextChanged: (String?) -> Unit = {},
    onSelectionBoundsChanged: (Rect?) -> Unit = {},
    onLookupSelectionDetailed: ((text: String, exactSelection: ExactTextSelection?, boundsInRoot: Rect?) -> Unit)? = null,
    onHighlightTap: ((String) -> Unit)? = null,
    chosenMark: HighlightEntity? = null,
    onLeaveMark: () -> Unit = {},
    startWith: ExactTextSelection? = null,
    /** How far the page is moved up for an open panel, in pixels. */
    lift: () -> Int = { 0 },
    bookSearchQuery: String? = null,
    pictures: PagePictures = rememberPagePictures(state),
    onZoomPicture: () -> Unit = {},
    /** Each new text size while two fingers change it, and the end of that. */
    onPinch: (Int) -> Unit = {},
    onPinchEnd: () -> Unit = {},
    /** The height without words at the top of the page, in pixels. */
    onRoomAbove: (Int) -> Unit = {},
) {
    val latestHighlights by rememberUpdatedState(highlights)
    val latestParagraphs by rememberUpdatedState(state.current.paragraphs)
    val previousLabel = stringResource(R.string.reader_previous_passage)
    val nextLabel = stringResource(R.string.reader_next_passage)
    val inkProgressProvider = rememberHighlightInkProgress(inkAnimationToken)
    var hasSelection by remember { mutableStateOf(false) }
    val previousWords = remember(state.previous) { intArrayOf(0) }
    var viewportCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var viewportTop by remember { mutableFloatStateOf(0f) }
    val panelTop = LocalPanelTop.current
    val geometry = remember(state.chapterIndex, state.current.startWord, state.current) { PassageGeometry() }
    val canGoBack = state.canGoBack
    val canGoForward = state.canGoForward
    val lowWindow = LocalConfiguration.current.screenHeightDp < LOW_WINDOW
    var pictureBounds by remember { mutableStateOf(Rect.Zero) }
    val latestPicture by rememberUpdatedState(state.current.picture)
    // Only a picture that is on the screen can be opened.
    val canZoom = { latestPicture?.let { pictures.drawn[it]?.image } != null }
    val latestOnZoom by rememberUpdatedState(onZoomPicture)
    val passageActions = buildList {
        if (canGoBack) add(CustomAccessibilityAction(previousLabel) { onPrevious(); true })
        if (canGoForward) add(CustomAccessibilityAction(nextLabel) { onNext(); true })
    }
    val background = MaterialTheme.colorScheme.background
    val look = pageLook(state.settings)
    val neighborLook = look.neighbor(state.settings.theme.tokens().neighbor)
    fun boundsOf(mark: HighlightEntity) = geometry.boundsOf(latestParagraphs, ExactTextSelection("", mark.toTextSourceRange()))
    val selectionActions = PassageSelectionActions(
        onTextChanged = { hasSelection = it != null; onSelectionTextChanged(it) },
        onRangeChanged = onSelectionRangeChanged,
        onBoundsChanged = { words -> onSelectionBoundsChanged(words ?: chosenMark?.let(::boundsOf)) },
        onSettled = onSelectionSettled,
        onAttachNote = { text, exact ->
            exact?.let { onAttachNoteSelection?.invoke(it) }
            onAttachNote(text)
        },
        onLookup = { text, exact, bounds ->
            if (onLookupSelectionDetailed != null) onLookupSelectionDetailed(text, exact, bounds) else onLookupSelection(text)
        },
    )

    SubcomposeLayout(
        modifier = modifier
            .onGloballyPositioned { viewportCoords = it; viewportTop = it.positionInRoot().y }
            .semantics { customActions = passageActions }
            .passageTaps(
                edgeOnLeft = state.settings.leftHanded,
                canGoBack = canGoBack,
                canGoForward = canGoForward,
                hasSelection = { hasSelection },
                openMark = { chosenMark?.id },
                onLeaveMark = onLeaveMark,
                highlightAt = { position ->
                    val tapInRoot = viewportCoords?.takeIf { it.isAttached }?.localToRoot(position)
                    if (onHighlightTap == null || tapInRoot == null || latestHighlights.isEmpty()) null
                    else ReaderHighlightGeometry.findTappedHighlightId(
                        tapInRoot = tapInRoot,
                        paragraphs = latestParagraphs,
                        highlights = latestHighlights,
                        layouts = geometry.layouts,
                        coords = geometry.coords,
                    )
                },
                pictureAt = { position ->
                    val tapInRoot = viewportCoords?.takeIf { it.isAttached }?.localToRoot(position)
                    tapInRoot != null && canZoom() && tapInRoot in pictureBounds
                },
                onPicture = { latestOnZoom() },
                onHighlight = { id ->
                    onSelectionBoundsChanged(latestHighlights.firstOrNull { it.id == id }?.let(::boundsOf))
                    onHighlightTap?.invoke(id)
                },
                onPrevious = onPrevious,
                onNext = onNext,
            )
            .pinchOpens(enabled = canZoom, onOpen = { latestOnZoom() })
            .pinchSizes(state.settings.fontSize, { latestPicture == null && !hasSelection && chosenMark == null }, onPinch, onPinchEnd),
    ) { viewport ->
        // The label stands in the space above the passage. A passage that fills the screen leaves it that much room.
        val yourPlace = if (state.showYourPlaceCue && !state.isPreview) {
            subcompose(PassageSlot.YourPlace) { YourPlaceLabel(visible = !hasSelection, gutter = look.gutter) }
                .single().measure(viewport.copy(minHeight = 0))
        } else {
            null
        }
        val placeRoom = yourPlace?.height ?: 0
        fun fitted(picture: BookPicture, gutter: Dp, tallest: Float = viewport.maxHeight * ReaderTokens.Picture.heightShare): IntSize {
            // A picture that could not be measured takes its size from the bitmap, when there is one.
            val read = pictures.drawn[picture]?.image
            val width = if (picture.width > 0) picture.width else read?.width ?: return IntSize.Zero
            val height = if (picture.height > 0) picture.height else read?.height ?: return IntSize.Zero
            return pictureSize(
                width,
                height,
                maxWidth = viewport.maxWidth - 2f * gutter.toPx(),
                maxHeight = tallest,
                density = density,
            )
        }
        fun neighborPicture(slide: TextSlide): (@Composable (Modifier) -> Unit)? {
            val picture = slide.picture ?: return null
            val size = fitted(picture, neighborLook.gutter)
            return { quiet ->
                PictureFrame(pictures.drawn[picture], size, neighborLook.gutter, quiet, alpha = ReaderTokens.Picture.neighborAlpha)
            }
        }
        val focused = subcompose(PassageSlot.Focused) {
            val picture = state.current.picture
            if (picture != null) {
                PictureStep(
                    picture = picture,
                    drawn = pictures.drawn[picture],
                    // In a low window no neighbor has to fit, so it takes the page but for the usual space above and below.
                    size = if (!lowWindow) fitted(picture, look.gutter) else NEIGHBOR_GAP.roundToPx().let { gap ->
                        fitted(picture, look.gutter, (viewport.maxHeight - maxOf(gap, placeRoom) - gap).coerceAtLeast(1).toFloat())
                    },
                    gutter = look.gutter,
                    actions = passageActions,
                    onBounds = { pictureBounds = it },
                    onZoom = { latestOnZoom() },
                )
            } else key(state.chapterIndex, state.current.startWord, state.current) {
                val scrollState = rememberScrollState()
                val scrollTop = remember { mutableFloatStateOf(0f) }
                val scrollAnchor = rememberPassageScrollAnchor(
                    state = state,
                    scrollState = scrollState,
                    onScrollExposure = onScrollExposure,
                    onExposedWordRanges = onExposedWordRanges,
                )
                // The window stays where the page stood before it moved.
                val windowTop = { viewportTop + lift() }
                Column(Modifier.fillMaxWidth().wholeLinesAbovePanel(panelTop, windowTop, scrollTop, geometry, scrollState).verticalScroll(scrollState)) {
                    Box(Modifier.fillMaxWidth().onGloballyPositioned(scrollAnchor.onContentRootPositioned)) {
                        PassageSelectionHost(
                            paragraphs = state.current.paragraphs,
                            geometry = geometry,
                            scrollOffset = { scrollState.value },
                            clearToken = clearSelectionToken,
                            actions = selectionActions,
                            allToken = selectAllToken,
                            keep = keepSelection,
                            startWith = startWith,
                        ) {
                            Passage(
                                slide = state.current,
                                look = look,
                                encodeSelectionOffsets = true,
                                bookSearchQuery = bookSearchQuery,
                                highlights = highlights,
                                darkTheme = state.settings.theme.isDark,
                                animatedHighlightIds = animatedHighlightIds,
                                inkProgressProvider = inkProgressProvider,
                                onParagraphLayout = { index, layout ->
                                    geometry.onLayout(index, layout)
                                    scrollAnchor.onParagraphLayout(index, layout)
                                },
                                onParagraphPositioned = { index, coords ->
                                    geometry.onPositioned(index, coords)
                                    scrollAnchor.onParagraphPositioned(index, coords)
                                },
                            )
                        }
                    }
                }
            }
        }.single().measure(viewport.copy(minHeight = 0, maxHeight = (viewport.maxHeight - placeRoom).coerceAtLeast(0)))
        val gap = NEIGHBOR_GAP.roundToPx()
        val space = viewport.maxHeight - focused.height
        val top = maxOf(placeRoom, space / 2)
        val above = top - maxOf(gap, placeRoom)
        val below = space - top - gap
        val previous = state.previous?.takeIf { above > 0 }?.let { slide ->
            // It stands at the top of the page, so all of the lift takes it out of the window.
            val hidden = { if (panelTop().isInfinite()) 0f else lift().toFloat() }
            subcompose(PassageSlot.Previous) {
                NeighborPassage(slide, neighborLook, background, above = true, hidden = hidden, onWords = { previousWords[0] = it }, picture = neighborPicture(slide))
            }.single().measure(Constraints.fixed(viewport.maxWidth, above))
        }
        // An open panel ends the next passage at its upper edge, with the same fade.
        val covered = panelTop()
        val nextRoom = if (covered.isInfinite()) below else minOf(below, (covered - viewportTop).toInt() - top - focused.height - gap)
        val next = state.next?.takeIf { nextRoom > 0 }?.let { slide ->
            subcompose(PassageSlot.Next) {
                NeighborPassage(slide, neighborLook, background, above = false, picture = neighborPicture(slide))
            }.single().measure(Constraints.fixed(viewport.maxWidth, nextRoom))
        }
        onRoomAbove(if (previous != null && previousWords[0] > 0) (above - previousWords[0]).coerceAtLeast(0) else top - placeRoom)
        layout(viewport.maxWidth, viewport.maxHeight) {
            previous?.placeRelative(0, 0)
            // The label is one line, so a page that moved up shows all of it or none.
            yourPlace?.let { if (panelTop().isInfinite() || lift() <= top - it.height) it.placeRelative(0, top - it.height) }
            focused.placeRelative(0, top)
            next?.placeRelative(0, top + focused.height + gap)
        }
    }
}
