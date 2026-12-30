package dev.readonmob.reader

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * The weave of the approved bookcloth. The drawing in docs/design/identity/boards/round-9-build.py makes it with the SVG filter
 * feTurbulence, and this is the same calculation for its red channel, so the threads fall in the same places. It takes a few
 * milliseconds for a book beside a search result and belongs on a background thread.
 */
internal object ClothWeave {
    /** Draw the weave at this opacity over the color of the cloth. */
    const val OPACITY = 0.55f

    private const val SEED = 6
    private const val SIZE = 256
    private const val START = 4096f
    private val order = IntArray(2 * SIZE)
    private val slopeX = FloatArray(SIZE)
    private val slopeY = FloatArray(SIZE)

    init {
        var last = SEED
        fun next(): Int {
            last = 16807 * (last % 127773) - 2836 * (last / 127773)
            if (last <= 0) last += Int.MAX_VALUE
            return last
        }
        // The filter makes four channels before it shuffles. Only the first is used.
        for (channel in 0 until 4) for (i in 0 until SIZE) {
            val x = (next() % (2 * SIZE) - SIZE) / SIZE.toFloat()
            val y = (next() % (2 * SIZE) - SIZE) / SIZE.toFloat()
            if (channel == 0) {
                val length = hypot(x, y)
                slopeX[i] = x / length
                slopeY[i] = y / length
            }
        }
        for (i in 0 until SIZE) order[i] = i
        for (i in SIZE - 1 downTo 1) {
            val other = next() % SIZE
            order[i] = order[other].also { order[other] = order[i] }
        }
        for (i in 0 until SIZE) order[SIZE + i] = order[i]
    }

    /** Black threads on nothing. [unit] is a 110th of the width of the cover, in pixels. */
    fun draw(width: Int, height: Int, density: Float, unit: Float): Bitmap {
        val coarse = max(1f, unit / density * 0.7f) * density
        return drawFrequency(width, height, across = 0.95f / coarse, down = 0.5f / coarse)
    }

    /** Black threads on nothing at SVG feTurbulence baseFrequency ([across], [down]) per pixel. */
    fun drawFrequency(width: Int, height: Int, across: Float, down: Float): Bitmap {
        val pixels = IntArray(width * height)
        for (y in 0 until height) for (x in 0 until width) {
            val value = abs(noise(x * across, y * down)) + abs(noise(2 * x * across, 2 * y * down)) / 2
            pixels[y * width + x] = ((0.55f * value.coerceAtMost(1f) - 0.06f).coerceAtLeast(0f) * 255).toInt() shl 24
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun noise(x: Float, y: Float): Float {
        val left = (x + START).toInt()
        val top = (y + START).toInt()
        val dx = x + START - left
        val dy = y + START - top
        val first = order[left and 255]
        val second = order[(left + 1) and 255]
        val above = top and 255
        val below = (top + 1) and 255
        val alongX = dx * dx * (3 - 2 * dx)
        val alongY = dy * dy * (3 - 2 * dy)
        val upper = between(alongX, slope(order[first + above], dx, dy), slope(order[second + above], dx - 1, dy))
        val lower = between(alongX, slope(order[first + below], dx, dy - 1), slope(order[second + below], dx - 1, dy - 1))
        return between(alongY, upper, lower)
    }

    private fun slope(i: Int, dx: Float, dy: Float) = dx * slopeX[i] + dy * slopeY[i]

    private fun between(share: Float, a: Float, b: Float) = a + share * (b - a)
}
