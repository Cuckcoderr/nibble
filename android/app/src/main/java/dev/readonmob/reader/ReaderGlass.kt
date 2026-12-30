package dev.readonmob.reader

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.profile.mode
import kotlin.math.roundToInt

/** What stands behind a glass button, so the button can show it hazed. [base] is the color under it all. */
internal class BehindGlass(val layer: GraphicsLayer, val base: Color) {
    var place: LayoutCoordinates? = null
}

/** The glass of a panel finds the rows of that panel here. */
internal val LocalBehindGlass = staticCompositionLocalOf<BehindGlass?> { null }

/** Null before Android 12, which cannot blur. The glass is only a tint there. */
@Composable
internal fun rememberBehindGlass(base: Color = MaterialTheme.colorScheme.background): BehindGlass? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    val layer = rememberGraphicsLayer()
    return remember(layer, base) { BehindGlass(layer, base) }
}

/** Everything in here shows hazed behind the glass button that has the same [glass]. */
internal fun Modifier.behindGlass(glass: BehindGlass?): Modifier = if (glass == null) this else this
    .onGloballyPositioned { glass.place = it }
    .drawWithContent {
        glass.layer.record { this@drawWithContent.drawContent() }
        drawLayer(glass.layer)
    }

/**
 * The main action of a screen, a round button of hazed glass with one icon. Place it in the bottom corner of the thumb.
 * TalkBack reads [label]. It keeps clear of the phone's own buttons and of the keyboard. With [onBar] it stands on the bottom
 * bar, which already keeps clear.
 */
@Composable
internal fun GlassButton(
    icon: ReaderIcon,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leftHanded: Boolean = false,
    enabled: Boolean = true,
    insets: WindowInsets = WindowInsets.navigationBars,
    onBar: Boolean = false,
    behind: BehindGlass? = LocalBehindGlass.current,
) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val bar = if (onBar) 0f else insets.getBottom(density) / density.density
    val side = if (onBar) 0 else if (leftHanded) insets.getLeft(density, direction) else insets.getRight(density, direction)
    val keyboard = !onBar && WindowInsets.ime.getBottom(density) > 0
    val bottom = if (onBar) GLASS_ON_BAR else glassBottom(bar, keyboard)
    Glass(icon, label, onClick, modifier, leftHanded, enabled, GLASS_SIDE.dp + (side / density.density).dp, bottom.dp, behind)
}

/** The same button in the middle of a wheel, whose rings start [lift] above the edge of the screen. */
@Composable
internal fun WheelGlass(icon: ReaderIcon, label: String, onClick: () -> Unit, lift: Dp, modifier: Modifier = Modifier, leftHanded: Boolean = false) =
    Glass(icon, label, onClick, modifier, leftHanded, enabled = true, GLASS_IN_WHEEL_SIDE.dp, lift + GLASS_IN_WHEEL.dp, behind = null)

@Composable
private fun Glass(
    icon: ReaderIcon,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier,
    leftHanded: Boolean,
    enabled: Boolean,
    side: Dp,
    bottom: Dp,
    behind: BehindGlass?,
) {
    val look = MaterialTheme.colorScheme.mode.glass
    val blue = MaterialTheme.colorScheme.primary
    val touches = remember { MutableInteractionSource() }
    val pressed by touches.collectIsPressedAsState()
    val focused by touches.collectIsFocusedAsState()
    Box(
        modifier
            .absolutePadding(left = if (leftHanded) side else 0.dp, right = if (leftHanded) 0.dp else side, bottom = bottom)
            .size(GLASS_SIZE.dp)
            .drawWithCache {
                val radius = size.minDimension / 2
                val shadow = SHADOW.dp.toPx()
                val middle = Offset(radius, radius + SHADOW_DOWN.dp.toPx())
                val fall = Brush.radialGradient(
                    0f to look.shadow, radius / (radius + shadow) * 0.9f to look.shadow, 1f to Color.Transparent, center = middle, radius = radius + shadow,
                )
                val shape = Path().apply { addOval(androidx.compose.ui.geometry.Rect(Offset.Zero, size)) }
                // Only around the glass. Under it the shadow would make the glass darker.
                onDrawBehind { clipPath(shape, ClipOp.Difference) { drawCircle(fall, radius + shadow, middle) } }
            }
            .clip(CircleShape)
            .clickable(touches, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { text = AnnotatedString(label) },
        contentAlignment = Alignment.Center,
    ) {
        if (behind != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Haze(behind)
        Spacer(
            Modifier.fillMaxSize().drawBehind {
                drawRect(look.tint)
                if (pressed) drawRect(look.ink.copy(alpha = PRESSED))
                val line = 1.dp.toPx()
                val edge = Brush.verticalGradient(0f to look.shine, 0.4f to look.edge)
                drawCircle(edge, (size.minDimension - line) / 2, style = Stroke(line))
                if (focused) drawCircle(blue, size.minDimension / 2 - 1.5.dp.toPx(), style = Stroke(3.dp.toPx()))
            },
        )
        ReaderIconMark(icon, color = if (enabled) look.ink else look.ink.copy(alpha = WAITING), size = 26.dp)
    }
}

/**
 * What stands behind the button, blurred. A list that scrolls does not draw this button again, so it follows each frame that
 * Android draws. That only writes down once more what to blur, and asks for no frame of its own.
 */
@RequiresApi(Build.VERSION_CODES.S)
@Composable
private fun Haze(behind: BehindGlass) {
    val view = LocalView.current
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val haze = rememberGraphicsLayer()
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val room = with(density) { HAZE_ROOM.dp.roundToPx() }
    DisposableEffect(view, haze, behind, density, direction) {
        val blur = with(density) { HAZE.dp.toPx() }
        val color = ColorMatrix().apply { setSaturation(SATURATION) }
        haze.renderEffect = RenderEffect.createColorFilterEffect(
            ColorMatrixColorFilter(color), RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP),
        ).asComposeRenderEffect()
        haze.clip = true
        haze.topLeft = IntOffset(-room, -room)
        val follow = ViewTreeObserver.OnPreDrawListener {
            val own = place[0]
            val page = behind.place
            if (own != null && page != null && own.isAttached && page.isAttached && !behind.layer.isReleased) {
                val at = page.localPositionOf(own, Offset.Zero)
                haze.record(density, direction, IntSize(own.size.width + 2 * room, own.size.height + 2 * room)) {
                    drawRect(behind.base)
                    translate(room - at.x.roundToInt().toFloat(), room - at.y.roundToInt().toFloat()) { drawLayer(behind.layer) }
                }
            }
            true
        }
        val frames = view.viewTreeObserver
        frames.addOnPreDrawListener(follow)
        onDispose { (if (frames.isAlive) frames else view.viewTreeObserver).removeOnPreDrawListener(follow) }
    }
    Spacer(Modifier.fillMaxSize().onGloballyPositioned { place[0] = it }.drawBehind { drawLayer(haze) })
}

/** The strength of the blur, and how much more than the button it takes in so that its edge is right. In dp. */
private const val HAZE = 15f
private const val HAZE_ROOM = 24
private const val SATURATION = 1.35f
private const val SHADOW = 12
private const val SHADOW_DOWN = 3
private const val PRESSED = 0.14f
private const val WAITING = 0.36f
