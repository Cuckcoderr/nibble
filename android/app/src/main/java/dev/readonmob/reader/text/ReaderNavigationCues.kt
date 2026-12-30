package dev.readonmob.reader.text

import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import dev.readonmob.reader.GlassButton
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.YourPlaceTriangle

internal object ReaderNavigationTipPreferences {
    internal const val KEY_NAVIGATION_TIP_DISMISSED = "reader_navigation_tip_dismissed"

    fun isDismissed(preferences: SharedPreferences): Boolean =
        preferences.getBoolean(KEY_NAVIGATION_TIP_DISMISSED, false)

    fun markDismissed(preferences: SharedPreferences) {
        if (!preferences.getBoolean(KEY_NAVIGATION_TIP_DISMISSED, false)) {
            preferences.edit().putBoolean(KEY_NAVIGATION_TIP_DISMISSED, true).apply()
        }
    }
}

/**
 * Says that the reader is back at the saved place. While words are chosen it is not [visible] and keeps its room, so
 * the passage never moves.
 */
@Composable
internal fun YourPlaceLabel(visible: Boolean, gutter: Dp) {
    Row(
        modifier = Modifier
            .then(if (visible) Modifier else Modifier.alpha(0f).clearAndSetSemantics {})
            .padding(start = gutter, end = gutter, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        YourPlaceTriangle()
        Text(
            text = stringResource(R.string.reader_your_place),
            style = ReaderType.title(fontSize = 15.sp, lineHeight = 20.sp),
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** Stands in place of the bottom bar while the reader looks at another part of the book. Nothing is saved until one is chosen. */
@Composable
internal fun PreviewReturnPanel(
    savedChapter: String,
    leftHanded: Boolean,
    onReturn: () -> Unit,
    onReadFromHere: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = if (leftHanded) AbsoluteRoundedCornerShape(topLeft = 46.dp) else AbsoluteRoundedCornerShape(topRight = 46.dp)
    val back = stringResource(R.string.reader_back_to_place)
    // Move the return button below the text at large font sizes.
    val stacked = LocalDensity.current.fontScale > 1.3f
    val beside = if (stacked) 28.dp else 140.dp
    Box(modifier.fillMaxWidth().background(colors.surfaceContainer, shape)) {
        Column(
            Modifier
                .navigationBarsPadding()
                .absolutePadding(left = if (leftHanded) beside else 28.dp, right = if (leftHanded) 28.dp else beside, top = 20.dp, bottom = if (stacked) 88.dp else 8.dp),
        ) {
            Text(stringResource(R.string.reader_your_place), Modifier.semantics { heading() }, style = ReaderType.title(fontSize = 17.sp, lineHeight = 24.sp))
            Text(savedChapter, color = colors.onSurfaceVariant, style = ReaderType.ui(fontSize = 16.sp, lineHeight = 24.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            WordButton(stringResource(R.string.reader_read_here), onReadFromHere)
        }
        val corner = Modifier.align(if (leftHanded) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight)
        GlassButton(ReaderIcon.BACK, back, onReturn, corner, leftHanded)
    }
}
