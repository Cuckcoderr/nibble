package dev.readonmob.reader

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.text.TextReaderState
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

internal val OpeningBookCoverSaver: Saver<OpeningBookCover?, String> = Saver(
    save = { OpeningBookCoverCodec.encode(it) },
    restore = { OpeningBookCoverCodec.decode(it) },
)

internal fun AppDestination.navTab(): BottomNavTab<AppDestination> = when (this) {
    AppDestination.LIBRARY -> BottomNavTab(this, R.string.nav_library, ReaderIcon.BOOK)
    AppDestination.NOTES -> BottomNavTab(this, R.string.nav_notes, ReaderIcon.NOTE)
    AppDestination.JOURNAL -> BottomNavTab(this, R.string.nav_journal, ReaderIcon.JOURNAL)
    AppDestination.SEARCH -> BottomNavTab(this, R.string.nav_search, ReaderIcon.SEARCH)
    AppDestination.PROFILE -> BottomNavTab(this, R.string.nav_profile, ReaderIcon.PERSON)
}

/**
 * The five tabs. A tap shows the new one at once. A swipe brings the one that [beside] gives in with the finger. The bottom
 * bar stays in place.
 */
@Composable
internal fun <T : Any> AppDestinationTransition(
    targetState: T,
    modifier: Modifier = Modifier,
    beside: (T, Int) -> T? = { _, _ -> null },
    onSwipe: (T) -> Unit = {},
    content: @Composable (destination: T, isActive: Boolean) -> Unit,
) = SwipeViews(targetState, beside, onSwipe, modifier.background(MaterialTheme.colorScheme.background), outermost = true, content = content)

/**
 * Top-level app/reader transition host. A book that is in view on its shelf opens with its cover, see [ClosingCover.openOver].
 * Any other book opens with a 180 ms cover fade on a stable page background.
 *
 * Guarantees:
 * - Never mounts duplicate selectable prose or synthetic pages.
 * - Keeps reader timers paused until the opening fade settles (immediate under reduced motion).
 * - Preserves Back cancellation during slow opens (`Loading`) and mid-180 ms fades.
 * - Survives rotation while opening without replaying the fade when already reading.
 */
