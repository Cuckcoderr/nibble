package dev.readonmob.reader

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.TweenSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderMotionJvmTest {
    @Test
    fun standardDurationsMatchReadingExperienceSpec() {
        assertEquals(100, ReaderMotion.ICON_FILL_MS)
        assertEquals(120, ReaderMotion.TAB_FADE_MS)
        assertEquals(160, ReaderMotion.EXCERPT_EXPAND_MS)
        assertEquals(180, ReaderMotion.BOOK_OPEN_FADE_MS)
        assertEquals(200, ReaderMotion.SHEET_ENTER_MS)
        assertEquals(150, ReaderMotion.SHEET_EXIT_MS)
        assertTrue(
            "Exit transitions should be shorter than or equal to entry transitions",
            ReaderMotion.SHEET_EXIT_MS < ReaderMotion.SHEET_ENTER_MS,
        )
    }

    @Test
    fun reducedMotionDetectionHonorsZeroNegativeAndNonFiniteScales() {
        assertTrue(ReaderMotion.isReducedMotion(0f))
        assertTrue(ReaderMotion.isReducedMotion(-1f))
        assertTrue(ReaderMotion.isReducedMotion(Float.NaN))
        assertTrue(ReaderMotion.isReducedMotion(Float.POSITIVE_INFINITY))
        assertTrue(ReaderMotion.isReducedMotion(Float.NEGATIVE_INFINITY))

        assertFalse(ReaderMotion.isReducedMotion(0.25f))
        assertFalse(ReaderMotion.isReducedMotion(0.5f))
        assertFalse(ReaderMotion.isReducedMotion(1f))
        assertFalse(ReaderMotion.isReducedMotion(2f))
    }

    @Test
    fun scaledDurationRespectsSystemScaleAndCollapsesToZeroUnderReducedMotion() {
        assertEquals(120, ReaderMotion.scaledDurationMs(ReaderMotion.TAB_FADE_MS, motionScale = 1f))
        assertEquals(60, ReaderMotion.scaledDurationMs(ReaderMotion.TAB_FADE_MS, motionScale = 0.5f))
        assertEquals(240, ReaderMotion.scaledDurationMs(ReaderMotion.TAB_FADE_MS, motionScale = 2f))
        assertEquals(150, ReaderMotion.scaledDurationMs(ReaderMotion.ICON_FILL_MS, motionScale = 1.5f))

        assertEquals(0, ReaderMotion.scaledDurationMs(ReaderMotion.TAB_FADE_MS, motionScale = 0f))
        assertEquals(0, ReaderMotion.scaledDurationMs(ReaderMotion.TAB_FADE_MS, motionScale = -0.5f))
        assertEquals(0, ReaderMotion.scaledDurationMs(ReaderMotion.TAB_FADE_MS, motionScale = Float.NaN))
        assertEquals(0, ReaderMotion.scaledDurationMs(0, motionScale = 1f))
        assertEquals(0, ReaderMotion.scaledDurationMs(-50, motionScale = 1f))

        // Tiny positive motion scales still produce a non-zero animation duration.
        assertEquals(1, ReaderMotion.scaledDurationMs(ReaderMotion.ICON_FILL_MS, motionScale = 0.001f))
    }

    @Test
    fun resolveMotionScalePrefersExplicitOverrideAndSanitizesSystemScale() {
        assertEquals(1f, ReaderMotion.resolveMotionScale(overrideScale = null, systemScale = 1f), 0.0001f)
        assertEquals(0.5f, ReaderMotion.resolveMotionScale(overrideScale = null, systemScale = 0.5f), 0.0001f)
        assertEquals(0f, ReaderMotion.resolveMotionScale(overrideScale = 0f, systemScale = 1f), 0.0001f)
        assertEquals(2f, ReaderMotion.resolveMotionScale(overrideScale = 2f, systemScale = 0f), 0.0001f)
        assertEquals(0f, ReaderMotion.resolveMotionScale(overrideScale = null, systemScale = -1f), 0.0001f)
        assertEquals(0f, ReaderMotion.resolveMotionScale(overrideScale = null, systemScale = Float.NaN), 0.0001f)
    }

    @Test
    fun tweenSpecSnapsUnderReducedMotionAndAvoidsDoubleScalingSystemMotion() {
        val reduced = ReaderMotion.tweenSpec<Float>(
            baseMs = ReaderMotion.ICON_FILL_MS,
            reducedMotion = true,
        )
        assertTrue("Reduced motion must return SnapSpec", reduced is SnapSpec<Float>)

        val zeroOverride = ReaderMotion.tweenSpec<Float>(
            baseMs = ReaderMotion.ICON_FILL_MS,
            reducedMotion = false,
            durationScaleOverride = 0f,
        )
        assertTrue("Zero scale override must return SnapSpec", zeroOverride is SnapSpec<Float>)

        val zeroDuration = ReaderMotion.tweenSpec<Float>(
            baseMs = 0,
            reducedMotion = false,
        )
        assertTrue("Zero base duration must return SnapSpec", zeroDuration is SnapSpec<Float>)

        // Default system-driven spec uses baseMs so Compose's MotionDurationScale scales it once.
        val systemDriven = ReaderMotion.tweenSpec<Float>(
            baseMs = ReaderMotion.TAB_FADE_MS,
            reducedMotion = false,
            durationScaleOverride = null,
        )
        assertTrue(systemDriven is TweenSpec<Float>)
        assertEquals(ReaderMotion.TAB_FADE_MS, (systemDriven as TweenSpec<Float>).durationMillis)

        // Explicit positive override applies scaled duration directly (useful in tests/overrides).
        val overridden = ReaderMotion.tweenSpec<Float>(
            baseMs = ReaderMotion.TAB_FADE_MS,
            reducedMotion = false,
            durationScaleOverride = 1.5f,
        )
        assertTrue(overridden is TweenSpec<Float>)
        assertEquals(180, (overridden as TweenSpec<Float>).durationMillis)
    }

    @Test
    fun pressShiftedTintRespondsImmediatelyWhenEnabledAndStaysUnchangedWhenDisabledOrIdle() {
        for (dark in listOf(false, true)) {
            val colors = readerColorScheme(dark = dark)
            assertEquals(
                colors.onSurfaceVariant,
                pressShiftedTint(colors.onSurfaceVariant, isPressed = false, enabled = true, colors = colors),
            )
            assertEquals(
                colors.onSurfaceVariant,
                pressShiftedTint(colors.onSurfaceVariant, isPressed = true, enabled = false, colors = colors),
            )
            val pressedNeutral = pressShiftedTint(colors.onSurfaceVariant, isPressed = true, enabled = true, colors = colors)
            assertTrue(
                "Pressing a neutral control must visibly shift tint toward primary",
                pressedNeutral != colors.onSurfaceVariant,
            )
            val pressedPrimary = pressShiftedTint(colors.primary, isPressed = true, enabled = true, colors = colors)
            assertTrue(
                "Pressing an already-primary control must visibly shift tint toward onSurface",
                pressedPrimary != colors.primary,
            )
        }
    }
}
