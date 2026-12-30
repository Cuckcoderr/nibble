package dev.readonmob.reader

import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.notes.NotePaperArgbPalette
import dev.readonmob.reader.notes.NotePaperPalette
import dev.readonmob.reader.notes.QuoteCardPalette
import dev.readonmob.reader.notes.QuoteCardRenderer
import dev.readonmob.reader.notes.QuoteCardTemplate
import dev.readonmob.reader.notes.plainPaperFallback
import org.junit.Assert.assertEquals
import org.junit.Test

/** Notes, quote pictures and journal leather keep the colors of version 1.3.0 until their own part of the new identity. */
class KeptColorsJvmTest {
    @Test
    fun quotePicturesKeepTheirColors() {
        assertEquals(
            QuoteCardPalette(argb(0xFFFAFAF6), argb(0xFF192922), argb(0xFF52635C), argb(0xFF11634E), argb(0xFFCFD8D3)),
            QuoteCardRenderer.paletteFor(QuoteCardTemplate.PAPER),
        )
        assertEquals(
            QuoteCardPalette(argb(0xFF15191C), argb(0xFFE6E5DF), argb(0xFFB5BDC0), argb(0xFFE7C17B), argb(0xFF333C42)),
            QuoteCardRenderer.paletteFor(QuoteCardTemplate.NIGHT),
        )
        assertEquals(
            QuoteCardPalette(argb(0xFFF5ECD9), argb(0xFF392D23), argb(0xFF615143), argb(0xFF85402C), argb(0xFFD5C8B0)),
            QuoteCardRenderer.paletteFor(QuoteCardTemplate.LETTERPRESS),
        )
    }

    @Test
    fun plainNotesKeepTheirColors() {
        assertEquals(
            NotePaperArgbPalette(
                argb(0xFFFAFAF6), argb(0xFFE5ECE4), argb(0xFFCFD8D3), argb(0xFF6C7C75), argb(0xFF192922), argb(0xFF52635C), argb(0xFF11634E),
            ),
            readerColorScheme(AppTheme.LIGHT).plainPaperFallback(),
        )
        assertEquals(
            NotePaperArgbPalette(
                argb(0xFF15191C), argb(0xFF293237), argb(0xFF333C42), argb(0xFF7F8A8F), argb(0xFFE6E5DF), argb(0xFFB5BDC0), argb(0xFFE7C17B),
            ),
            readerColorScheme(AppTheme.DARK).plainPaperFallback(),
        )
        assertEquals(
            NotePaperArgbPalette(
                argb(0xFFF5ECD9), argb(0xFFE5D9BF), argb(0xFFD5C8B0), argb(0xFF7D6B5B), argb(0xFF392D23), argb(0xFF615143), argb(0xFF85402C),
            ),
            readerColorScheme(AppTheme.CREAM).plainPaperFallback(),
        )
    }

    @Test
    fun coloredNotesKeepTheirColors() {
        val plain = readerColorScheme(AppTheme.LIGHT).plainPaperFallback()
        assertEquals(
            NotePaperArgbPalette(
                argb(0xFFF8EDB2), argb(0xFFE6D68B), argb(0xFFD2C17A), argb(0xFFC8B464), argb(0xFF192922), argb(0xFF3F4E47), argb(0xFF11634E),
            ),
            NotePaperPalette.resolveArgb(null, null, dark = false, plainFallback = plain),
        )
        assertEquals(
            NotePaperArgbPalette(
                argb(0xFF40391F), argb(0xFF564D2C), argb(0xFF6B603A), argb(0xFF8C7D4A), argb(0xFFF4F2EC), argb(0xFFD4D7D4), argb(0xFFE7C17B),
            ),
            NotePaperPalette.resolveArgb(null, null, dark = true, plainFallback = plain),
        )
    }

    @Test
    fun categoriesKeepTheirColors() {
        assertEquals(
            listOf(0xFFB85D3B, 0xFF4E7A5B, 0xFF3E6B89, 0xFFC28E2C, 0xFF83557A, 0xFF6B5B4D),
            ReaderTokens.categoryPaletteArgb,
        )
    }

    private fun argb(value: Long): Int = value.toInt()
}
