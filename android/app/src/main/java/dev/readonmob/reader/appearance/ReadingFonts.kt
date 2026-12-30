package dev.readonmob.reader.appearance

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import dev.readonmob.reader.R

internal object ReadingFonts {
    private val literataFamily: FontFamily = runCatching {
        FontFamily(
            Font(
                resId = R.font.rom_literata_regular,
                weight = FontWeight.Normal,
                style = FontStyle.Normal,
                loadingStrategy = FontLoadingStrategy.OptionalLocal,
            ),
            Font(
                resId = R.font.rom_literata_medium,
                weight = FontWeight.Medium,
                style = FontStyle.Normal,
                loadingStrategy = FontLoadingStrategy.OptionalLocal,
            ),
            Font(
                resId = R.font.rom_literata_semibold,
                weight = FontWeight.SemiBold,
                style = FontStyle.Normal,
                loadingStrategy = FontLoadingStrategy.OptionalLocal,
            ),
        )
    }.getOrElse { FontFamily.Serif }

    /** Literata cut for 40 sp, for a few large words. Its thin strokes are finer. Passages always use the reading font. */
    val literataDisplayFamily: FontFamily = runCatching {
        FontFamily(Font(R.font.rom_literata_display_regular, FontWeight.Normal, FontStyle.Normal, FontLoadingStrategy.OptionalLocal))
    }.getOrElse { FontFamily.Serif }

    private val atkinsonFamily: FontFamily = runCatching {
        FontFamily(
            Font(
                resId = R.font.rom_atkinson_hyperlegible_next_regular,
                weight = FontWeight.Normal,
                style = FontStyle.Normal,
                loadingStrategy = FontLoadingStrategy.OptionalLocal,
            ),
            Font(
                resId = R.font.rom_atkinson_hyperlegible_next_medium,
                weight = FontWeight.Medium,
                style = FontStyle.Normal,
                loadingStrategy = FontLoadingStrategy.OptionalLocal,
            ),
            Font(
                resId = R.font.rom_atkinson_hyperlegible_next_semibold,
                weight = FontWeight.SemiBold,
                style = FontStyle.Normal,
                loadingStrategy = FontLoadingStrategy.OptionalLocal,
            ),
        )
    }.getOrElse { FontFamily.SansSerif }

    /** The interface font. It is not a reading choice, so it is not in [ReadingFont]. */
    val rubikFamily: FontFamily = runCatching {
        FontFamily(
            listOf(
                R.font.rom_rubik_regular to FontWeight.Normal,
                R.font.rom_rubik_medium to FontWeight.Medium,
                R.font.rom_rubik_semibold to FontWeight.SemiBold,
                R.font.rom_rubik_bold to FontWeight.Bold,
            ).map { (file, weight) ->
                Font(resId = file, weight = weight, style = FontStyle.Normal, loadingStrategy = FontLoadingStrategy.OptionalLocal)
            },
        )
    }.getOrElse { FontFamily.SansSerif }

    fun fontFamily(font: ReadingFont): FontFamily = when (font) {
        ReadingFont.SYSTEM_SERIF -> FontFamily.Serif
        ReadingFont.SYSTEM_SANS -> FontFamily.SansSerif
        ReadingFont.LITERATA -> literataFamily
        ReadingFont.ATKINSON_HYPERLEGIBLE_NEXT -> atkinsonFamily
    }

    /** Atkinson draws larger letters than Literata at the same size. The approved picture sets it at 22.5 beside Literata at 23. */
    fun letterScale(font: ReadingFont): Float = if (font == ReadingFont.ATKINSON_HYPERLEGIBLE_NEXT) 22.5f / 23f else 1f
}
