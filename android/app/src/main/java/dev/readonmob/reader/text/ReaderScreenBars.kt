package dev.readonmob.reader.text

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Allow room for the marker, its underline and a scaled label in either toolbar. */
@Composable
internal fun readerToolbarHeight(): Dp = with(LocalDensity.current) {
    maxOf(68.dp, 48.dp + 14.sp.toDp())
}
