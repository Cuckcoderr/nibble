package dev.readonmob.reader

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderHapticsJvmTest {
    @Test
    fun ticksComeAtMostOnceInFortyMilliseconds() {
        val rule = TickRule()
        assertEquals(listOf(true, false, false, true, false, true), listOf(0L, 10L, 39L, 40L, 79L, 80L).map(rule::allows))
    }

    @Test
    fun aFastTurnLeavesOutTicksButNeverAResult() {
        val felt = mutableListOf<HapticFeedbackType>()
        var now = 0L
        val haptics = ReaderHaptics(object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                felt += hapticFeedbackType
            }
        }) { now }
        haptics.tick()
        now = 5
        haptics.slide()
        haptics.done()
        haptics.notPossible()
        assertEquals(listOf(HapticFeedbackType.SegmentTick, HapticFeedbackType.Confirm, HapticFeedbackType.Reject), felt)
    }
}
