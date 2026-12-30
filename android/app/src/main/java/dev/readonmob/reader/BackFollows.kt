package dev.readonmob.reader

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlin.coroutines.cancellation.CancellationException

/** How far a panel or the open book moves with Android's Back gesture, in dp. It only shows what Back will do. */
internal const val BACK_PULL = 40f

/** Back for a panel. From Android 14 on, the panel moves down a little with the finger, and a cancelled gesture puts it back. */
@Composable
internal fun PanelBack(drag: PanelDrag, enabled: Boolean = true) = PredictiveBackHandler(enabled) { events ->
    try {
        events.collect { drag.pull(it.progress) }
        drag.back()
    } catch (cancelled: CancellationException) {
        drag.pull(0f)
        throw cancelled
    }
}

/**
 * Back for an open book or journal. The cover turns a little with Android's Back gesture, and the end of it shuts the book like a
 * swipe. The Back button calls [onBack]. So does the gesture on a page without a [cover].
 */
@Composable
internal fun BookBack(cover: ClosingCover?, enabled: Boolean, onBack: () -> Unit) = PredictiveBackHandler(enabled) { events ->
    var followed = false
    try {
        events.collect {
            followed = true
            cover?.pull(it.progress)
        }
        if (followed && cover != null && cover.enabled) cover.shut() else onBack()
    } catch (cancelled: CancellationException) {
        cover?.letGo()
        throw cancelled
    }
}
