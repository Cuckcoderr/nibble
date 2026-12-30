package dev.readonmob.reader

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.appearance.ReadingFont
import dev.readonmob.reader.appearance.ReadingFonts

/** The font for book text in lists, quotes and lookups. The reader replaces it with the reader's own choice. */
internal val LocalBookFamily = staticCompositionLocalOf { ReadingFonts.fontFamily(ReadingFont.LITERATA) }

/**
 * Every text style in the app starts here, so no text falls back to the phone's own font.
 * [ui] is Rubik for the interface, [title] is Rubik medium for headings and names, and [book] is for the book's own words.
 */
internal object ReaderType {
    /** Every line gets its full height, the first and last too, as in the approved pictures. */
    private val fullLines = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

    fun TextStyle.fullLines(): TextStyle = copy(lineHeightStyle = fullLines)

    /** For a line height below the font's own height. Without this, Compose adds the missing height around the text. */
    private val tightLines =
        LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both, LineHeightStyle.Mode.Tight)

    fun TextStyle.tightLines(): TextStyle = copy(lineHeightStyle = tightLines)

    val interfaceFamily: FontFamily get() = ReadingFonts.rubikFamily

    fun ui(
        fontSize: TextUnit,
        lineHeight: TextUnit = TextUnit.Unspecified,
        fontWeight: FontWeight = FontWeight.Normal,
        fontStyle: FontStyle = FontStyle.Normal,
        fontFamily: FontFamily = interfaceFamily,
        fontFeatureSettings: String? = null,
        color: Color = Color.Unspecified,
    ): TextStyle = TextStyle(
        color = color,
        fontSize = fontSize,
        fontWeight = fontWeight,
        fontStyle = fontStyle,
        fontFamily = fontFamily,
        fontFeatureSettings = fontFeatureSettings,
        lineHeight = lineHeight,
    )

    fun title(fontSize: TextUnit, lineHeight: TextUnit, fontFeatureSettings: String? = null): TextStyle =
        ui(fontSize, lineHeight, FontWeight.Medium, fontFeatureSettings = fontFeatureSettings)

    @Composable
    @ReadOnlyComposable
    fun book(
        fontSize: TextUnit,
        lineHeight: TextUnit,
        fontWeight: FontWeight = FontWeight.Normal,
        color: Color = Color.Unspecified,
    ): TextStyle = ui(fontSize, lineHeight, fontWeight, fontFamily = LocalBookFamily.current, color = color)

    /** One large word from a book, from about 28 sp. The letters stand closer than in a passage. */
    fun bookWord(fontSize: TextUnit, lineHeight: TextUnit, letterSpacing: TextUnit = (-0.4).sp, color: Color = Color.Unspecified): TextStyle =
        ui(fontSize, lineHeight, fontFamily = ReadingFonts.literataDisplayFamily, color = color).copy(letterSpacing = letterSpacing)

    /** Material's own components read these. Headings are medium, and dialog titles match the section title. */
    val material: Typography = Typography().run {
        fun TextStyle.rubik(weight: FontWeight = FontWeight.Normal) =
            copy(fontFamily = interfaceFamily, fontWeight = weight, letterSpacing = 0.sp)
        Typography(
            displayLarge = displayLarge.rubik(FontWeight.Medium),
            displayMedium = displayMedium.rubik(FontWeight.Medium),
            displaySmall = displaySmall.rubik(FontWeight.Medium),
            headlineLarge = headlineLarge.rubik(FontWeight.Medium),
            headlineMedium = headlineMedium.rubik(FontWeight.Medium),
            headlineSmall = title(20.sp, 26.sp),
            titleLarge = titleLarge.rubik(FontWeight.Medium),
            titleMedium = titleMedium.rubik(FontWeight.Medium),
            titleSmall = titleSmall.rubik(FontWeight.Medium),
            bodyLarge = bodyLarge.rubik(),
            bodyMedium = bodyMedium.rubik(),
            bodySmall = bodySmall.rubik(),
            labelLarge = labelLarge.rubik(FontWeight.Medium),
            labelMedium = labelMedium.rubik(FontWeight.Medium),
            labelSmall = labelSmall.rubik(FontWeight.Medium),
        )
    }
}
