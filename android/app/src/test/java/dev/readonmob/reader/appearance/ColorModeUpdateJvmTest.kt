package dev.readonmob.reader.appearance

import dev.readonmob.reader.text.TextAlignment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a reader who had four color themes and the old starting style sees after the update. */
class ColorModeUpdateJvmTest {
    @Test
    fun everyStoredColorWordLoadsAsItsNewMode() {
        val expected = mapOf(
            "paper" to AppTheme.LIGHT,
            "dark" to AppTheme.DARK,
            "sepia" to AppTheme.CREAM,
            "midnight" to AppTheme.DARK,
            " Midnight " to AppTheme.DARK,
        )
        for ((stored, mode) in expected) {
            val style = requireNotNull(AppearanceBackupCodec.fromMap(mapOf(AppearanceKeys.THEME to stored)))
            assertEquals(stored, mode, style.theme)
            assertNull("$stored is a known word, so nothing is preserved", style.preservedThemeId)
        }
        assertEquals(AppTheme.DARK, AppearanceBackupCodec.fromMap(mapOf(AppearanceKeys.DARK to true))?.theme)
        assertEquals(AppTheme.LIGHT, AppearanceBackupCodec.fromMap(mapOf(AppearanceKeys.DARK to false))?.theme)

        val unknown = requireNotNull(
            AppearanceBackupCodec.fromMap(mapOf(AppearanceKeys.DARK to true, AppearanceKeys.THEME to "future_olive")),
        )
        assertEquals(AppTheme.DARK, unknown.theme)
        assertEquals("future_olive", unknown.effectiveThemeId)
    }

    @Test
    fun storedWordsStayReadableByVersion130() {
        assertEquals(listOf("paper", "dark", "sepia"), AppTheme.entries.map { it.id })
        assertEquals(listOf(false, true, false), AppTheme.entries.map { it.isDark })
    }

    @Test
    fun midnightKeepsEveryOtherSettingAndIsSavedAsDark() {
        val saved = mapOf(
            AppearanceKeys.DARK to true,
            AppearanceKeys.THEME to "midnight",
            AppearanceKeys.FONT to "atkinson_hyperlegible_next",
            AppearanceKeys.FONT_SIZE to 28,
            AppearanceKeys.LINE_HEIGHT to "relaxed",
            AppearanceKeys.MARGIN to "wide",
            AppearanceKeys.WORD_LIMIT to 75,
            AppearanceKeys.ALIGNMENT to "JUSTIFY",
            AppearanceKeys.LEFT_HANDED to true,
        )
        val style = requireNotNull(AppearanceBackupCodec.fromMap(saved))
        assertEquals(saved + (AppearanceKeys.THEME to "dark"), AppearanceBackupCodec.toMap(style))
        assertEquals(style, AppearanceBackupCodec.fromMap(AppearanceBackupCodec.toMap(style), fallback = style))
    }

    @Test
    fun newReadersStartWithLiterataAtSize23() {
        val start = AppearanceStyle()
        assertEquals(ReadingFont.LITERATA, start.font)
        assertEquals(23, start.fontSizeSp)
        assertEquals(AppTheme.LIGHT, start.theme)
        assertEquals(ReadingLineHeight.STANDARD, start.lineHeight)
        assertEquals(ReadingMargin.STANDARD, start.margin)
        assertEquals(50, start.wordLimit)
        assertEquals(TextAlignment.LEFT, start.alignment)
        assertFalse(start.leftHanded)
        assertEquals(start.copy(theme = AppTheme.DARK), AppearanceStyle(theme = AppTheme.DARK, fontSizeSp = 31).resetReadingStyle())
    }

    @Test
    fun aCurrentReaderWithNothingSavedKeepsTheOldPage() {
        val kept = ReadingStyleUpdate.valuesToKeep(emptyMap())
        val style = requireNotNull(AppearanceBackupCodec.fromMap(kept))
        assertEquals(ReadingFont.SYSTEM_SERIF, style.font)
        assertEquals(20, style.fontSizeSp)
        assertEquals(ReadingLineHeight.STANDARD, style.lineHeight)
        assertEquals(ReadingMargin.STANDARD, style.margin)
        assertEquals(50, style.wordLimit)
        assertEquals(TextAlignment.LEFT, style.alignment)
        assertFalse("The color mode is not a reading setting", AppearanceKeys.THEME in kept)
        assertFalse(AppearanceKeys.DARK in kept)
    }

    @Test
    fun onlyMissingReadingSettingsAreFilled() {
        val saved = mapOf(AppearanceKeys.DARK to true, AppearanceKeys.FONT_SIZE to 26, AppearanceKeys.ALIGNMENT to "RIGHT")
        val kept = ReadingStyleUpdate.valuesToKeep(saved)
        assertFalse(AppearanceKeys.FONT_SIZE in kept)
        assertFalse(AppearanceKeys.ALIGNMENT in kept)
        val style = requireNotNull(AppearanceBackupCodec.fromMap(saved + kept))
        assertEquals(26, style.fontSizeSp)
        assertEquals(ReadingFont.SYSTEM_SERIF, style.font)
        assertEquals(TextAlignment.RIGHT, style.alignment)
        assertEquals(AppTheme.DARK, style.theme)

        val everything = AppearanceBackupCodec.toMap(AppearanceStyle(font = ReadingFont.LITERATA, fontSizeSp = 31))
        assertTrue(ReadingStyleUpdate.valuesToKeep(everything).isEmpty())
    }
}
