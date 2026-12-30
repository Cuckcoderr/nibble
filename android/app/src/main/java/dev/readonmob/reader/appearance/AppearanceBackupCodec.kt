package dev.readonmob.reader.appearance

import dev.readonmob.reader.text.TextAlignment

internal object AppearanceKeys {
    const val DARK = "dark"
    const val THEME = "theme"
    const val FONT = "reading_font"
    const val FONT_SIZE = "font_size"
    const val LINE_HEIGHT = "line_height"
    const val MARGIN = "reading_margin"
    const val WORD_LIMIT = "word_limit"
    const val ALIGNMENT = "alignment"
    const val LEFT_HANDED = "left_handed"

    val ALL: Set<String> = setOf(
        DARK,
        THEME,
        FONT,
        FONT_SIZE,
        LINE_HEIGHT,
        MARGIN,
        WORD_LIMIT,
        ALIGNMENT,
        LEFT_HANDED,
    )
}

/**
 * Pure Kotlin export/import/migration codec for appearance settings.
 * Designed for direct wiring into local backup export/restore while keeping legacy v1 `dark` compatibility.
 */
internal object AppearanceBackupCodec {
    fun toMap(style: AppearanceStyle): Map<String, Any> {
        val clean = style.sanitized()
        return linkedMapOf(
            AppearanceKeys.DARK to clean.dark,
            AppearanceKeys.THEME to clean.effectiveThemeId,
            AppearanceKeys.FONT to clean.effectiveFontId,
            AppearanceKeys.FONT_SIZE to clean.fontSizeSp,
            AppearanceKeys.LINE_HEIGHT to clean.effectiveLineHeightId,
            AppearanceKeys.MARGIN to clean.effectiveMarginId,
            AppearanceKeys.WORD_LIMIT to clean.wordLimit,
            AppearanceKeys.ALIGNMENT to clean.alignment.name,
            AppearanceKeys.LEFT_HANDED to clean.leftHanded,
        )
    }

    fun fromMap(
        raw: Map<String, Any?>,
        fallback: AppearanceStyle = AppearanceStyle(),
    ): AppearanceStyle? {
        if (raw.keys.none { it in AppearanceKeys.ALL }) return null

        val rawDark = raw[AppearanceKeys.DARK] as? Boolean
        val rawTheme = (raw[AppearanceKeys.THEME] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val (theme, preservedThemeId) = when {
            rawTheme != null -> {
                val known = AppTheme.fromId(rawTheme)
                if (known != null) {
                    known to null
                } else {
                    (rawDark?.let(AppTheme::fromLegacyDark) ?: fallback.theme) to rawTheme
                }
            }
            rawDark != null -> AppTheme.fromLegacyDark(rawDark) to null
            else -> fallback.theme to fallback.preservedThemeId
        }

        val rawFont = (raw[AppearanceKeys.FONT] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val (font, preservedFontId) = when {
            rawFont != null -> {
                val known = ReadingFont.fromId(rawFont)
                if (known != null) known to null else ReadingFont.DEFAULT to rawFont
            }
            else -> fallback.font to fallback.preservedFontId
        }

        val rawLineHeight = raw[AppearanceKeys.LINE_HEIGHT]
        val (lineHeight, preservedLineHeightId) = when (rawLineHeight) {
            is String -> {
                val trimmed = rawLineHeight.trim()
                if (trimmed.isEmpty()) {
                    fallback.lineHeight to fallback.preservedLineHeightId
                } else {
                    val known = ReadingLineHeight.fromId(trimmed)
                    if (known != null) known to null else ReadingLineHeight.DEFAULT to trimmed
                }
            }
            is Number -> {
                val known = ReadingLineHeight.fromMultiplier(rawLineHeight.toFloat())
                if (known != null) known to null else ReadingLineHeight.DEFAULT to rawLineHeight.toString()
            }
            else -> fallback.lineHeight to fallback.preservedLineHeightId
        }

        val rawMargin = raw[AppearanceKeys.MARGIN]
        val (margin, preservedMarginId) = when (rawMargin) {
            is String -> {
                val trimmed = rawMargin.trim()
                if (trimmed.isEmpty()) {
                    fallback.margin to fallback.preservedMarginId
                } else {
                    val known = ReadingMargin.fromId(trimmed)
                    if (known != null) known to null else ReadingMargin.DEFAULT to trimmed
                }
            }
            is Number -> {
                val known = ReadingMargin.fromDp(rawMargin.toInt())
                if (known != null) known to null else ReadingMargin.DEFAULT to rawMargin.toInt().toString()
            }
            else -> fallback.margin to fallback.preservedMarginId
        }

        val fontSize = parseInt(raw[AppearanceKeys.FONT_SIZE]) ?: fallback.fontSizeSp
        val wordLimit = parseInt(raw[AppearanceKeys.WORD_LIMIT]) ?: fallback.wordLimit
        val leftHanded = (raw[AppearanceKeys.LEFT_HANDED] as? Boolean) ?: fallback.leftHanded
        val alignment = (raw[AppearanceKeys.ALIGNMENT] as? String)
            ?.trim()
            ?.let { name -> TextAlignment.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } }
            ?: fallback.alignment

        return AppearanceStyle(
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
        ).sanitized()
    }

    private fun parseInt(value: Any?): Int? = when (value) {
        is Int -> value
        is Long -> value.toInt()
        is Double -> value.toInt()
        is Float -> value.toInt()
        else -> null
    }
}
