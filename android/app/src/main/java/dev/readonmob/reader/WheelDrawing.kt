package dev.readonmob.reader

import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.SystemFontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/** The colors and letters of a wheel, and its middle. */
internal class WheelPens(
    val mode: ReaderTokens.Mode,
    val leftHanded: Boolean,
    private val lift: Float,
    private val face: (FontFamily) -> Typeface,
) {
    val plain: FontFamily = ReaderType.interfaceFamily

    fun middle(scope: Density, size: Size) = with(scope) { Offset(if (leftHanded) 0f else size.width, size.height - lift.dp.toPx()) }

    fun paint(scope: Density, sizeSp: Int, color: Color, font: FontFamily = plain) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = face(font)
        textSize = with(scope) { sizeSp.sp.toPx() }
        this.color = color.toArgb()
    }
}

@Composable
internal fun rememberWheelPens(leftHanded: Boolean, lift: Float): WheelPens {
    val resolver = LocalFontFamilyResolver.current
    val mode = LocalWheelMode.current
    return remember(mode, leftHanded, lift, resolver) {
        // The phone's own fonts are drawn regular, as in the picture.
        WheelPens(mode, leftHanded, lift) { resolver.resolve(it, if (it is SystemFontFamily) FontWeight.Normal else FontWeight.Medium).value as Typeface }
    }
}

/** The screen's color mode. A screen that shows another mode than the app provides its own. */
internal val LocalWheelMode = staticCompositionLocalOf { ReaderTokens.Light }

internal fun Density.at(pens: WheelPens, size: Size, radius: Float, angle: Float): Offset {
    val (x, y) = WheelGeometry.point(radius, angle, pens.leftHanded)
    return pens.middle(this, size) + Offset(x.dp.toPx(), y.dp.toPx())
}

internal fun Density.ring(pens: WheelPens, size: Size, radius: Float): Rect = Rect(pens.middle(this, size), radius.dp.toPx())

/** An angle of the wheel as a canvas angle, which runs clockwise from the right. */
internal fun WheelPens.canvasAngle(angle: Float) = if (leftHanded) -angle else 180f + angle

internal fun Density.slice(pens: WheelPens, size: Size, from: Float, to: Float, start: Float, end: Float) = Path().apply {
    val sweep = pens.canvasAngle(end) - pens.canvasAngle(start)
    arcTo(ring(pens, size, to), pens.canvasAngle(start), sweep, forceMoveTo = true)
    arcTo(ring(pens, size, from), pens.canvasAngle(end), -sweep, forceMoveTo = false)
    close()
}

/** The settings as slices, each with its name along the middle of the slice. */
internal fun CacheDrawScope.drawInner(pens: WheelPens, ring: WheelRing, names: List<String>, open: Int): DrawResult {
    val slices = names.mapIndexed { i, name ->
        val chosen = i == open
        Triple(
            slice(pens, size, WheelGeometry.INNER_START, WheelGeometry.INNER_END, ring.start(i), ring.end(i)),
            if (chosen) pens.mode.blue else pens.mode.wheel,
            pens.paint(this, 16, if (chosen) pens.mode.onBlue else pens.mode.ink).apply {
                textAlign = if (pens.leftHanded) Paint.Align.LEFT else Paint.Align.RIGHT
            },
        )
    }
    return onDrawBehind {
        slices.forEachIndexed { i, (outline, fill, paint) ->
            drawPath(outline, fill)
            val at = at(pens, size, WheelGeometry.INNER_WORD, ring.middle(i))
            val native = drawContext.canvas.nativeCanvas
            native.save()
            native.rotate(if (pens.leftHanded) -ring.middle(i) else ring.middle(i), at.x, at.y)
            native.drawText(names[i], at.x, at.y - (paint.ascent() + paint.descent()) / 2, paint)
            native.restore()
        }
    }
}

/** A name on its arc. */
private class ArcLine(val text: String, val along: android.graphics.Path)

