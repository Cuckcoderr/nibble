package dev.readonmob.reader.appearance

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType

internal fun AppTheme.labelRes(): Int = when (this) {
    AppTheme.LIGHT -> R.string.appearance_theme_light
    AppTheme.DARK -> R.string.reader_dark
    AppTheme.CREAM -> R.string.appearance_theme_cream
}

internal fun ReadingFont.labelRes(): Int = when (this) {
    ReadingFont.SYSTEM_SERIF -> R.string.appearance_font_system_serif
    ReadingFont.SYSTEM_SANS -> R.string.appearance_font_system_sans
    ReadingFont.LITERATA -> R.string.appearance_font_literata
    ReadingFont.ATKINSON_HYPERLEGIBLE_NEXT -> R.string.appearance_font_atkinson
}

internal fun ReadingFont.accessibleLabelRes(): Int = when (this) {
    ReadingFont.ATKINSON_HYPERLEGIBLE_NEXT -> R.string.appearance_font_atkinson_full
    else -> labelRes()
}

internal fun ReadingLineHeight.labelRes(): Int = when (this) {
    ReadingLineHeight.COMPACT -> R.string.appearance_line_spacing_compact
    ReadingLineHeight.STANDARD -> R.string.appearance_line_spacing_standard
    ReadingLineHeight.RELAXED -> R.string.appearance_line_spacing_relaxed
}

internal fun ReadingMargin.labelRes(): Int = when (this) {
    ReadingMargin.NARROW -> R.string.appearance_margin_narrow
    ReadingMargin.STANDARD -> R.string.appearance_margin_standard
    ReadingMargin.WIDE -> R.string.appearance_margin_wide
}

@Composable
internal fun AppearanceOptionChip(
    label: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(ReaderTokens.Spacing.controlRadius)
    val bg = if (selected) colors.secondaryContainer else colors.surface
    val fg = if (selected) colors.onSecondaryContainer else colors.onSurface
    val borderColor = if (selected) colors.primary else colors.outlineVariant
    Box(
        modifier = Modifier
            .heightIn(min = ReaderTokens.Spacing.minTouchTarget)
            .clip(shape)
            .background(bg, shape)
            .border(if (selected) 1.5.dp else 1.dp, borderColor, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = ReaderType.ui(
                fontFamily = ReaderType.interfaceFamily,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            ),
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
