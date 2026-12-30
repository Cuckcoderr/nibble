package dev.readonmob.reader

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import kotlin.math.roundToInt

/**
 * Shared motion durations, easings, and reduced-motion rules.
 *
 * All transitions respect Android's system animator scale and collapse immediately to their final
 * state when motion scale is zero.
 */
internal object ReaderMotion {
    const val ICON_FILL_MS: Int = 100
    const val TAB_FADE_MS: Int = 120
    const val EXCERPT_EXPAND_MS: Int = 160
    const val BOOK_OPEN_FADE_MS: Int = 180
    const val SHEET_ENTER_MS: Int = 200
    const val SHEET_EXIT_MS: Int = 150

    val enterEasing: Easing = LinearOutSlowInEasing
    val exitEasing: Easing = FastOutLinearInEasing
    val standardEasing: Easing = FastOutSlowInEasing

    fun isReducedMotion(motionScale: Float): Boolean =
        !motionScale.isFinite() || motionScale <= 0f

    fun resolveMotionScale(overrideScale: Float?, systemScale: Float): Float {
        val candidate = overrideScale ?: systemScale
        return if (!candidate.isFinite() || candidate <= 0f) 0f else candidate
    }

    fun scaledDurationMs(baseMs: Int, motionScale: Float): Int {
        if (baseMs <= 0 || isReducedMotion(motionScale)) return 0
        return (baseMs * motionScale).roundToInt().coerceAtLeast(1)
    }

    /**
     * Builds a Compose [FiniteAnimationSpec] that snaps immediately under reduced motion.
     *
     * When [durationScaleOverride] is `null`, [baseMs] is passed unscaled so Compose's host
     * `MotionDurationScale` applies Android's `ANIMATOR_DURATION_SCALE` once without double-scaling.
     */
    fun <T> tweenSpec(
        baseMs: Int,
        easing: Easing = enterEasing,
        reducedMotion: Boolean = false,
        durationScaleOverride: Float? = null,
    ): FiniteAnimationSpec<T> {
        if (baseMs <= 0 || reducedMotion) return snap()
        if (durationScaleOverride != null) {
            val scaled = scaledDurationMs(baseMs, durationScaleOverride)
            return if (scaled == 0) snap() else tween(durationMillis = scaled, easing = easing)
        }
        return tween(durationMillis = baseMs, easing = easing)
    }
}

/**
 * Optional CompositionLocal override for system motion scale (`0f` forces reduced motion).
 * When `null`, [rememberReaderMotionScale] observes Android's `ANIMATOR_DURATION_SCALE`.
 */
internal val LocalReaderMotionScale = staticCompositionLocalOf<Float?> { null }

internal fun readSystemAnimatorDurationScale(context: Context): Float = runCatching {
    Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    )
}.getOrDefault(1f)

/**
 * Android's animation setting, watched once for the whole app. Asking and watching are calls to another process, so one watcher
 * for every icon and row made each new page wait. Used on the main thread only.
 */
internal class SystemMotionScale private constructor(private val app: Context) {
    var scale by mutableFloatStateOf(readSystemAnimatorDurationScale(app))
        private set

    init {
        runCatching {
            app.contentResolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
                false,
                object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) {
                        scale = readSystemAnimatorDurationScale(app)
                    }
                },
            )
        }
    }

    companion object {
        private var current: SystemMotionScale? = null

        fun of(context: Context): SystemMotionScale {
            val app = context.applicationContext ?: context
            return current?.takeIf { it.app === app } ?: SystemMotionScale(app).also { current = it }
        }
    }
}

@Composable
internal fun rememberReaderMotionScale(): Float {
    val override = LocalReaderMotionScale.current
    if (override != null) {
        return ReaderMotion.resolveMotionScale(overrideScale = override, systemScale = 1f)
    }
    val system = SystemMotionScale.of(LocalContext.current)
    return ReaderMotion.resolveMotionScale(overrideScale = null, systemScale = system.scale)
}

@Composable
internal fun rememberReducedMotion(): Boolean =
    ReaderMotion.isReducedMotion(rememberReaderMotionScale())

@Composable
internal fun <T> rememberMotionSpec(
    baseMs: Int,
    easing: Easing = ReaderMotion.enterEasing,
): FiniteAnimationSpec<T> {
    val overrideScale = LocalReaderMotionScale.current
    val reducedMotion = rememberReducedMotion()
    return remember(baseMs, easing, reducedMotion, overrideScale) {
        ReaderMotion.tweenSpec(
            baseMs = baseMs,
            easing = easing,
            reducedMotion = reducedMotion,
            durationScaleOverride = overrideScale,
        )
    }
}
