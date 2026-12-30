package dev.readonmob.reader.notes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.GlassButton
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderPanelHost
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.RoundEndTabs
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.profile.mode
import dev.readonmob.reader.rememberReducedMotion
import dev.readonmob.reader.text.besideSideBars
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PAGER_MIDDLE = 3000
private const val PAGER_TOTAL = 6000

/**
 * Full-screen quote picture composer matching approved screens 27-quote-cloth, 27-quote-book,
 * and 27-quote-marked. Swipes between the three looks (with tappable/focusable peeking edges and
 * TalkBack custom actions as plain non-gesture alternatives), offers swatches for the active look,
 * Tall/Square/Story shapes, Edit the words, and Share on the glass button.
 */
@Composable
internal fun QuoteCardComposerScreen(
    draft: QuoteCardDraftState,
    onDraftChange: (QuoteCardDraftState) -> Unit,
    onDismiss: () -> Unit,
    onShare: suspend (QuoteCardSpec) -> QuoteShareOutcome,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val leftHanded = LocalLeftHanded.current
    val reducedMotion = rememberReducedMotion()
    val overrideScale = LocalReaderMotionScale.current
    val scope = rememberCoroutineScope()

    val currentSpec = remember(draft) { draft.toSpec() }
    var editingWords by rememberSaveable { mutableStateOf(false) }
    var commitEditor by remember { mutableStateOf<() -> Unit>({}) }
    var previewBitmap by remember { mutableStateOf<RenderedPreviewFrame?>(null) }
    var previewStatus by remember { mutableStateOf(QuoteCardPreviewStatus(isRendering = true)) }
    var isSharing by remember { mutableStateOf(false) }
    var shareOutcome by remember { mutableStateOf<QuoteShareOutcome?>(null) }

    val looks = QuoteCardLook.entries
    val pagerState = rememberPagerState(
        initialPage = PAGER_MIDDLE + draft.look.ordinal,
        pageCount = { PAGER_TOTAL },
    )

    // Sync pager swipe -> draft.look.
    LaunchedEffect(pagerState.settledPage) {
        val settledLook = looks[Math.floorMod(pagerState.settledPage, looks.size)]
        if (settledLook != draft.look) {
            onDraftChange(draft.copy(look = settledLook))
        }
    }

    // Sync external draft.look change -> pager page.
    LaunchedEffect(draft.look) {
        val currentLook = looks[Math.floorMod(pagerState.currentPage, looks.size)]
        if (currentLook != draft.look) {
            val delta = Math.floorMod(draft.look.ordinal - currentLook.ordinal, looks.size)
            val target = if (delta == 2) pagerState.currentPage - 1 else pagerState.currentPage + delta
            pagerState.scrollToPage(target)
        }
    }

    // Regenerate preview only when inputs change; cancel obsolete renders and retain old preview until ready.
    LaunchedEffect(currentSpec) {
        previewStatus = previewStatus.copy(isRendering = true)
        shareOutcome = null
        val renderResult = withContext(Dispatchers.Default) {
            ensureActive()
            QuoteCardRenderer.renderBitmap(currentSpec, context)
        }
        ensureActive()
        when (renderResult) {
            is QuoteCardRenderResult.Rendered -> {
                previewBitmap = RenderedPreviewFrame(
                    spec = currentSpec,
                    image = renderResult.bitmap.asImageBitmap(),
                )
                previewStatus = QuoteCardPreviewStatus(
                    renderedSpec = currentSpec,
                    layoutResult = QuoteCardLayoutResult.Fitted(renderResult.layout),
                    isRendering = false,
                )
            }
            is QuoteCardRenderResult.NotFitted -> {
                previewBitmap = null
                previewStatus = QuoteCardPreviewStatus(
                    renderedSpec = currentSpec,
                    layoutResult = renderResult.layoutResult,
                    isRendering = false,
                )
            }
        }
    }

    BackHandler(enabled = !editingWords, onBack = onDismiss)

    val shareFeedback = if (isSharing) stringResource(R.string.quote_card_rendering_preview) else when (val outcome = shareOutcome) {
        is QuoteShareOutcome.ChooserOpened -> null
        QuoteShareOutcome.NoTargetAvailable -> stringResource(R.string.quote_card_share_unavailable)
        is QuoteShareOutcome.Error -> stringResource(R.string.quote_card_share_error, outcome.detail)
        null -> null
    }
    val canShare = previewStatus.canShare(currentSpec) && !isSharing && !editingWords
    val pictured = previewBitmap?.spec ?: currentSpec
    val picturedLook = pictured.look ?: draft.look
    val source = pictured.bookAuthor?.takeIf { it.isNotBlank() }?.let {
        stringResource(R.string.quote_preview_source, pictured.bookTitle, it)
    } ?: pictured.bookTitle
    val words = pictured.excerpt.trim()
    val spokenWords = if (words.endsWith('.') || words.endsWith('!') || words.endsWith('?') || words.endsWith('…')) words else "$words."
    val previewDescription = stringResource(
        R.string.quote_preview_a11y,
        spokenWords,
        source,
        quoteLookLabel(picturedLook),
        quoteSwatchLabel(picturedLook, pictured.swatchIndex),
    )
    val prevLook = looks[Math.floorMod(draft.look.ordinal - 1, looks.size)]
    val nextLook = looks[Math.floorMod(draft.look.ordinal + 1, looks.size)]
    val prevLookDesc = stringResource(R.string.quote_prev_look, quoteLookLabel(prevLook))
    val nextLookDesc = stringResource(R.string.quote_next_look, quoteLookLabel(nextLook))
    val customLookActions = looks.filter { it != draft.look }.map { target ->
        val actionLabel = stringResource(R.string.quote_choose_look, quoteLookLabel(target))
        CustomAccessibilityAction(actionLabel) {
            onDraftChange(draft.copy(look = target))
            true
        }
    }

    ReaderPanelHost(
        open = editingWords,
        title = stringResource(R.string.quote_edit_words),
        // Back and a tap beside the panel keep the typed words. Only Cancel throws them away.
        onClose = {
            commitEditor()
            editingWords = false
        },
        leftHanded = leftHanded,
        corner = {
            PanelCorner(
                icon = ReaderIcon.CHECK,
                label = stringResource(R.string.quote_card_done),
                onClick = {
                    commitEditor()
                    editingWords = false
                },
            )
        },
        panel = {
            QuoteEditWordsPanelContent(
                draft = draft,
                onApplyExcerpt = { updated -> onDraftChange(draft.withDraftExcerpt(updated)) },
                onToggleBrandCredit = { include -> onDraftChange(draft.copy(includeBrandCredit = include)) },
                onCancel = { editingWords = false },
                onCommitChanged = { commitEditor = it },
            )
        },
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background),
        ) {
            val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            val density = LocalDensity.current
            val largeText = density.fontScale >= 1.5f
            // The card stands in the middle of what is beside phone buttons at a side.
            val bars = WindowInsets.navigationBars
            val direction = LocalLayoutDirection.current
            val screenWidth = maxWidth - with(density) { (bars.getLeft(this, direction) + bars.getRight(this, direction)).toDp() }
            val headerTop = maxOf(47.dp, statusBar)
            val stageHeight = (maxHeight - if (largeText) 420.dp else 364.dp).coerceIn(200.dp, 480.dp)
            val widthScale = (screenWidth.value / 390f).coerceAtMost(1f)
            val heightScale = (stageHeight.value / 480f).coerceAtMost(1f)
            val scale = minOf(widthScale, heightScale)

            val (rawW, rawH) = when (draft.format) {
                QuoteCardFormat.PORTRAIT -> 306f to 382f
                QuoteCardFormat.SQUARE -> 318f to 318f
                QuoteCardFormat.STORY -> 270f to 480f
            }
            val cardW = (rawW * scale).dp
            val cardH = (rawH * scale).dp
            val cardTopOffset = ((stageHeight - cardH) * 0.4f).coerceAtLeast(0.dp)
            val horizontalPad = ((screenWidth - cardW) / 2f).coerceAtLeast(16.dp)

            // Header: Close (x) at left 21 dp, top 58 dp; centered "Share a quote" at top 60 dp.
            // It stands still, so what scrolls never runs under the clock.
            Box(
                modifier = Modifier
                    .besideSideBars()
                    .fillMaxWidth()
                    .padding(top = headerTop)
                    .height(48.dp),
            ) {
                ReaderIconButton(
                    icon = ReaderIcon.CROSS,
                    contentDescription = stringResource(R.string.quote_screen_close),
                    onClick = onDismiss,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 10.dp),
                    tint = colors.onSurface,
                    iconSize = 26.dp,
                )
                Text(
                    text = stringResource(R.string.quote_screen_title),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 60.dp)
                        .semantics { heading() },
                    style = ReaderType.title(fontSize = 16.sp, lineHeight = 22.sp).fullLines(),
                    color = colors.onSurface,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .besideSideBars()
                    .padding(top = headerTop + 48.dp)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(bottom = 110.dp),
            ) {
                Spacer(Modifier.height(9.dp))

                // Preview stage (y = 104..584 dp on 390x844).
                if (previewBitmap != null || previewStatus.isRendering) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(stageHeight),
                    ) {
                        HorizontalPager(
                            state = pagerState,
                            contentPadding = PaddingValues(horizontal = horizontalPad),
                            pageSpacing = 14.dp,
                            modifier = Modifier.fillMaxSize(),
                        ) { page ->
                            val pageLook = looks[Math.floorMod(page, looks.size)]
                            val isActive = page == pagerState.currentPage && pageLook == draft.look
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(top = cardTopOffset),
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                if (isActive) {
                                    QuoteCardActivePreview(
                                        frame = previewBitmap,
                                        cardWidth = cardW,
                                        cardHeight = cardH,
                                        look = pageLook,
                                        swatchIndex = draft.activeSwatchIndex,
                                        isRendering = previewStatus.isRendering,
                                        reducedMotion = reducedMotion,
                                        overrideScale = overrideScale,
                                        contentDescription = previewDescription,
                                        customLookActions = customLookActions,
                                    )
                                } else {
                                    val peekBg = Color(QuoteCardLookPainter.cardPeekBackgroundArgb(pageLook, draft.swatchFor(pageLook)))
                                    val settledOffset = kotlin.math.abs(pagerState.currentPageOffsetFraction)
                                    val isLeftNeighbor = page < pagerState.currentPage
                                    val isRightNeighbor = page > pagerState.currentPage
                                    val leftCoverAlpha = if (isLeftNeighbor) (1f - settledOffset * 3f).coerceIn(0f, 1f) else 0f
                                    val rightAlpha = if (isRightNeighbor) 0.9f + 0.1f * (settledOffset * 3f).coerceIn(0f, 1f) else 1f
                                    val borderAlpha = if (pageLook == QuoteCardLook.MARKED) {
                                        ReaderTokens.QuoteCards.markedCardBorder.alpha * (1f - leftCoverAlpha)
                                    } else {
                                        0f
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(cardW, cardH)
                                            .alpha(rightAlpha)
                                            .background(peekBg)
                                            .then(
                                                if (borderAlpha > 0.005f) {
                                                    Modifier.border(1.dp, ReaderTokens.QuoteCards.markedCardBorder.copy(alpha = borderAlpha))
                                                } else {
                                                    Modifier
                                                },
                                            ),
                                    ) {
                                        if (leftCoverAlpha > 0f) {
                                            Box(
                                                Modifier
                                                    .fillMaxSize()
                                                    .background(colors.mode.unfilled.copy(alpha = leftCoverAlpha)),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Plain tap & focus alternatives to swiping between the three looks (48 dp touch targets on peeking edges).
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .width(48.dp)
                                .fillMaxHeight()
                                .clickable(role = Role.Button) {
                                    scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                                }
                                .semantics { contentDescription = prevLookDesc },
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .width(48.dp)
                                .fillMaxHeight()
                                .clickable(role = Role.Button) {
                                    scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                                }
                                .semantics { contentDescription = nextLookDesc },
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 28.dp, vertical = 24.dp),
                    ) {
                        QuoteCardStatusSection(
                            layoutResult = previewStatus.layoutResult,
                            currentFormat = draft.format,
                            shareFeedback = shareFeedback,
                            onApplyFormat = { onDraftChange(draft.copy(format = it)) },
                            onEditExcerpt = { editingWords = true },
                        )
                    }
                }

                if (previewBitmap != null && shareFeedback != null) {
                    QuoteCardStatusSection(
                        layoutResult = null,
                        currentFormat = draft.format,
                        shareFeedback = shareFeedback,
                        onApplyFormat = { onDraftChange(draft.copy(format = it)) },
                        onEditExcerpt = { editingWords = true },
                        modifier = Modifier.padding(horizontal = 28.dp, vertical = 8.dp),
                    )
                }

                // Swatches row (y = 606 dp visual -> 20 dp below 584 dp stage for 48 dp touch box with 2 dp inset).
                Spacer(Modifier.height(20.dp))
                QuoteSwatchRow(
                    look = draft.look,
                    selectedIndex = draft.activeSwatchIndex,
                    onSelect = { idx -> onDraftChange(draft.withSwatch(idx)) },
                    modifier = Modifier.align(if (leftHanded) AbsoluteAlignment.Right else AbsoluteAlignment.Left),
                )

                // Shape tabs (y = 672 dp visual -> 16 dp below 652 dp swatch touch box).
                Spacer(Modifier.height(16.dp))
                val shapeTabs = listOf(
                    QuoteCardFormat.PORTRAIT to stringResource(R.string.quote_shape_tall),
                    QuoteCardFormat.SQUARE to stringResource(R.string.quote_shape_square),
                    QuoteCardFormat.STORY to stringResource(R.string.quote_shape_story),
                )
                RoundEndTabs(
                    tabs = shapeTabs,
                    selected = draft.format,
                    onSelect = { onDraftChange(draft.copy(format = it)) },
                    modifier = Modifier
                        .align(if (leftHanded) AbsoluteAlignment.Right else AbsoluteAlignment.Left)
                        .padding(horizontal = 22.dp),
                    small = true,
                )

                // "Edit the words" (y = 738 dp -> 22 dp below 716 dp tab touch box).
                Spacer(Modifier.height(if (largeText) 12.dp else 22.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 36.dp),
                ) {
                    WordButton(
                        label = stringResource(R.string.quote_edit_words),
                        onClick = { editingWords = true },
                        modifier = Modifier.align(if (leftHanded) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft),
                        color = colors.onSurface,
                    )
                }
                if (largeText) Spacer(Modifier.height(64.dp))
            }

            GlassButton(
                icon = ReaderIcon.SHARE,
                label = stringResource(R.string.quote_share_button),
                onClick = {
                    if (!canShare || isSharing) return@GlassButton
                    val specToShare = currentSpec
                    scope.launch {
                        isSharing = true
                        shareOutcome = null
                        try {
                            shareOutcome = onShare(specToShare)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } finally {
                            isSharing = false
                        }
                    }
                },
                modifier = Modifier.align(if (leftHanded) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight),
                leftHanded = leftHanded,
                enabled = canShare,
            )
        }
    }
}
