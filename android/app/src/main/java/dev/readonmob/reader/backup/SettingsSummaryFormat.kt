package dev.readonmob.reader.backup

import dev.readonmob.reader.R
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.appearance.ReadingFont
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToLong

/** Pure formatting helpers for Settings and Backup summaries. */
internal object SettingsSummaryFormat {
    fun shortFontLabelRes(font: ReadingFont): Int = when (font) {
        ReadingFont.LITERATA -> R.string.settings_font_short_literata
        ReadingFont.ATKINSON_HYPERLEGIBLE_NEXT -> R.string.settings_font_short_atkinson
        ReadingFont.SYSTEM_SERIF -> R.string.settings_font_short_serif
        ReadingFont.SYSTEM_SANS -> R.string.settings_font_short_sans
    }

    fun lowerThemeLabelRes(theme: AppTheme): Int = when (theme) {
        AppTheme.LIGHT -> R.string.settings_theme_lower_light
        AppTheme.DARK -> R.string.settings_theme_lower_dark
        AppTheme.CREAM -> R.string.settings_theme_lower_cream
    }

    fun formatEntryCount(count: Int, locale: Locale = Locale.getDefault()): String =
        NumberFormat.getIntegerInstance(locale).format(count.coerceAtLeast(0))

    /** Formats EPUB byte totals for "Adds 38 MB". Returns null when there are no files. */
    fun formatEpubBytes(bytes: Long, locale: Locale = Locale.getDefault()): String? {
        if (bytes <= 0L) return null
        val mb = bytes / 1_000_000.0
        return when {
            mb >= 10.0 -> "${mb.roundToLong()} MB"
            mb >= 1.0 -> String.format(locale, "%.1f MB", mb)
            else -> "${(bytes / 1_000L).coerceAtLeast(1L)} KB"
        }
    }
}
