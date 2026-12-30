package dev.readonmob.reader

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal enum class ReaderIcon(val pathData: String, val strokeWidth: Float = 1.8f) {
    UP("M5 15L12 8L19 15"),
    DOWN("M5 9L12 16L19 9"),
    GRID("M3 3H10V10H3ZM14 3H21V10H14ZM3 14H10V21H3ZM14 14H21V21H14Z"),
    LIST("M3 5H4M8 5H21M3 12H4M8 12H21M3 19H4M8 19H21"),
    BACK("M20 12H4M11 5L4 12L11 19"),
    PREVIOUS("M14.8 4.6L7.4 12L14.8 19.4", strokeWidth = 1.6f),
    MORE("M4 12h1M11.5 12h1M19 12h1", strokeWidth = 3f),
    BOOKMARK("M6.92 4.15H17.08V19.85L12 15.69L6.92 19.85Z", strokeWidth = 1.6f),
    ADD("M12 4V20M4 12H20"),
    SHELVES("M4 5V11M8 5V11M12 5V11M15 5L18 11M3 14H21M4 20H21"),
    STAR("M12 2L15 8.5L22 9.5L17 14.5L18 21.5L12 18L6 21.5L7 14.5L2 9.5L9 8.5Z"),
    SLIP_STAR("M12 3.5l2.6 5.4 5.9.8-4.3 4.1 1 5.9-5.2-2.8-5.2 2.8 1-5.9L3.5 9.7l5.9-.8z", strokeWidth = 2.2f),
    FILTER("M3.7 7.4H20.3M6.9 12.5H17.1M10.2 17.5H13.8", strokeWidth = 1.57f),
    CLOSE("M5 5L19 19M19 5L5 19"),
    CROSS("M5.54 5.54L18.46 18.46M18.46 5.54L5.54 18.46", strokeWidth = 1.6f),
    BIN("M5 7H19M10 7V4.5H14V7M7 7L7.8 19.5H16.2L17 7", strokeWidth = 1.6f),
    SEARCH("M4 10.5A6.5 6.5 0 1 0 17 10.5A6.5 6.5 0 1 0 4 10.5M15.5 15.5L20.5 20.5"),
    CHECK("M4 12L10 18L20 6"),
    SAVE("M12 3V15M7.5 10.5L12 15L16.5 10.5M5 14V18A2 2 0 0 0 7 20H17A2 2 0 0 0 19 18V14"),
    STAR_OUTLINE("M12 3.5L14.6 8.9L20.5 9.7L16.2 13.8L17.2 19.7L12 16.9L6.8 19.7L7.8 13.8L3.5 9.7L9.4 8.9Z"),
    NOTE("M6 3H18A3 3 0 0 1 21 6V15L15 21H6A3 3 0 0 1 3 18V6A3 3 0 0 1 6 3ZM15 21V18A3 3 0 0 1 18 15H21"),
    BOOK("M12 6.5C10 5 7 4.5 3 4.5V18.5C7 18.5 10 19 12 20.5C14 19 17 18.5 21 18.5V4.5C17 4.5 14 5 12 6.5ZM12 6.5V20.5"),
    QUOTE("M9.5 6.5C6.5 6.8 5 8.5 5 12V17H10V12H5M18.5 6.5C15.5 6.8 14 8.5 14 12V17H19V12H14"),
    PENCIL("M4 20L5 15.5L15.5 5L19 8.5L8.5 19ZM13.5 7L17 10.5"),
    JOURNAL("M7 3H18A1.5 1.5 0 0 1 19.5 4.5V19.5A1.5 1.5 0 0 1 18 21H7A2.5 2.5 0 0 1 4.5 18.5V5.5A2.5 2.5 0 0 1 7 3ZM8.5 3V21M12 8H16"),
    SHARE("M12 15V4M7.8 8L12 3.8L16.2 8M5 12.5V18.5A2 2 0 0 0 7 20.5H17A2 2 0 0 0 19 18.5V12.5"),
    PERSON("M8 7.5A4 4 0 1 0 16 7.5A4 4 0 1 0 8 7.5M4.5 20.5C5 16.5 8 14.5 12 14.5S19 16.5 19.5 20.5"),
    COPY("M11 8H18A3 3 0 0 1 21 11V18A3 3 0 0 1 18 21H11A3 3 0 0 1 8 18V11A3 3 0 0 1 11 8ZM4.5 16A1.5 1.5 0 0 1 3 14.5V6A3 3 0 0 1 6 3H14.5A1.5 1.5 0 0 1 16 4.5"),
}

@Composable
internal fun ReaderIconMark(
    icon: ReaderIcon,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    filled: Boolean = false,
    size: Dp = 20.dp,
    contentDescription: String? = null,
) {
    val path = remember(icon) { PathParser().parsePathString(icon.pathData).toPath() }
    val fillSpec = rememberMotionSpec<Float>(
        baseMs = ReaderMotion.ICON_FILL_MS,
        easing = if (filled) ReaderMotion.enterEasing else ReaderMotion.exitEasing,
    )
    val fillAlpha by animateFloatAsState(
        targetValue = if (filled) 1f else 0f,
        animationSpec = fillSpec,
        label = "ReaderIconFill",
    )
    val semanticsModifier = if (contentDescription != null) {
        modifier.semantics { this.contentDescription = contentDescription }
    } else {
        modifier
    }
    Canvas(semanticsModifier.size(size)) {
        withTransform({ scale(this.size.width / 24f, this.size.height / 24f, Offset.Zero) }) {
            if (fillAlpha > 0.001f) {
                drawPath(path, color.copy(alpha = color.alpha * fillAlpha))
            }
            drawPath(
                path = path,
                color = color,
                style = Stroke(icon.strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

@Composable
internal fun YourPlaceTriangle() {
    val color = MaterialTheme.colorScheme.primary
    val path = remember { PathParser().parsePathString("M0 0L10 8L0 16Z").toPath() }
    Canvas(Modifier.size(12.dp, 16.dp)) {
        withTransform({ scale(size.width / 12f, size.height / 16f, Offset.Zero) }) {
            drawPath(path, color)
        }
    }
}
