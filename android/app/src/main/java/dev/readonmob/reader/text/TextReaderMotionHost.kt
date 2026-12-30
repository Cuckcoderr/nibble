package dev.readonmob.reader.text

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

private class TimerHostTokenRef {
    var token: Long? = null
}

/**
 * Shows the passage and starts its reading time once it is on the page. The time stops while the app is in the background
 * or something covers the page. A turn shows the new passage at once, without movement.
 */
@Composable
internal fun ReaderPassageMotionHost(
    state: TextReaderState.Ready,
    overlayOpen: Boolean,
    onPauseTimer: () -> Unit,
    onResumeTimer: () -> Unit,
    onPassageSettled: (Long) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnPauseTimer by rememberUpdatedState(onPauseTimer)
    val latestOnResumeTimer by rememberUpdatedState(onResumeTimer)
    val latestOnPassageSettled by rememberUpdatedState(onPassageSettled)

    var lifecyclePaused by remember(lifecycleOwner) {
        mutableStateOf(!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        lifecyclePaused = !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP,
                Lifecycle.Event.ON_DESTROY,
                -> lifecyclePaused = true
                Lifecycle.Event.ON_RESUME -> lifecyclePaused = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val passageKey = remember(
        state.passageId,
        state.bookId,
        state.chapterIndex,
        state.current.startWord,
        state.current.endWordExclusive,
    ) {
        resolvePassageTransitionKey(
            passageId = state.passageId,
            bookId = state.bookId,
            chapterIndex = state.chapterIndex,
            startWord = state.current.startWord,
            endWordExclusive = state.current.endWordExclusive,
        )
    }
    val latestPassageId by rememberUpdatedState(state.passageId)
    val latestTimerHost by rememberUpdatedState(state.timerHost)

    var settledPassageKey by remember(passageKey) { mutableStateOf<Any?>(null) }
    val isForegroundVisible = !lifecyclePaused && !overlayOpen
    val isSettled = settledPassageKey == passageKey
    val isTimerEligible = isForegroundVisible && isSettled

    val hostTokenRef = remember(state.timerHost) { TimerHostTokenRef() }

    DisposableEffect(state.timerHost) {
        val host = state.timerHost
        val token = host?.attachHost()
        hostTokenRef.token = token
        if (host != null && token != null) {
            host.setUiVisible(token, isForegroundVisible)
            if (settledPassageKey == passageKey) {
                host.onPassageSettled(token, latestPassageId)
            }
        }
        onDispose {
            if (host != null && token != null) {
                host.detachHost(token)
            }
            hostTokenRef.token = null
            latestOnPauseTimer()
        }
    }

    DisposableEffect(state.timerHost, isForegroundVisible) {
        val host = state.timerHost
        val token = hostTokenRef.token
        if (host != null && token != null) {
            host.setUiVisible(token, isForegroundVisible)
        }
        onDispose {}
    }

    DisposableEffect(isTimerEligible) {
        if (isTimerEligible) {
            latestOnResumeTimer()
        } else {
            latestOnPauseTimer()
        }
        onDispose {}
    }

    LaunchedEffect(passageKey) {
        settledPassageKey = passageKey
        val host = latestTimerHost
        val token = hostTokenRef.token
        if (host != null && token != null) host.onPassageSettled(token, latestPassageId)
        latestOnPassageSettled(latestPassageId)
    }

    Box(modifier = modifier.clipToBounds()) { content() }
}
