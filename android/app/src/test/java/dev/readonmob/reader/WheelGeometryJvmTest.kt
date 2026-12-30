package dev.readonmob.reader

import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WheelGeometryJvmTest {
    @Test
    fun aPointAndItsAngleAgreeForBothHands() {
        for (left in listOf(false, true)) for (angle in listOf(0f, 20f, 45f, 89f)) {
            val (x, y) = WheelGeometry.point(200f, angle, left)
            assertTrue("The wheel opens away from the hand's edge", if (left) x > 0 else x < 0)
            val (radius, back) = WheelGeometry.polar(x, y, left)
            assertEquals(200f, radius, 0.01f)
            assertEquals(angle, back, 0.01f)
        }
    }

    @Test
    fun fourSettingsShareTheQuarterAndTenTurn() {
        val four = WheelGeometry.inner(4)
        assertEquals(22.5f, four.step, 0.001f)
        assertEquals(0f, four.maxTurn, 0.001f)
        assertEquals(listOf(0, 1, 2, 3), listOf(5f, 30f, 50f, 89f).map { four.at(it, 0f) })
        val six = WheelGeometry.inner(6)
        assertEquals("Six settings fit without turning, as drawn", 0f, six.maxTurn, 0.001f)
        val ten = WheelGeometry.inner(10)
        assertEquals(15f, ten.step, 0.001f)
        assertEquals(89.7f, ten.end(9) - ten.maxTurn, 0.5f)
        assertEquals(9, ten.at(88f, ten.maxTurn))
        assertEquals(4, ten.at(1f, ten.maxTurn))
    }

    @Test
    fun aTouchBetweenSlicesStillCountsAndOneOutsideDoesNot() {
        val ring = WheelGeometry.inner(6)
        for (tenth in 0..900) assertEquals((tenth / 10f - 0.5f).coerceAtLeast(0f).div(15f).toInt().coerceAtMost(5), ring.at(tenth / 10f, 0f) ?: 5)
        assertNull(ring.at(-20f, 0f))
        assertNull(ring.at(120f, 0f))
    }

    @Test
    fun theChosenSliceComesIntoViewWithTheSmallestTurn() {
        val ring = WheelGeometry.outer(8)
        assertEquals(17.6f, ring.step, 0.001f)
        for (index in 0..7) for (from in listOf(0f, 20f, ring.maxTurn)) {
            val turn = ring.showing(index, from)
            assertTrue(turn in 0f..ring.maxTurn)
            assertTrue("Slice $index starts in view", ring.start(index) - turn >= -0.01f)
            assertTrue("Slice $index ends in view", ring.end(index) - turn <= 89.01f)
        }
        assertEquals("A slice in view does not move the ring", 5f, ring.showing(2, 5f), 0.001f)
        assertEquals(0f, WheelGeometry.outer(3).showing(2, 0f), 0.001f)
    }

    @Test
    fun aRingLongerThanACircleDrawsOnlyTheSlicesInView() {
        val ring = WheelGeometry.outer(28)
        for (tenth in 0..(ring.maxTurn * 10).toInt()) {
            val turn = tenth / 10f
            val near = ring.near(ring.passed(turn))
            assertTrue("No slice paints over another at $turn", ring.end(near.last) - ring.start(near.first) < 360f)
            for (index in 0 until ring.count) {
                val inView = ring.end(index) > turn && ring.start(index) < turn + 92f
                assertTrue("Slice $index is drawn at $turn", !inView || index in near)
            }
        }
        val short = WheelGeometry.outer(8)
        assertEquals("A short ring is drawn once", 0 until 8, short.near(short.passed(short.maxTurn)))
    }

    @Test
    fun theSliderReachesBothEndsAndEveryStep() {
        val size = 16..36
        assertEquals(16, WheelGeometry.sliderValue(-10f, size, 1))
        assertEquals(36, WheelGeometry.sliderValue(95f, size, 1))
        for (value in size) assertEquals(value, WheelGeometry.sliderValue(WheelGeometry.sliderAngle(value, size), size, 1))
        val words = 20..100
        for (value in words step 5) assertEquals(value, WheelGeometry.sliderValue(WheelGeometry.sliderAngle(value, words), words, 5))
        assertEquals("Size 23 stands where the picture has it", 34.2f, WheelGeometry.sliderAngle(23, size), 0.01f)
    }

    @Test
    fun aNumberBetweenTwoStepsGoesToTheNearerOne() {
        val words = 20..100
        assertEquals(55, WheelGeometry.nearestStep(54f, words, 5))
        assertEquals(50, WheelGeometry.nearestStep(52f, words, 5))
        assertEquals(20, WheelGeometry.nearestStep(3f, words, 5))
        assertEquals(100, WheelGeometry.nearestStep(140f, words, 5))
        assertEquals("The last value stays in reach when it is not on a step", 98, WheelGeometry.nearestStep(98f, 20..98, 5))
        assertEquals(95, WheelGeometry.nearestStep(97f, 20..98, 5))
    }

    @Test
    fun everyAngleOfTheSliderGivesTheSameNumberAsBefore() {
        for ((range, step) in listOf(16..36 to 1, 20..100 to 5, 20..98 to 5)) for (hundredth in -1000..10000) {
            val angle = hundredth / 100f
            val share = ((angle - 9f) / 72f).coerceIn(0f, 1f)
            val before = (range.first + (share * (range.last - range.first) / step).roundToInt() * step).coerceIn(range)
            assertEquals("$angle in $range", before, WheelGeometry.sliderValue(angle, range, step))
        }
    }

    @Test
    fun threeSystemButtonsLiftTheWheel() {
        assertEquals(22f, WheelGeometry.lift(24f), 0f)
        assertEquals(52f, WheelGeometry.lift(48f), 0f)
    }
}