@Composable
internal fun BookOpenTransitionHost(
    textState: TextReaderState,
    openingBook: OpeningBookCover?,
    openRequestToken: Int,
    settledOpenToken: Int,
    onOpenSettled: (Int) -> Unit,
    coverFileFor: (String) -> File,
    onCloseReader: () -> Unit,
    onPauseTimer: () -> Unit,
    onResumeTimer: () -> Unit,
    closing: ClosingCover = rememberClosingCover(sideways = true),
    onReplaceBook: ((Uri) -> Unit)? = null,
    closedContent: @Composable () -> Unit,
    readyContent: @Composable (
        state: TextReaderState.Ready,
        onPauseTimer: () -> Unit,
        onResumeTimer: () -> Unit,
    ) -> Unit,
) {
    val overrideScale = LocalReaderMotionScale.current
    val reducedMotion = rememberReducedMotion()
    val latestOnOpenSettled by rememberUpdatedState(onOpenSettled)
    val latestOnCloseReader by rememberUpdatedState(onCloseReader)
    val latestOnPauseTimer by rememberUpdatedState(onPauseTimer)
    val latestOnResumeTimer by rememberUpdatedState(onResumeTimer)

    val hostFlags = remember { BookOpenHostFlags() }
    SideEffect {
        closing.id = (textState as? TextReaderState.Ready)?.bookId ?: closing.id
        closing.onShut = { latestOnCloseReader() }
    }
    var loadingGeneration by remember { mutableIntStateOf(0) }
    var lastObservedLoading by remember { mutableStateOf(false) }

    val isLoading = textState is TextReaderState.Loading
    val showLoading = if (isLoading) {
        var delayed by remember(openRequestToken) { mutableStateOf(false) }
        LaunchedEffect(openRequestToken) {
            delay(500)
            delayed = true
        }
        delayed
    } else {
        false
    }
    if (isLoading && !lastObservedLoading) {
        loadingGeneration += 1
        hostFlags.sawLoadingInProcess = true
    }
    lastObservedLoading = isLoading

    if (textState !is TextReaderState.Closed) {
        hostFlags.wasReaderActive = true
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        when {
            // The book leaves its shelf, and the shelf stays until the cover lies over it.
            textState is TextReaderState.Closed || closing.opening && !closing.covers -> {
                val playReturnFade = remember {
                    // Behind a cover that goes to its shelf, the shelf stands ready.
                    closing.flying == null && BookOpenTransitionRules.shouldPlayReturnFade(
                        wasReaderActive = hostFlags.wasReaderActive,
                        reducedMotion = reducedMotion,
                    )
                }
                val returnAlpha = remember { Animatable(if (playReturnFade) 0f else 1f) }
                LaunchedEffect(playReturnFade, reducedMotion) {
                    hostFlags.wasReaderActive = false
                    hostFlags.sawLoadingInProcess = false
                    if (playReturnFade && !reducedMotion) {
                        returnAlpha.animateTo(
                            targetValue = 1f,
                            animationSpec = ReaderMotion.tweenSpec(
                                baseMs = ReaderMotion.TAB_FADE_MS,
                                easing = ReaderMotion.enterEasing,
                                reducedMotion = false,
                                durationScaleOverride = overrideScale,
                            ),
                        )
                    } else {
                        returnAlpha.snapTo(1f)
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (closing.opening) Modifier.blockInteractionAndSemantics() else Modifier)
                        .graphicsLayer {
                            alpha = if (reducedMotion) 1f else returnAlpha.value
                        },
                ) {
                    CompositionLocalProvider(LocalClosingCover provides closing, content = closedContent)
                }
            }

            textState is TextReaderState.Loading -> {
                if (!closing.opening) BookOpeningCoverScreen(
                    openingBook = openingBook,
                    coverFileFor = coverFileFor,
                    showLoading = showLoading,
                    onClose = { latestOnCloseReader() },
                )
            }

            textState is TextReaderState.Unavailable -> {
                LaunchedEffect(Unit) {
                    closing.stop()
                    hostFlags.sawLoadingInProcess = false
                }
                ReaderUnavailableScreen(onClose = { latestOnCloseReader() }, onReplaceBook = onReplaceBook)
            }

            textState is TextReaderState.Ready -> {
                val fadeKey = openRequestToken to loadingGeneration
                val startWithFade = remember(fadeKey) {
                    !closing.opening && BookOpenTransitionRules.needsOpenFade(
                        openRequestToken = openRequestToken,
                        settledOpenToken = settledOpenToken,
                        sawLoadingInProcess = hostFlags.sawLoadingInProcess,
                        reducedMotion = reducedMotion,
                    )
                }
                val openProgress = remember(fadeKey) {
                    Animatable(if (startWithFade) 0f else 1f)
                }
                var openSettled by remember(fadeKey) { mutableStateOf(!startWithFade) }
                val effectiveSettled = openSettled && !closing.opening || reducedMotion

                val timerGate = remember(fadeKey) {
                    BookOpenTimerGate(
                        onPause = { latestOnPauseTimer() },
                        onResume = { latestOnResumeTimer() },
                        initialSettled = effectiveSettled,
                    )
                }
                DisposableEffect(fadeKey) {
                    onDispose { timerGate.reset() }
                }

                SideEffect {
                    if (!effectiveSettled) {
                        timerGate.onTransitionSettledChanged(settled = false)
                    }
                }

                LaunchedEffect(fadeKey, reducedMotion) {
                    if (reducedMotion || !startWithFade) {
                        openProgress.snapTo(1f)
                        snapshotFlow { closing.opening }.first { !it }
                        openSettled = true
                        hostFlags.sawLoadingInProcess = false
                        if (settledOpenToken < openRequestToken) {
                            latestOnOpenSettled(openRequestToken)
                        }
                        timerGate.onTransitionSettledChanged(settled = true)
                    } else {
                        timerGate.onTransitionSettledChanged(settled = false)
                        openProgress.animateTo(
                            targetValue = 1f,
                            animationSpec = ReaderMotion.tweenSpec(
                                baseMs = ReaderMotion.BOOK_OPEN_FADE_MS,
                                easing = ReaderMotion.enterEasing,
                                reducedMotion = false,
                                durationScaleOverride = overrideScale,
                            ),
                        )
                        openSettled = true
                        hostFlags.sawLoadingInProcess = false
                        if (settledOpenToken < openRequestToken) {
                            latestOnOpenSettled(openRequestToken)
                        }
                        timerGate.onTransitionSettledChanged(settled = true)
                    }
                }

                val readerAlpha = BookOpenTransitionMath.readerContentAlpha(
                    progress = openProgress.value,
                    reducedMotion = effectiveSettled,
                )
                val coverAlpha = BookOpenTransitionMath.coverOverlayAlpha(
                    progress = openProgress.value,
                    reducedMotion = effectiveSettled,
                )

                val readerHiddenModifier = if (!effectiveSettled) {
                    Modifier
                        .clearAndSetSemantics {}
                        .focusProperties { canFocus = false }
                } else {
                    Modifier
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(readerHiddenModifier)
                            .onPlaced { closing.pageStands = true }
                            .graphicsLayer { alpha = readerAlpha },
                    ) {
                        CompositionLocalProvider(LocalClosingCover provides closing) {
                            readyContent(
                                textState,
                                { timerGate.onReaderPauseRequested() },
                                { timerGate.onReaderResumeRequested() },
                            )
                        }
                    }

                    if (!effectiveSettled && startWithFade) {
                        BackHandler(enabled = true, onBack = { latestOnCloseReader() })
                        BookOpeningCoverOverlay(
                            cover = openingBook ?: OpeningBookCover(
                                bookId = textState.bookId,
                                title = textState.bookTitle,
                                author = textState.bookAuthor,
                            ),
                            coverFileFor = coverFileFor,
                            coverAlpha = coverAlpha,
                        )
                    }
                }
            }
        }
        val open = textState as? TextReaderState.Ready
        val cover = if (open != null) OpeningBookCover(open.bookId, open.bookTitle, open.bookAuthor) else openingBook?.takeIf { closing.opening }
        if (cover != null) PrepareBookCover(closing, cover, coverFileFor)
        PageCover(closing)
        BackHandler(enabled = closing.opening) {
            closing.stop()
            latestOnCloseReader()
        }
    }
}

