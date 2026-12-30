package dev.readonmob.reader.appearance

import dev.readonmob.reader.text.ReaderSettings
import dev.readonmob.reader.text.TextAlignment

/** The three color modes. The stored ids keep their old words so backups move between this version and 1.3.0. */
internal enum class AppTheme(val id: String, val isDark: Boolean) {
    LIGHT("paper", isDark = false),
    DARK("dark", isDark = true),
    CREAM("sepia", isDark = false);

    companion object {
        /** Version 1.3.0 had a fourth, near-black theme. Its readers and backups move to [DARK]. */
        private const val RETIRED_MIDNIGHT_ID = "midnight"

        fun fromId(id: String?): AppTheme? =
            when (val normalized = id?.trim()?.lowercase()) {
                null -> null
                RETIRED_MIDNIGHT_ID -> DARK
                else -> entries.firstOrNull { it.id == normalized }
            }

        fun fromLegacyDark(dark: Boolean): AppTheme = if (dark) DARK else LIGHT
    }
}

internal enum class ReadingFont(val id: String) {
    SYSTEM_SERIF("system_serif"),
    SYSTEM_SANS("system_sans"),
    LITERATA("literata"),
    ATKINSON_HYPERLEGIBLE_NEXT("atkinson_hyperlegible_next");

    companion object {
        val DEFAULT: ReadingFont = LITERATA

        fun fromId(id: String?): ReadingFont? =
            id?.trim()?.lowercase()?.let { normalized -> entries.firstOrNull { it.id == normalized } }
    }
}

internal enum class ReadingLineHeight(val id: String, val multiplier: Float) {
    COMPACT("compact", 1.35f),
    STANDARD("standard", 1.5f),
    RELAXED("relaxed", 1.7f);

    companion object {
        val DEFAULT: ReadingLineHeight = STANDARD

        fun fromId(id: String?): ReadingLineHeight? {
            val normalized = id?.trim()?.lowercase() ?: return null
            entries.firstOrNull { it.id == normalized }?.let { return it }
            val numeric = normalized.toFloatOrNull() ?: return null
            return fromMultiplier(numeric)
        }

        fun fromMultiplier(value: Float?): ReadingLineHeight? =
            value?.let { v -> entries.firstOrNull { kotlin.math.abs(it.multiplier - v) < 0.01f } }
    }
}

internal enum class ReadingMargin(val id: String, val horizontalDp: Int) {
    NARROW("narrow", 20),
    STANDARD("standard", 28),
    WIDE("wide", 40);

    companion object {
        val DEFAULT: ReadingMargin = STANDARD

        fun fromId(id: String?): ReadingMargin? {
            val normalized = id?.trim()?.lowercase() ?: return null
            entries.firstOrNull { it.id == normalized }?.let { return it }
            val dp = normalized.removeSuffix("dp").trim().toIntOrNull() ?: return null
            return fromDp(dp)
        }

        /** Settings and backups from before the new look hold 32 for Normal. */
        fun fromDp(dp: Int?): ReadingMargin? =
            if (dp == 32) STANDARD else entries.firstOrNull { it.horizontalDp == dp }
    }
}

