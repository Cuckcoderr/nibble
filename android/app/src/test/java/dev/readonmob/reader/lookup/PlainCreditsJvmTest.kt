package dev.readonmob.reader.lookup

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PlainCreditsJvmTest {
    @Test
    fun creditsHaveNoMarkdownSigns() {
        assertEquals(
            "Credits & Attribution\n\nEdition: English (en-2026)\n  Senses: 366,671, >=2 for each - at most\nSee LICENSE.txt or https://example.org/a-b_c#d.",
            plainCredits(
                "# Credits & Attribution\n\n- **Edition:** English (`en-2026`)\n  * Senses: 366,671, >=2 for each - at most\n" +
                    "See `LICENSE.txt` or https://example.org/a-b_c#d.",
            ),
        )
    }

    @Test
    fun theCreditsOfTheBuiltInDictionaryKeepEveryWordAndLine() {
        val written = File("src/main/assets/dictionaries/edition/CREDITS.md").readText()
        val shown = plainCredits(written)
        assertFalse(Regex("(?m)^#|^- |\\*\\*|`").containsMatchIn(shown))
        assertEquals(written.lines().size, shown.lines().size)
        fun words(text: String) = Regex("[\\p{L}\\p{N}]+").findAll(text).map { it.value }.toList()
        assertEquals(words(written), words(shown))
    }
}