/** On its own, because the look of the book changes with each saved place and the open page must not notice. */
@Composable
private fun PrepareBookCover(closing: ClosingCover, book: OpeningBookCover, coverFileFor: (String) -> File) {
    val look = LocalCoverLooks.current[book.bookId] ?: CoverLook.Unknown
    val density = LocalDensity.current.density
    val width = LocalWindowInfo.current.containerSize.width
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val request = remember(book, look, density, width, dark) {
        // Two thirds of the page is sharp enough for a picture that moves, and costs less than half.
        val cover = (width * 2 / 3).coerceIn(1, MOVING_COVER)
        BookCoverRequest(coverFileFor(book.bookId), book.bookId, book.title, book.author, cover, cover * 3 / 2, look.drawn, dark, density, onShelf = true)
    }
    PrepareCover(closing, request, waitMs = if (closing.opening) 0 else 900)
    // A reader stays here for long. This waits until the opening has ended.
    LaunchedEffect(book.bookId) {
        delay(COVERS_STAY_MS)
        BookCoverCache.giveBackHalf()
    }
}

private const val MOVING_COVER = 800
private const val COVERS_STAY_MS = 2_000L

private class BookOpenHostFlags {
    var wasReaderActive: Boolean = false
    var sawLoadingInProcess: Boolean = false
}

@Composable
private fun BookOpeningCoverScreen(
    openingBook: OpeningBookCover?,
    coverFileFor: (String) -> File,
    showLoading: Boolean,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { BookStatusBackBar(onClose) },
    ) { insets ->
        if (!showLoading) return@Scaffold
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(insets)
                .padding(ReaderTokens.Spacing.pageEdge),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
        ) {
            if (openingBook != null && openingBook.bookId.isNotEmpty()) {
                BookCover(
                    coverFile = coverFileFor(openingBook.bookId),
                    title = openingBook.title,
                    author = openingBook.author,
                    width = 124.dp,
                    decorative = true,
                    editionId = openingBook.bookId,
                )
            }
            CircularProgressIndicator()
            Text(
                text = stringResource(R.string.reader_loading),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BookOpeningCoverOverlay(
    cover: OpeningBookCover,
    coverFileFor: (String) -> File,
    coverAlpha: Float,
) {
    Box(
        modifier = Modifier.blockInteractionAndSemantics(),
        contentAlignment = Alignment.Center,
    ) {
        if (coverAlpha > 0.001f && cover.bookId.isNotEmpty()) {
            BookCover(
                coverFile = coverFileFor(cover.bookId),
                title = cover.title,
                author = cover.author,
                width = 124.dp,
                modifier = Modifier.graphicsLayer { alpha = coverAlpha },
                decorative = true,
                editionId = cover.bookId,
            )
        }
    }
}
