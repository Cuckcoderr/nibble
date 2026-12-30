package dev.readonmob.reader.notes

import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.data.NotePaperTone
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotePaperPaletteJvmTest {

    private val lightPlain = readerColorScheme(AppTheme.LIGHT).plainPaperFallback()
    private val darkPlain = readerColorScheme(AppTheme.DARK).plainPaperFallback()

    @Test
    fun matchesSpecHexValuesForAllNamedPapersInLightAndDarkModes() {
        fun surface(tone: NotePaperTone, dark: Boolean) = NotePaperPalette.resolveArgb(
            paperTone = tone.id,
            categoryColorArgb = null,
            dark = dark,
            plainFallback = if (dark) darkPlain else lightPlain,
        ).surfaceArgb

        assertEquals(0xFFF8EDB2.toInt(), surface(NotePaperTone.BUTTER, dark = false))
        assertEquals(0xFF40391F.toInt(), surface(NotePaperTone.BUTTER, dark = true))
        assertEquals(0xFFDDEED7.toInt(), surface(NotePaperTone.MINT, dark = false))
        assertEquals(0xFF223C31.toInt(), surface(NotePaperTone.MINT, dark = true))
        assertEquals(0xFFDCECF7.toInt(), surface(NotePaperTone.POWDER, dark = false))
        assertEquals(0xFF213647.toInt(), surface(NotePaperTone.POWDER, dark = true))
        assertEquals(0xFFF7DDDC.toInt(), surface(NotePaperTone.BLUSH, dark = false))
        assertEquals(0xFF452B32.toInt(), surface(NotePaperTone.BLUSH, dark = true))
        assertEquals(0xFFEAE1F7.toInt(), surface(NotePaperTone.LAVENDER, dark = false))
        assertEquals(0xFF372C48.toInt(), surface(NotePaperTone.LAVENDER, dark = true))
    }

    @Test
    fun guaranteesAtLeastFourPointFiveContrastForAllNamedPapersInLightAndDarkThemes() {
        for (dark in listOf(false, true)) {
            val plain = if (dark) darkPlain else lightPlain
            for (tone in NotePaperTone.entries) {
                val resolved = NotePaperPalette.resolveArgb(
                    paperTone = tone.id,
                    categoryColorArgb = null,
                    dark = dark,
                    plainFallback = plain,
                )
                val bodyContrast = NotePaperPalette.contrastRatio(resolved.inkArgb, resolved.surfaceArgb)
                val secondaryContrast = NotePaperPalette.contrastRatio(resolved.secondaryInkArgb, resolved.surfaceArgb)
                val accentContrast = NotePaperPalette.contrastRatio(resolved.accentArgb, resolved.surfaceArgb)
                assertTrue("Body contrast failed for $tone dark=$dark: $bodyContrast", bodyContrast >= 4.5)
                assertTrue("Secondary contrast failed for $tone dark=$dark: $secondaryContrast", secondaryContrast >= 4.5)
                assertTrue("Accent contrast failed for $tone dark=$dark: $accentContrast", accentContrast >= 4.5)
            }
        }
    }

    @Test
    fun derivesReadableCategoryTintsAndDarkFallbacksForAllBuiltInAndExtremeCustomColors() {
        val customColors = ReaderTokens.categoryPaletteArgb + listOf(
            0xFFFFFFFFL, // pure white
            0xFF000000L, // pure black
            0xFFFFFF00L, // neon yellow
            0xFF00FF00L, // neon green
            0xFFFF00FFL, // magenta
        )
        for (dark in listOf(false, true)) {
            val plain = if (dark) darkPlain else lightPlain
            for (argb in customColors) {
                val resolved = NotePaperPalette.resolveArgb(
                    paperTone = NotePaperPalette.USE_CATEGORY_COLOR,
                    categoryColorArgb = argb,
                    dark = dark,
                    plainFallback = plain,
                )
                val bodyContrast = NotePaperPalette.contrastRatio(resolved.inkArgb, resolved.surfaceArgb)
                val secondaryContrast = NotePaperPalette.contrastRatio(resolved.secondaryInkArgb, resolved.surfaceArgb)
                assertTrue("Derived body contrast failed for color=${argb.toString(16)} dark=$dark: $bodyContrast", bodyContrast >= 4.5)
                assertTrue("Derived secondary contrast failed for color=${argb.toString(16)} dark=$dark: $secondaryContrast", secondaryContrast >= 4.5)
            }
        }
    }

    @Test
    fun resolvesLegacyNullPaperToneToCategoryTintWhenCategorizedOrButterDefaultWhenUncategorized() {
        val uncategorized = NotePaperPalette.resolveArgb(
            paperTone = null,
            categoryColorArgb = null,
            dark = false,
            plainFallback = lightPlain,
        )
        assertEquals(0xFFF8EDB2.toInt(), uncategorized.surfaceArgb)

        val categorized = NotePaperPalette.resolveArgb(
            paperTone = null,
            categoryColorArgb = 0xFF3E6B89L,
            dark = false,
            plainFallback = lightPlain,
        )
        val explicitCategory = NotePaperPalette.resolveArgb(
            paperTone = NotePaperPalette.USE_CATEGORY_COLOR,
            categoryColorArgb = 0xFF3E6B89L,
            dark = false,
            plainFallback = lightPlain,
        )
        assertEquals(explicitCategory, categorized)
    }
}