/** The choices of one setting, with names that follow the arc. */
internal fun CacheDrawScope.drawChoices(pens: WheelPens, ring: WheelRing, choices: WheelOuter.Choices, passed: Int): DrawResult {
    val from = WheelGeometry.OUTER_START
    val to = WheelGeometry.OUTER_END
    class Slice(val shape: Path, val fill: Color, val paint: Paint, val name: ArcLine)
    val near = ring.near(passed)
    val slices = near.map { i ->
        val item = choices.items[i]
        val chosen = item.id == choices.chosenId
        val ink = item.colors?.ink ?: if (chosen) pens.mode.onBlue else pens.mode.ink
        val paint = pens.paint(this, 17, if (item.enabled) ink else ink.copy(alpha = 0.4f), item.font ?: pens.plain).apply { textAlign = Paint.Align.CENTER }
        // The letters stand on this arc, 17 from the slice's inner edge as in the picture.
        val middle = (from + to) / 2 - 6f
        val a = pens.canvasAngle(ring.start(i))
        val b = pens.canvasAngle(ring.end(i))
        val room = ((Math.toRadians(abs(b - a).toDouble()) * middle).toFloat() - 4f).dp.toPx()
        val oval = ring(pens, size, middle)
        val along = android.graphics.Path().apply { addArc(oval.left, oval.top, oval.right, oval.bottom, minOf(a, b), abs(b - a)) }
        val name = ArcLine(TextUtils.ellipsize(item.name, TextPaint(paint), room, TextUtils.TruncateAt.END).toString(), along)
        Slice(slice(pens, size, from, to, ring.start(i), ring.end(i)), item.colors?.fill ?: if (chosen) pens.mode.blue else pens.mode.wheel, paint, name)
    }
    return onDrawBehind {
        slices.forEachIndexed { drawn, slice ->
            val i = near.first + drawn
            val item = choices.items[i]
            drawPath(slice.shape, slice.fill)
            if (item.colors != null) {
                // The page's own color would not show without a line around it.
                drawPath(slice.shape, pens.mode.outline, style = Stroke(1.dp.toPx()))
                if (item.id == choices.chosenId) {
                    val oval = ring(pens, size, to + 7f)
                    drawArc(
                        color = pens.mode.blue,
                        startAngle = pens.canvasAngle(ring.start(i)),
                        sweepAngle = pens.canvasAngle(ring.end(i)) - pens.canvasAngle(ring.start(i)),
                        useCenter = false,
                        topLeft = oval.topLeft,
                        size = oval.size,
                        style = Stroke(5.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }
            drawContext.canvas.nativeCanvas.drawTextOnPath(slice.name.text, slice.name.along, 0f, 0f, slice.paint)
        }
    }
}

/** An arc from the low end to the high end with a thumb on it. */
internal fun DrawScope.drawSlider(pens: WheelPens, slider: WheelOuter.Slider) {
    val angle = WheelGeometry.sliderAngle(slider.value, slider.range)
    val oval = ring(pens, size, WheelGeometry.SLIDER)
    fun arc(to: Float, color: Color) = drawArc(
        color = color,
        startAngle = pens.canvasAngle(WheelGeometry.SLIDER_FROM),
        sweepAngle = pens.canvasAngle(to) - pens.canvasAngle(WheelGeometry.SLIDER_FROM),
        useCenter = false,
        topLeft = oval.topLeft,
        size = oval.size,
        style = Stroke(5.dp.toPx(), cap = StrokeCap.Round),
    )
    arc(WheelGeometry.SLIDER_TO, pens.mode.track)
    arc(angle, pens.mode.blue)
    val at = at(pens, size, WheelGeometry.SLIDER, angle)
    rotate(if (pens.leftHanded) 90f - angle else angle - 90f, at) {
        val outer = CornerRadius(12.dp.toPx())
        val inner = CornerRadius(4.dp.toPx())
        val ahead = Rect(at.x - 14.dp.toPx(), at.y - 20.dp.toPx(), at.x + 14.dp.toPx(), at.y + 20.dp.toPx())
        // The round side faces the high end.
        val thumb = if (pens.leftHanded) RoundRect(ahead, outer, inner, inner, outer) else RoundRect(ahead, inner, outer, outer, inner)
        drawPath(Path().apply { addRoundRect(thumb) }, pens.mode.blue)
    }
    for ((label, sp, end) in listOf(Triple(slider.low, slider.lowSize, 3f), Triple(slider.high, slider.highSize, 87f))) {
        val paint = pens.paint(this, sp, pens.mode.ink).apply { textAlign = Paint.Align.CENTER }
        val point = at(pens, size, WheelGeometry.SLIDER, end)
        drawContext.canvas.nativeCanvas.drawText(label, point.x, point.y - (paint.ascent() + paint.descent()) / 2, paint)
    }
}
