package dev.readonmob.reader.backup

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.cornerReach
import dev.readonmob.reader.swipeAway

/** The list ends above this row, even when a longer message wraps. */
@Composable
internal fun BackupNotice(message: String, error: Boolean = false, dismiss: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val left = LocalLeftHanded.current
    val density = LocalDensity.current
    val bottom = cornerReach(WindowInsets.navigationBars.getBottom(density) / density.density).dp
    val shape = if (left) RoundedCornerShape(28.dp, 4.dp, 4.dp, 28.dp) else RoundedCornerShape(4.dp, 28.dp, 28.dp, 4.dp)
    Row(
        Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, bottom = bottom)
            .then(if (dismiss == null) Modifier else Modifier.swipeAway(dismiss))
            .shadow(6.dp, shape).background(colors.surfaceContainer)
            .heightIn(min = 56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (left && dismiss != null) DismissNotice(dismiss)
        Text(
            message,
            modifier = Modifier.weight(1f).padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = ReaderType.ui(fontSize = 16.sp, lineHeight = 22.sp),
            color = if (error) colors.error else colors.onSurface,
        )
        if (!left && dismiss != null) DismissNotice(dismiss)
    }
}

@Composable
private fun DismissNotice(onClick: () -> Unit) {
    ReaderIconButton(ReaderIcon.CROSS, stringResource(R.string.import_dismiss), onClick)
}
