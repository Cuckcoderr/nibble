package dev.readonmob.reader

import kotlin.math.abs
import kotlin.math.sign

/** When a finger has gone far enough or fast enough. Every swipe and drag uses these. All sizes are in dp. */
internal object SwipeRules {
    /** Faster than this at the end is a flick, whatever the distance. In dp for each second. */
    const val FLICK = 400f
    private const val SHARE = 0.3f

    /** Whether a drag of [distance] over a page or panel of [size] goes on when the finger leaves with [speed]. */
    fun goesOn(distance: Float, speed: Float, size: Float): Boolean {
        if (distance == 0f || size <= 0f) return false
        if (abs(speed) >= FLICK) return sign(speed) == sign(distance)
        return abs(distance) >= size * SHARE
    }

    /** 1 for the view after this one and -1 for the view before it. In a language read from the right the sides change. */
    fun step(distance: Float, rtl: Boolean): Int = if ((distance < 0) != rtl) 1 else -1
}

/** The view beside [this] one in the order of the enum, or null at the end. */
internal inline fun <reified T : Enum<T>> T.beside(step: Int): T? = enumValues<T>().getOrNull(ordinal + step)
