package dev.readonmob.reader.text

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.GlassButton
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderPanelHost
import dev.readonmob.reader.ReaderType

/** The page with the first tip, which shows once. */
@Composable
internal fun PageTipHost(showTip: Boolean, leftHanded: Boolean, onDismiss: () -> Unit, page: @Composable BoxScope.() -> Unit) = ReaderPanelHost(
    open = showTip,
    title = stringResource(R.string.reader_nav_tip_title),
    onClose = onDismiss,
    panel = { TipPanel(leftHanded) },
    leftHanded = leftHanded,
    corner = { GlassButton(ReaderIcon.CHECK, stringResource(R.string.reader_nav_tip_done), onDismiss, leftHanded = leftHanded) },
    content = page,
)

@Composable
private fun TipPanel(leftHanded: Boolean) {
    Text(
        text = stringResource(R.string.reader_nav_tip_title),
        modifier = Modifier.semantics { heading() },
        style = ReaderType.title(fontSize = 20.sp, lineHeight = 26.sp),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    val style = ReaderType.ui(fontSize = 16.sp, lineHeight = 24.sp)
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Text(stringResource(if (leftHanded) R.string.reader_nav_tip_left else R.string.reader_nav_tip_right), Modifier.padding(top = 10.dp), color, style = style)
    // The corner stands beside this room.
    Text(stringResource(R.string.reader_nav_tip_words), Modifier.padding(top = 10.dp, bottom = 84.dp), color, style = style)
}
