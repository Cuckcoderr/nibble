package dev.readonmob.reader.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.RoundEndTabs
import dev.readonmob.reader.sectionRow

internal enum class BooksTab { READING, LIBRARY }

/**
 * Stands just above the bottom bar, and has its color [background]. [onAdd] is null when the screen already has its own way to add
 * a book. [onShelves] is null where there are no shelves to show. While [allShelves] stand on the page the plus leaves its place empty,
 * so the shelves button never moves.
 */
@Composable
internal fun BooksHeader(tab: BooksTab, onSelect: (BooksTab) -> Unit, onAdd: (() -> Unit)?, addEnabled: Boolean, background: Color, allShelves: Boolean = false, onShelves: (() -> Unit)? = null) {
    val leftHanded = LocalLeftHanded.current
    val direction = if (leftHanded) LayoutDirection.Rtl else LayoutDirection.Ltr
    val textDirection = LocalLayoutDirection.current
    val tabs = listOf(
        BooksTab.READING to stringResource(R.string.books_tab_reading),
        BooksTab.LIBRARY to stringResource(R.string.library_title),
    )
    CompositionLocalProvider(LocalLayoutDirection provides direction) {
        Row(
            Modifier.fillMaxWidth().background(background).sectionRow().padding(start = 22.dp, end = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BoxWithConstraints(
                Modifier.weight(1f),
                contentAlignment = if (leftHanded) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft,
            ) {
                val density = LocalDensity.current
                val small = density.fontScale >= 1.3f
                val available = maxWidth - 58.dp
                val measurer = rememberTextMeasurer()
                val style = ReaderType.title(19.sp, 28.sp).copy(letterSpacing = (-0.2).sp)
                val needed = if (small) tabs.sumOf { (_, label) ->
                    measurer.measure(label, style = style, softWrap = false).size.width
                } else 0
                val availablePixels = with(density) { available.toPx() }
                val tabDensity = if (small && needed > availablePixels) {
                    Density(density.density, (density.fontScale * availablePixels / needed).coerceAtLeast(1f))
                } else density
                CompositionLocalProvider(LocalLayoutDirection provides textDirection, LocalDensity provides tabDensity) {
                    RoundEndTabs(
                        tabs = tabs,
                        selected = tab,
                        onSelect = onSelect,
                        small = small,
                    )
                }
            }
            if (onShelves != null) ShelvesButton(allShelves, onShelves)
            if (allShelves) {
                Spacer(Modifier.size(48.dp))
            } else if (onAdd != null) {
                ReaderIconButton(
                    icon = ReaderIcon.ADD,
                    contentDescription = stringResource(R.string.books_add),
                    onClick = onAdd,
                    tint = MaterialTheme.colorScheme.onSurface,
                    enabled = addEnabled,
                    iconSize = 24.dp,
                )
            }
        }
    }
}

private val OnShape = RoundedCornerShape(topStart = 6.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 18.dp)

@Composable
private fun ShelvesButton(open: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(contentAlignment = Alignment.Center) {
        if (open) Spacer(Modifier.size(36.dp).background(colors.primary, OnShape))
        ReaderIconButton(
            icon = ReaderIcon.SHELVES,
            contentDescription = stringResource(R.string.all_shelves),
            onClick = onClick,
            tint = if (open) colors.onPrimary else colors.onSurface,
            stateDescription = stringResource(if (open) R.string.book_page_open else R.string.book_page_closed),
            iconSize = 24.dp,
        )
    }
}
