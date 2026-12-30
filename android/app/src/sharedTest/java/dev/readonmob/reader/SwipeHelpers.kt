package dev.readonmob.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp

/** Remembers what the phone was asked to do in place of its motor. */
internal class FeltVibrations : HapticFeedback {
    val kinds = mutableListOf<HapticFeedbackType>()
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
        kinds += hapticFeedbackType
    }
}

/** Swipes a row to the left, far enough for its bin. */
internal fun SemanticsNodeInteraction.swipeToBin() = performTouchInput {
    down(center)
    repeat(12) { moveBy(Offset(-10.dp.toPx(), 0f), 16) }
    repeat(3) { moveBy(Offset.Zero, 40) }
    up()
}
