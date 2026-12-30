package dev.readonmob.reader

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

/**
 * The kinds of vibration in the app. A screen asks for a kind and never for an Android effect. Reading stays still: turning a
 * passage and scrolling never vibrate. The phone's own setting for touch vibration decides whether anything is felt.
 */
internal class ReaderHaptics(private val phone: HapticFeedback, private val now: () -> Long = SystemClock::uptimeMillis) {
    private val ticks = TickRule()

    /** A wheel, the fan, the strip of chapters or a dragged row has come to its next choice. */
    fun tick() = tick(HapticFeedbackType.SegmentTick)

    /** A slider or the pinch has come to its next step. */
    fun slide() = tick(HapticFeedbackType.SegmentFrequentTick)

    /** The finger has gone far enough: lifting it now closes, changes the view or leaves the bin open. */
    fun farEnough() = phone.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)

    /** A shelf or a book has left its place and follows the finger. */
    fun pickedUp() = phone.performHapticFeedback(HapticFeedbackType.LongPress)

    /** The change is stored. */
    fun done() = phone.performHapticFeedback(HapticFeedbackType.Confirm)

    /** The change could not be made. */
    fun notPossible() = phone.performHapticFeedback(HapticFeedbackType.Reject)

    /** A star or a switch. */
    fun turned(on: Boolean) = phone.performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)

    private fun tick(type: HapticFeedbackType) {
        if (ticks.allows(now())) phone.performHapticFeedback(type)
    }
}

/** Ticks closer together than [gapMillis] would feel like one long buzz, so the later one is left out. */
internal class TickRule(private val gapMillis: Long = 40) {
    private var last: Long? = null

    fun allows(now: Long): Boolean {
        val before = last
        if (before != null && now - before < gapMillis) return false
        last = now
        return true
    }
}

@Composable
internal fun rememberReaderHaptics(): ReaderHaptics {
    val phone = LocalHapticFeedback.current
    return remember(phone) { ReaderHaptics(phone) }
}

/** Calls [action] when [value] becomes another one while the screen stands. A turned phone starts anew and repeats nothing. */
@Composable
internal fun <T> OnChange(value: T, action: (T) -> Unit) {
    val seen = remember { arrayOf<Any?>(value) }
    LaunchedEffect(value) {
        if (seen[0] != value) {
            seen[0] = value
            action(value)
        }
    }
}

/** One vibration when this part of the screen opens, and none when the phone turns. */
@Composable
internal fun FeelOnce(kind: ReaderHaptics.() -> Unit) {
    val haptics = rememberReaderHaptics()
    var felt by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!felt) haptics.kind()
        felt = true
    }
}
