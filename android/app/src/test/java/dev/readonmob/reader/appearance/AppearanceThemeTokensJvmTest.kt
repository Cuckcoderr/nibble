package dev.readonmob.reader.appearance

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceThemeTokensJvmTest {
    /** The approved table in docs/design/identity/design-guide.md, then the values the part 1 spec chose. */
    @Test
    fun everyModeUsesTheApprovedColors() {
        val approved = mapOf(
            AppTheme.LIGHT to listOf(
                0xFFF7F7F5, 0xFF141414, 0xFF54544F, 0xFF1F47B4, 0xFFFFFFFF, 0xFFE9E8E2, 0xFFE4E3DC, 0xFF7C7C74, 0xFFA3292B, 0xFF141414, 0xFFFFFFFF,
            ),
            AppTheme.DARK to listOf(
                0xFF1C1E21, 0xFFF1F0EC, 0xFFB0B1AE, 0xFF9DB8FF, 0xFF10182C, 0xFF2A2D31, 0xFF34373C, 0xFF85888D, 0xFFFF9C94, 0xFFF1F0EC, 0xFF141414,
            ),
            AppTheme.CREAM to listOf(
                0xFFF4EAD3, 0xFF231D12, 0xFF5D5340, 0xFF1F47B4, 0xFFFFFFFF, 0xFFE8DCC0, 0xFFE5D8BB, 0xFF857A62, 0xFFA3292B, 0xFF141414, 0xFFFFFFFF,
            ),
        )
        for ((theme, colors) in approved) {
            val scheme = readerColorScheme(theme)
            assertSame("New colors would build every open page again", scheme, readerColorScheme(theme))
            assertEquals(
                theme.name,
                colors.map { it.toInt() },
                with(scheme) {
                    listOf(
                        background, onBackground, onSurfaceVariant, primary, onPrimary, surfaceContainer, surfaceVariant, outline, error,
                        inverseSurface, inverseOnSurface,
                    )
                }.map { it.toArgb() },
            )
            assertEquals(scheme.background, scheme.surface)
            assertEquals(scheme.onBackground, scheme.onSurface)
        }
        assertEquals(readerColorScheme(AppTheme.LIGHT).background, readerColorScheme(dark = false).background)
        assertEquals(readerColorScheme(AppTheme.DARK).background, readerColorScheme(dark = true).background)
    }

    @Test
    fun noDefaultMaterialColorIsLeftInARoleTheAppCanShow() {
        val roles: List<Pair<String, (ColorScheme) -> Color>> = listOf(
            "primary" to { it.primary }, "primaryContainer" to { it.primaryContainer }, "secondary" to { it.secondary },
            "secondaryContainer" to { it.secondaryContainer }, "onSecondaryContainer" to { it.onSecondaryContainer },
            "tertiary" to { it.tertiary }, "tertiaryContainer" to { it.tertiaryContainer }, "surfaceTint" to { it.surfaceTint },
            "background" to { it.background }, "surfaceVariant" to { it.surfaceVariant }, "outline" to { it.outline },
            "outlineVariant" to { it.outlineVariant }, "error" to { it.error }, "errorContainer" to { it.errorContainer },
            "surfaceContainerLowest" to { it.surfaceContainerLowest.takeIf { c -> c != Color.White } ?: Color.Red },
            "surfaceContainerLow" to { it.surfaceContainerLow }, "surfaceContainer" to { it.surfaceContainer },
            "surfaceContainerHigh" to { it.surfaceContainerHigh }, "surfaceContainerHighest" to { it.surfaceContainerHighest },
            "inverseSurface" to { it.inverseSurface }, "inversePrimary" to { it.inversePrimary },
        )
        for (theme in AppTheme.entries) {
            val default = if (theme.isDark) darkColorScheme() else lightColorScheme()
            for ((name, role) in roles) assertNotEquals("${theme.name} $name", role(default), role(readerColorScheme(theme)))
        }
    }

    @Test
    fun meetsContrastTargetsInEveryMode() {
        for (theme in AppTheme.entries) with(readerColorScheme(theme)) {
            for ((name, ground) in listOf("background" to background, "panel" to surfaceContainer, "wheel" to surfaceVariant)) {
                assertContrastAtLeast("${theme.name} ink on $name", onSurface, ground, 4.5)
                assertContrastAtLeast("${theme.name} quiet text on $name", onSurfaceVariant, ground, 4.5)
                assertContrastAtLeast("${theme.name} blue on $name", primary, ground, 4.5)
                assertContrastAtLeast("${theme.name} delete on $name", error, ground, 4.5)
                assertContrastAtLeast("${theme.name} dark corner on $name", inverseSurface, ground, 3.0)
            }
            assertContrastAtLeast("${theme.name} outline on background", outline, background, 3.0)
            assertContrastAtLeast("${theme.name} outline on panel", outline, surfaceContainer, 3.0)
            assertContrastAtLeast("${theme.name} text on blue", onPrimary, primary, 4.5)
            assertContrastAtLeast("${theme.name} text on corner", inverseOnSurface, inverseSurface, 4.5)
            assertContrastAtLeast("${theme.name} text on selected", onSecondaryContainer, secondaryContainer, 4.5)
        }
    }

    private fun assertContrastAtLeast(label: String, fg: Color, bg: Color, minimum: Double) {
        val l1 = fg.luminance().toDouble()
        val l2 = bg.luminance().toDouble()
        val ratio = (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
        assertTrue("Expected $label contrast >= $minimum, was $ratio", ratio >= minimum)
    }
}