internal data class AppearanceStyle(
    val theme: AppTheme = AppTheme.LIGHT,
    val font: ReadingFont = ReadingFont.DEFAULT,
    val fontSizeSp: Int = DEFAULT_FONT_SIZE,
    val lineHeight: ReadingLineHeight = ReadingLineHeight.DEFAULT,
    val margin: ReadingMargin = ReadingMargin.DEFAULT,
    val wordLimit: Int = DEFAULT_WORD_LIMIT,
    val alignment: TextAlignment = TextAlignment.LEFT,
    val leftHanded: Boolean = false,
    val preservedThemeId: String? = null,
    val preservedFontId: String? = null,
    val preservedLineHeightId: String? = null,
    val preservedMarginId: String? = null,
) {
    val dark: Boolean get() = theme.isDark
    val effectiveThemeId: String get() = preservedThemeId ?: theme.id
    val effectiveFontId: String get() = preservedFontId ?: font.id
    val effectiveLineHeightId: String get() = preservedLineHeightId ?: lineHeight.id
    val effectiveMarginId: String get() = preservedMarginId ?: margin.id

    fun withTheme(newTheme: AppTheme): AppearanceStyle =
        copy(theme = newTheme, preservedThemeId = null)

    fun withFont(newFont: ReadingFont): AppearanceStyle =
        copy(font = newFont, preservedFontId = null)

    fun withFontSize(sp: Int): AppearanceStyle =
        copy(fontSizeSp = sp.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE))

    fun withLineHeight(newLineHeight: ReadingLineHeight): AppearanceStyle =
        copy(lineHeight = newLineHeight, preservedLineHeightId = null)

    fun withMargin(newMargin: ReadingMargin): AppearanceStyle =
        copy(margin = newMargin, preservedMarginId = null)

    fun withWordLimit(limit: Int): AppearanceStyle =
        copy(wordLimit = limit.coerceIn(MIN_WORD_LIMIT, MAX_WORD_LIMIT))

    fun withAlignment(newAlignment: TextAlignment): AppearanceStyle =
        copy(alignment = newAlignment)

    fun withLeftHanded(enabled: Boolean): AppearanceStyle =
        copy(leftHanded = enabled)

    /** Resets typography and margins to defaults while retaining theme, handedness, and passage length. */
    fun resetReadingStyle(): AppearanceStyle = copy(
        font = ReadingFont.DEFAULT,
        fontSizeSp = DEFAULT_FONT_SIZE,
        lineHeight = ReadingLineHeight.DEFAULT,
        margin = ReadingMargin.DEFAULT,
        alignment = TextAlignment.LEFT,
        preservedFontId = null,
        preservedLineHeightId = null,
        preservedMarginId = null,
    )

    fun sanitized(): AppearanceStyle = copy(
        fontSizeSp = fontSizeSp.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE),
        wordLimit = wordLimit.coerceIn(MIN_WORD_LIMIT, MAX_WORD_LIMIT),
    )

    companion object {
        const val MIN_FONT_SIZE = 16
        const val MAX_FONT_SIZE = 36
        const val DEFAULT_FONT_SIZE = 23
        const val MIN_WORD_LIMIT = 20
        const val MAX_WORD_LIMIT = 100
        const val DEFAULT_WORD_LIMIT = 50
    }
}

internal fun ReaderSettings.toAppearanceStyle(): AppearanceStyle = AppearanceStyle(
    theme = theme,
    font = font,
    fontSizeSp = fontSize,
    lineHeight = lineHeight,
    margin = margin,
    wordLimit = wordLimit,
    alignment = alignment,
    leftHanded = leftHanded,
    preservedThemeId = preservedThemeId,
    preservedFontId = preservedFontId,
    preservedLineHeightId = preservedLineHeightId,
    preservedMarginId = preservedMarginId,
)

internal fun ReaderSettings.resolveAppearanceStyle(previous: ReaderSettings): AppearanceStyle {
    val resolvedTheme = if (theme == previous.theme && dark != previous.dark) {
        AppTheme.fromLegacyDark(dark)
    } else {
        theme
    }
    return toAppearanceStyle().let { style ->
        if (resolvedTheme != style.theme) style.withTheme(resolvedTheme) else style
    }.sanitized()
}

internal fun AppearanceStyle.toReaderSettings(): ReaderSettings = ReaderSettings(
    fontSize = fontSizeSp,
    wordLimit = wordLimit,
    dark = dark,
    leftHanded = leftHanded,
    alignment = alignment,
    theme = theme,
    font = font,
    lineHeight = lineHeight,
    margin = margin,
    preservedThemeId = preservedThemeId,
    preservedFontId = preservedFontId,
    preservedLineHeightId = preservedLineHeightId,
    preservedMarginId = preservedMarginId,
)
