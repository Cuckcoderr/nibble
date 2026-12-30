package dev.readonmob.reader

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The shape of the thumb wheel, in dp and degrees. Its middle is near the bottom corner on the thumb side. An angle runs
 * from 0 along the bottom of the screen to 90 straight up. The left hand gets the mirror image.
 */
internal object WheelGeometry {
    const val INNER_START = 112f
    const val INNER_END = 250f
    const val INNER_WORD = 124f
    const val OUTER_START = 262f
    const val OUTER_END = 308f

    /** The foot of the large word above the wheel's middle. */
    const val VALUE_FOOT = 270f
    const val SLIDER = 284f
    const val SLIDER_FROM = 9f
    const val SLIDER_TO = 81f

    /** A touch counts this far beyond its ring. */
    const val REACH = 8f

    /** The middle's height above the bottom edge. Three system buttons need more room than the gesture bar. */
    fun lift(bottomInset: Float): Float = if (bottomInset > 30f) bottomInset + 4f else 22f

    fun inner(count: Int) = WheelRing(count, if (count >= 6) 15f else 90f / count, first = 0.5f, gap = 0.8f, visible = 90f)

    fun outer(count: Int) = WheelRing(count, if (count <= 4) 88f / count.coerceAtLeast(1) else 17.6f, first = 1f, gap = 1.2f, visible = 89f)

    /** Where a distance and an angle land, measured from the wheel's middle. Up is negative. */
    fun point(radius: Float, angle: Float, leftHanded: Boolean): Pair<Float, Float> {
        val turn = Math.toRadians(angle.toDouble())
        val along = (radius * cos(turn)).toFloat()
        return (if (leftHanded) along else -along) to -(radius * sin(turn)).toFloat()
    }

    /** The distance and angle of a point measured from the wheel's middle. */
    fun polar(x: Float, y: Float, leftHanded: Boolean): Pair<Float, Float> =
        hypot(x, y) to Math.toDegrees(atan2(-y.toDouble(), (if (leftHanded) x else -x).toDouble())).toFloat()

    fun sliderAngle(value: Int, range: IntRange): Float =
        SLIDER_FROM + (SLIDER_TO - SLIDER_FROM) * (value.coerceIn(range) - range.first) / (range.last - range.first)

    fun sliderValue(angle: Float, range: IntRange, step: Int): Int {
        val share = ((angle - SLIDER_FROM) / (SLIDER_TO - SLIDER_FROM)).coerceIn(0f, 1f)
        return onStep(share * (range.last - range.first), range, step)
    }

    fun nearestStep(value: Float, range: IntRange, step: Int): Int = onStep(value - range.first, range, step)

    /** [above] counts from the low end, so an angle gives the same number as a value does. */
    private fun onStep(above: Float, range: IntRange, step: Int): Int = (range.first + (above / step).roundToInt() * step).coerceIn(range)
}

/** Equal slices on a ring. The ring turns when they need more than [visible] degrees. */
internal class WheelRing(val count: Int, val step: Float, private val first: Float, private val gap: Float, private val visible: Float) {
    /** How far the ring turns before its last slice stands fully in view. */
    val maxTurn: Float = (first + count * step - gap - visible).let { if (it < 0.5f) 0f else it }

    fun start(index: Int): Float = first + index * step

    fun end(index: Int): Float = start(index) + step - gap

    fun middle(index: Int): Float = (start(index) + end(index)) / 2

    /** How many slices have passed the low end at this turn. The drawn slices change only when this does. */
    fun passed(turn: Float): Int = if (count * step <= 270f) 0 else ((turn - first) / step).toInt().coerceAtLeast(0)

    /** Changes each time another slice comes to where the last one stood. */
    fun notch(turn: Float): Int = (turn / step).roundToInt()

    /** The slices to draw. A longer ring than a full circle would paint its last slices over its first ones. */
    fun near(passed: Int): IntRange =
        if (count * step <= 270f) 0 until count else (passed - 1).coerceAtLeast(0)..(passed + (visible / step).toInt() + 2).coerceAtMost(count - 1)

    /** The slice at an angle on the screen. The gap after a slice belongs to it, so a touch never falls between two. */
    fun at(angle: Float, turn: Float): Int? {
        if (angle < -2f || angle > 92f) return null
        return ((angle + turn - first) / step).let { if (it < 0f) 0 else it.toInt() }.takeIf { it < count }
    }

    /** The smallest change of [turn] that puts a slice fully in view. */
    fun showing(index: Int, turn: Float): Float {
        val lowest = (first + (index + 1) * step - gap - visible).coerceAtLeast(0f)
        val highest = start(index)
        return (if (lowest > highest) lowest else turn.coerceIn(lowest, highest)).coerceIn(0f, maxTurn)
    }
}
