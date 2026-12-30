package dev.readonmob.reader

import android.graphics.LinearGradient
import android.graphics.Shader

/**
 * The soft light that falls over a cover from its top left. It runs towards [across] of the width at the foot. The approved
 * drawings measure it in shares of the width and height, so on a tall cover it leans with the cover's own shape.
 */
internal fun coverLight(width: Float, height: Float, across: Float, colors: IntArray, stops: FloatArray): Shader {
    val dx = across / width
    val dy = 1 / height
    val reach = (across * across + 1) / (dx * dx + dy * dy)
    return LinearGradient(0f, 0f, dx * reach, dy * reach, colors, stops, Shader.TileMode.CLAMP)
}
