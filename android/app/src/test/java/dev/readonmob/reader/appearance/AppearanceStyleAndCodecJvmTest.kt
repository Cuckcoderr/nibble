package dev.readonmob.reader.appearance

import dev.readonmob.reader.text.ReaderSettings
import dev.readonmob.reader.text.TextAlignment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceStyleAndCodecJvmTest {
    @Test
    fun resolvesLegacyDarkToggleAndReaderSettingsRoundTrip() {
        val initial = AppearanceStyle(
            theme = AppTheme.CREAM,
            font = ReadingFont.LITERATA,
            fontSizeSp = 24,
            lineHeight = ReadingLineHeight.RELAXED,
            margin = ReadingMargin.WIDE,
            wordLimit = 60,
            alignment = TextAlignment.JUSTIFY,
            leftHanded = true,
        )
        val asReader = initial.toReaderSettings()
        assertEquals(initial, asReader.toAppearanceStyle())

        // Legacy caller toggling only `dark = true` on a Light/Cream ReaderSettings resolves to DARK.
        val legacyDarkToggle = asReader.copy(dark = true).resolveAppearanceStyle(asReader)
        assertEquals(AppTheme.DARK, legacyDarkToggle.theme)
        assertTrue(legacyDarkToggle.dark)
        assertEquals(ReadingFont.LITERATA, legacyDarkToggle.font)

        // Explicitly choosing Dark sets dark = true.
        val explicitDark = asReader.copy(theme = AppTheme.DARK).resolveAppearanceStyle(asReader)
        assertEquals(AppTheme.DARK, explicitDark.theme)
        assertTrue(explicitDark.dark)

        // Legacy 5-arg ReaderSettings constructor keeps Light/Dark default alignment.
        val legacyCtor = ReaderSettings(fontSize = 22, wordLimit = 40, dark = true, leftHanded = false, alignment = TextAlignment.LEFT)
        assertEquals(AppTheme.DARK, legacyCtor.theme)
        assertTrue(legacyCtor.dark)
    }

    @Test
    fun migratesLegacyDarkAndReadingPreferencesWithoutNewKeys() {
        val migratedDark = AppearanceBackupCodec.fromMap(
            mapOf(
                AppearanceKeys.DARK to true,
                AppearanceKeys.FONT_SIZE to 24,
                AppearanceKeys.WORD_LIMIT to 65,
                AppearanceKeys.LEFT_HANDED to true,
                AppearanceKeys.ALIGNMENT to "JUSTIFY",
            ),
        )
        assertEquals(
            AppearanceStyle(
                theme = AppTheme.DARK,
                font = ReadingFont.LITERATA,
                fontSizeSp = 24,
                lineHeight = ReadingLineHeight.STANDARD,
                margin = ReadingMargin.STANDARD,
                wordLimit = 65,
                alignment = TextAlignment.JUSTIFY,
                leftHanded = true,
            ),
            migratedDark,
        )

        val migratedLight = AppearanceBackupCodec.fromMap(mapOf(AppearanceKeys.DARK to false))
        assertEquals(AppTheme.LIGHT, migratedLight?.theme)
        assertFalse(migratedLight!!.dark)
    }

    @Test
    fun supportsThreeColorModesFontsSpacingsAndMargins() {
        assertFalse(AppTheme.LIGHT.isDark)
        assertTrue(AppTheme.DARK.isDark)
        assertFalse(AppTheme.CREAM.isDark)

        assertEquals(listOf(1.35f, 1.5f, 1.7f), ReadingLineHeight.entries.map { it.multiplier })
        assertEquals(listOf(20, 28, 40), ReadingMargin.entries.map { it.horizontalDp })
        assertEquals("Older settings and backups hold 32 for Normal", ReadingMargin.STANDARD, ReadingMargin.fromDp(32))
        assertEquals(
            listOf("system_serif", "system_sans", "literata", "atkinson_hyperlegible_next"),
            ReadingFont.entries.map { it.id },
        )

        val custom = AppearanceStyle(
            theme = AppTheme.DARK,
            font = ReadingFont.ATKINSON_HYPERLEGIBLE_NEXT,
            fontSizeSp = 28,
            lineHeight = ReadingLineHeight.RELAXED,
            margin = ReadingMargin.WIDE,
            wordLimit = 75,
            alignment = TextAlignment.RIGHT,
            leftHanded = true,
        )
        val exported = AppearanceBackupCodec.toMap(custom)
        assertEquals(true, exported[AppearanceKeys.DARK])
        assertEquals("dark", exported[AppearanceKeys.THEME])
        assertEquals("atkinson_hyperlegible_next", exported[AppearanceKeys.FONT])
        assertEquals("relaxed", exported[AppearanceKeys.LINE_HEIGHT])
        assertEquals("wide", exported[AppearanceKeys.MARGIN])

        val imported = AppearanceBackupCodec.fromMap(exported)
        assertEquals(custom, imported)
    }

    @Test
    fun preservesUnknownOptionIdsWhileRenderingSafeDefaults() {
        val raw = mapOf(
            AppearanceKeys.DARK to true,
            AppearanceKeys.THEME to "future_olive",
            AppearanceKeys.FONT to "future_garamond",
            AppearanceKeys.LINE_HEIGHT to "future_airy",
            AppearanceKeys.MARGIN to "future_bookish",
            AppearanceKeys.FONT_SIZE to 22,
        )
        val imported = requireNotNull(AppearanceBackupCodec.fromMap(raw))
        // Falls back to Dark because legacy dark=true accompanied the unknown theme ID.
        assertEquals(AppTheme.DARK, imported.theme)
        assertEquals(ReadingFont.LITERATA, imported.font)
        assertEquals(ReadingLineHeight.STANDARD, imported.lineHeight)
        assertEquals(ReadingMargin.STANDARD, imported.margin)
        assertEquals("future_olive", imported.preservedThemeId)
        assertEquals("future_garamond", imported.preservedFontId)
        assertEquals("future_airy", imported.preservedLineHeightId)
        assertEquals("future_bookish", imported.preservedMarginId)

        // Re-export retains unknown IDs alongside compatible dark fallback.
        val reExported = AppearanceBackupCodec.toMap(imported)
        assertEquals("future_olive", reExported[AppearanceKeys.THEME])
        assertEquals("future_garamond", reExported[AppearanceKeys.FONT])
        assertEquals("future_airy", reExported[AppearanceKeys.LINE_HEIGHT])
        assertEquals("future_bookish", reExported[AppearanceKeys.MARGIN])
        assertEquals(true, reExported[AppearanceKeys.DARK])

        // Choosing a supported option clears only that preserved ID.
        val chosen = imported.withTheme(AppTheme.CREAM).withFont(ReadingFont.LITERATA)
        assertNull(chosen.preservedThemeId)
        assertNull(chosen.preservedFontId)
        assertEquals("sepia", chosen.effectiveThemeId)
        assertEquals("literata", chosen.effectiveFontId)
        assertEquals("future_airy", chosen.effectiveLineHeightId)
        assertFalse(chosen.dark)
    }

    @Test
    fun resetReadingStyleResetsTypographyAndMarginsWhileKeepingThemeHandednessAndWordLimit() {
        val customized = AppearanceStyle(
            theme = AppTheme.CREAM,
            font = ReadingFont.LITERATA,
            fontSizeSp = 32,
            lineHeight = ReadingLineHeight.COMPACT,
            margin = ReadingMargin.NARROW,
            wordLimit = 80,
            alignment = TextAlignment.JUSTIFY,
            leftHanded = true,
            preservedThemeId = "custom_theme_id",
            preservedFontId = "custom_font_id",
        )

        val reset = customized.resetReadingStyle()
        assertEquals(AppTheme.CREAM, reset.theme)
        assertEquals("custom_theme_id", reset.preservedThemeId)
        assertTrue(reset.leftHanded)
        assertEquals(80, reset.wordLimit)

        assertEquals(ReadingFont.LITERATA, reset.font)
        assertNull(reset.preservedFontId)
        assertEquals(AppearanceStyle.DEFAULT_FONT_SIZE, reset.fontSizeSp)
        assertEquals(ReadingLineHeight.STANDARD, reset.lineHeight)
        assertEquals(ReadingMargin.STANDARD, reset.margin)
        assertEquals(TextAlignment.LEFT, reset.alignment)
    }

    @Test
    fun clampsOutOfRangeValuesIgnoresMalformedFieldsAndDoubleRestoresIdempotently() {
        assertNull(AppearanceBackupCodec.fromMap(emptyMap()))
        assertNull(AppearanceBackupCodec.fromMap(mapOf("unrelated" to "value")))

        val malformed = requireNotNull(
            AppearanceBackupCodec.fromMap(
                mapOf(
                    AppearanceKeys.THEME to "sepia",
                    AppearanceKeys.FONT_SIZE to 999,
                    AppearanceKeys.WORD_LIMIT to 3,
                    AppearanceKeys.ALIGNMENT to "DIAGONAL",
                    AppearanceKeys.LEFT_HANDED to "not-a-boolean",
                ),
            ),
        )
        assertEquals(AppTheme.CREAM, malformed.theme)
        assertEquals(AppearanceStyle.MAX_FONT_SIZE, malformed.fontSizeSp)
        assertEquals(AppearanceStyle.MIN_WORD_LIMIT, malformed.wordLimit)
        assertEquals(TextAlignment.LEFT, malformed.alignment)
        assertFalse(malformed.leftHanded)

        // Export and double-restore produce identical settings.
        val original = AppearanceStyle(
            theme = AppTheme.CREAM,
            font = ReadingFont.LITERATA,
            fontSizeSp = 22,
            lineHeight = ReadingLineHeight.RELAXED,
            margin = ReadingMargin.NARROW,
            wordLimit = 60,
            alignment = TextAlignment.JUSTIFY,
            leftHanded = true,
        )
        val payload = AppearanceBackupCodec.toMap(original)
        val restoredOnce = requireNotNull(AppearanceBackupCodec.fromMap(payload))
        val restoredTwice = requireNotNull(AppearanceBackupCodec.fromMap(payload, fallback = restoredOnce))
        assertEquals(original, restoredOnce)
        assertEquals(restoredOnce, restoredTwice)
    }
}
