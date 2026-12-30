package dev.readonmob.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.data.HighlightMarker

/**
 * Single source of truth for visual design tokens (1:1 with DESIGN.md and Reading Paths spec).
 * Raw hex colors and reader layout magic constants belong here, not inside Screen/Dialog files.
 */
/** The colors of one note or passage on its category color. */
internal data class SlipColors(val fill: Color, val line: Color, val text: Color)

internal object ReaderTokens {
    /** Paper, cloth and board colors for the drawn hardcover. Its light and shade are black and white at low opacity. */
    object Hardcover {
        const val CLOTH: Int = 0xFF2F5D4A.toInt()
        const val CLOTH_UNREAD: Int = 0xFF525252.toInt()
        /** The book that stands for one not added yet. */
        const val BLANK: Int = 0xFFDFE7FB.toInt()
        const val BLANK_BOARD: Int = 0xFFB9C8F2.toInt()
        const val PAGE_WELL: Int = 0xFF17130D.toInt()
        const val PAGE_LINE: Int = 0xFF6D6249.toInt()
        const val SHADOW: Int = 0xFF1C241B.toInt()
        val pages: IntArray = intArrayOf(
            0xFF6F6650.toInt(), 0xFFB9AE94.toInt(), 0xFFE2D9C3.toInt(),
            0xFFF3ECDB.toInt(), 0xFFDCD2BB.toInt(), 0xFF9C917A.toInt(),
        )
    }

    /** Approved bookcloth, gold foil and open-book paper colors (rounds 36 and 42). */
    object JournalCloth {
        const val NAVY: Int = 0xFF264280.toInt()
        const val CHESTNUT: Int = 0xFF964832.toInt()
        const val SAND: Int = 0xFFCEB270.toInt()
        const val FOREST: Int = 0xFF36624E.toInt()
        const val OXBLOOD: Int = 0xFF683E54.toInt()
        const val CHARCOAL: Int = 0xFF46484C.toInt()
        const val GOLD_INK: Int = 0xFFECD9A8.toInt()
        const val DARK_INK: Int = 0xFF3A2F1C.toInt()

        val cloths: Map<String, Int> = linkedMapOf(
            "navy" to NAVY,
            "chestnut" to CHESTNUT,
            "sand" to SAND,
            "forest" to FOREST,
            "oxblood" to OXBLOOD,
            "charcoal" to CHARCOAL,
        )

        val endpaper = Color(0xFFD9C9A3)
        val firstPage = Color(0xFFFBF8EF)
        val pageInk = Color(0xFF141414)
        val pageQuiet = Color(0xFF54544F)
        val spreadShadow = Color(0x42000000)
        val spreadGutter = Color(0x38000000)
        val darkSpreadEdge = Color(0x47FFFFFF)
    }

    /** The ribbon over a bookmarked slide. */
    val Bookmark = Color(0xFF6B5B4D)

    /** One color mode. Every role has one meaning, and [blue] is only for the current place, choice or found word. */
    class Mode(
        val background: Color,
        val ink: Color,
        val quiet: Color,
        /** The passages above and below the one being read. */
        val neighbor: Color,
        val blue: Color,
        val onBlue: Color,
        val panel: Color,
        val wheel: Color,
        val outline: Color,
        val hairline: Color,
        val delete: Color,
        val corner: Color,
        val onCorner: Color,
        /** Behind blue words, for a place that takes a book. */
        val pale: Color,
        /** The empty part of a bar, and a goal's days to come. */
        val unfilled: Color,
        /** The line that bars stand on. */
        val axis: Color,
        /** Small facts on a [panel]. On the background they have [neighbor] in Light and [quiet] in the other modes. */
        val panelFact: Color,
        /** Reading time of one day, from none to 45 minutes and more. */
        val heat: List<Color>,
        /** Behind the words being looked up. */
        val lookedUp: Color,
        /** The whole book beside the chapters, and the part before the saved place. */
        val strip: Color,
        val passed: Color,
        /** The arc or line that a slider runs on. */
        val track: Color,
        val glass: Glass,
    )

    /** The hazed glass of the main action. [shine] is the light on its upper edge and [shadow] falls around it. */
    class Glass(val tint: Color, val edge: Color, val shine: Color, val shadow: Color, val ink: Color)

    val Light = Mode(
        background = Color(0xFFF7F7F5),
        ink = Color(0xFF141414),
        quiet = Color(0xFF54544F),
        neighbor = Color(0xFF6D6D65),
        blue = Color(0xFF1F47B4),
        onBlue = Color(0xFFFFFFFF),
        panel = Color(0xFFE9E8E2),
        wheel = Color(0xFFE4E3DC),
        outline = Color(0xFF7C7C74),
        hairline = Color(0xFFCFCEC6),
        delete = Color(0xFFA3292B),
        corner = Color(0xFF141414),
        onCorner = Color(0xFFFFFFFF),
        pale = Color(0xFFDFE7FB),
        unfilled = Color(0xFFDCDBD3),
        axis = Color(0xFFC9C8C0),
        panelFact = Color(0xFF5F5F58),
        heat = listOf(Color(0xFFE4E3DC), Color(0xFFC6D4F6), Color(0xFF8AA6EA), Color(0xFF4B70D0), Color(0xFF1F3F9E)),
        lookedUp = Color(0xFFCFDBFA),
        strip = Color(0xFFD9D8D0),
        passed = Color(0xFF8FA6DD),
        track = Color(0xFFCFCEC5),
        glass = Glass(Color(0x2170727A), Color(0x59FFFFFF), Color(0xBFFFFFFF), Color(0x293C3E46), Color(0xFF141414)),
    )

    val Dark = Mode(
        background = Color(0xFF1C1E21),
        ink = Color(0xFFF1F0EC),
        quiet = Color(0xFFB0B1AE),
        neighbor = Color(0xFF8F908C),
        blue = Color(0xFF9DB8FF),
        onBlue = Color(0xFF10182C),
        panel = Color(0xFF2A2D31),
        wheel = Color(0xFF34373C),
        outline = Color(0xFF85888D),
        hairline = Color(0xFF45494F),
        delete = Color(0xFFFF9C94),
        corner = Color(0xFFF1F0EC),
        onCorner = Color(0xFF141414),
        pale = Color(0xFF2B3650),
        unfilled = Color(0xFF34373C),
        axis = Color(0xFF45494F),
        panelFact = Color(0xFFB0B1AE),
        heat = listOf(Color(0xFF34373C), Color(0xFF3D4B72), Color(0xFF5A74B4), Color(0xFF86A2EC), Color(0xFFC3D3FF)),
        lookedUp = Color(0xFF3B4C78),
        strip = Color(0xFF3F4248),
        passed = Color(0xFF5C6C97),
        track = Color(0xFF4A4D53),
        glass = Glass(Color(0x1CFFFFFF), Color(0x29FFFFFF), Color(0x61FFFFFF), Color(0x59000000), Color(0xFFF1F0EC)),
    )

    val Cream = Mode(
        background = Color(0xFFF4EAD3),
        ink = Color(0xFF231D12),
        quiet = Color(0xFF5D5340),
        neighbor = Color(0xFF6F6450),
        blue = Color(0xFF1F47B4),
        onBlue = Color(0xFFFFFFFF),
        panel = Color(0xFFE8DCC0),
        wheel = Color(0xFFE5D8BB),
        outline = Color(0xFF857A62),
        hairline = Color(0xFFD0C2A1),
        delete = Color(0xFFA3292B),
        corner = Color(0xFF141414),
        onCorner = Color(0xFFFFFFFF),
        pale = Color(0xFFDDE1E8),
        unfilled = Color(0xFFDDCFAE),
        axis = Color(0xFFD0C2A1),
        panelFact = Color(0xFF5D5340),
        heat = listOf(Color(0xFFE5D8BB), Color(0xFFC3CDE6), Color(0xFF8AA2DE), Color(0xFF4B6CC6), Color(0xFF1F3F9E)),
        lookedUp = Color(0xFFCBD5EA),
        strip = Color(0xFFDCCFB0),
        passed = Color(0xFF93A2C7),
        track = Color(0xFFD3C5A4),
        glass = Glass(Color(0x21766852), Color(0x59FFFAEE), Color(0xBFFFFAEE), Color(0x2E5A4A30), Color(0xFF231D12)),
    )

    /** The colors of version 1.3.0 for quote pictures and plain notes. They stay until those screens get their own part. */
    class KeptPaper(
        val backgroundArgb: Int,
        val foldArgb: Int,
        val ruleArgb: Int,
        val outlineArgb: Int,
        val inkArgb: Int,
        val mutedArgb: Int,
        val accentArgb: Int,
    )

    val KeptLight = KeptPaper(
        backgroundArgb = 0xFFFAFAF6.toInt(),
        foldArgb = 0xFFE5ECE4.toInt(),
        ruleArgb = 0xFFCFD8D3.toInt(),
        outlineArgb = 0xFF6C7C75.toInt(),
        inkArgb = 0xFF192922.toInt(),
        mutedArgb = 0xFF52635C.toInt(),
        accentArgb = 0xFF11634E.toInt(),
    )
    val KeptDark = KeptPaper(
        backgroundArgb = 0xFF15191C.toInt(),
        foldArgb = 0xFF293237.toInt(),
        ruleArgb = 0xFF333C42.toInt(),
        outlineArgb = 0xFF7F8A8F.toInt(),
        inkArgb = 0xFFE6E5DF.toInt(),
        mutedArgb = 0xFFB5BDC0.toInt(),
        accentArgb = 0xFFE7C17B.toInt(),
    )
    val KeptSepia = KeptPaper(
        backgroundArgb = 0xFFF5ECD9.toInt(),
        foldArgb = 0xFFE5D9BF.toInt(),
        ruleArgb = 0xFFD5C8B0.toInt(),
        outlineArgb = 0xFF7D6B5B.toInt(),
        inkArgb = 0xFF392D23.toInt(),
        mutedArgb = 0xFF615143.toInt(),
        accentArgb = 0xFF85402C.toInt(),
    )

    val categoryPaletteArgb: List<Long> = listOf(
        0xFFB85D3B,
        0xFF4E7A5B,
        0xFF3E6B89,
        0xFFC28E2C,
        0xFF83557A,
        0xFF6B5B4D,
    )

    object Highlights {
        // Tuned from the spec paper swatches (#F8EDB2, #DDEED7, #DCECF7, #F7DDDC, #EAE1F7 and dark equivalents)
        // to keep >= 4.5:1 text contrast in Light, Dark and Cream.
        val honeyLightFill = Color(0xFFFAE89C)
        val sageLightFill = Color(0xFFD5EACE)
        val skyLightFill = Color(0xFFD2E7F7)
        val roseLightFill = Color(0xFFF7D4D3)
        val lilacLightFill = Color(0xFFE5D8F6)
        val tealLightFill = Color(0xFFCBEAE7)
        val peachLightFill = Color(0xFFFBDCC1)
        val stoneLightFill = Color(0xFFDDDBD3)

        val honeyDarkFill = Color(0xFF4A411F)
        val sageDarkFill = Color(0xFF244336)
        val skyDarkFill = Color(0xFF223B4F)
        val roseDarkFill = Color(0xFF4F2E37)
        val lilacDarkFill = Color(0xFF3E3052)
        val tealDarkFill = Color(0xFF1D4342)
        val peachDarkFill = Color(0xFF543726)
        val stoneDarkFill = Color(0xFF3D3C37)

        val honeyLightSwatch = Color(0xFFF8EDB2)
        val sageLightSwatch = Color(0xFFDDEED7)
        val skyLightSwatch = Color(0xFFDCECF7)
        val roseLightSwatch = Color(0xFFF7DDDC)
        val lilacLightSwatch = Color(0xFFEAE1F7)
        val tealLightSwatch = Color(0xFFCBEAE7)
        val peachLightSwatch = Color(0xFFFBDCC1)
        val stoneLightSwatch = Color(0xFFDDDBD3)

        val honeyDarkSwatch = Color(0xFF40391F)
        val sageDarkSwatch = Color(0xFF223C31)
        val skyDarkSwatch = Color(0xFF213647)
        val roseDarkSwatch = Color(0xFF452B32)
        val lilacDarkSwatch = Color(0xFF372C48)
        val tealDarkSwatch = Color(0xFF1D4342)
        val peachDarkSwatch = Color(0xFF543726)
        val stoneDarkSwatch = Color(0xFF3D3C37)

        val honeyLightUnderline = Color(0xFFA67C00)
        val sageLightUnderline = Color(0xFF2F6F4E)
        val skyLightUnderline = Color(0xFF26628A)
        val roseLightUnderline = Color(0xFFA2454B)
        val lilacLightUnderline = Color(0xFF6B4A96)
        val tealLightUnderline = Color(0xFF1F6F6B)
        val peachLightUnderline = Color(0xFFB0602A)
        val stoneLightUnderline = Color(0xFF6A675C)

        val honeyDarkUnderline = Color(0xFFE5C469)
        val sageDarkUnderline = Color(0xFF88C8A5)
        val skyDarkUnderline = Color(0xFF85BCE6)
        val roseDarkUnderline = Color(0xFFE2989F)
        val lilacDarkUnderline = Color(0xFFC1A6E8)
        val tealDarkUnderline = Color(0xFF7CC9C3)
        val peachDarkUnderline = Color(0xFFEBA77A)
        val stoneDarkUnderline = Color(0xFFB9B5A6)

        const val inkFillDurationMs: Int = 120
    }

    private val lightSlips = mapOf(
        HighlightMarker.HONEY to SlipColors(Color(0xFFFAE89C), Color(0xFFA67C00), Color(0xFF5A4100)),
        HighlightMarker.SAGE to SlipColors(Color(0xFFD5EACE), Color(0xFF2F6F4E), Color(0xFF1B4A32)),
        HighlightMarker.SKY to SlipColors(Color(0xFFD2E7F7), Color(0xFF26628A), Color(0xFF153F5D)),
        HighlightMarker.ROSE to SlipColors(Color(0xFFF7D4D3), Color(0xFFA2454B), Color(0xFF6F262D)),
        HighlightMarker.LILAC to SlipColors(Color(0xFFE5D8F6), Color(0xFF6B4A96), Color(0xFF452E6B)),
        HighlightMarker.TEAL to SlipColors(Color(0xFFCBEAE7), Color(0xFF1F6F6B), Color(0xFF0E4543)),
        HighlightMarker.PEACH to SlipColors(Color(0xFFFBDCC1), Color(0xFFB0602A), Color(0xFF6A340F)),
        HighlightMarker.STONE to SlipColors(Color(0xFFDDDBD3), Color(0xFF6A675C), Color(0xFF3B392F)),
    )
    private val darkSlips = mapOf(
        HighlightMarker.HONEY to SlipColors(Color(0xFF4A411F), Color(0xFFE5C469), Color(0xFFF4DD98)),
        HighlightMarker.SAGE to SlipColors(Color(0xFF244336), Color(0xFF88C8A5), Color(0xFFB9E4CB)),
        HighlightMarker.SKY to SlipColors(Color(0xFF223B4F), Color(0xFF85BCE6), Color(0xFFBCDCF5)),
        HighlightMarker.ROSE to SlipColors(Color(0xFF4F2E37), Color(0xFFE2989F), Color(0xFFF5C6CB)),
        HighlightMarker.LILAC to SlipColors(Color(0xFF3E3052), Color(0xFFC1A6E8), Color(0xFFDAC9F6)),
        HighlightMarker.TEAL to SlipColors(Color(0xFF1D4342), Color(0xFF7CC9C3), Color(0xFFB5E5E1)),
        HighlightMarker.PEACH to SlipColors(Color(0xFF543726), Color(0xFFEBA77A), Color(0xFFF8D3B9)),
        HighlightMarker.STONE to SlipColors(Color(0xFF3D3C37), Color(0xFFB9B5A6), Color(0xFFE3E0D6)),
    )

    /** Fill, line and text for one category color. Cream uses the Light values. */
    fun slip(color: HighlightMarker, dark: Boolean): SlipColors = (if (dark) darkSlips else lightSlips).getValue(color)

    /** Approved colors for the three quote picture looks (round-42-build.py). */
    object QuoteCards {
        const val CLOTH_TERRACOTTA: Int = 0xFF964832.toInt()
        const val CLOTH_NAVY: Int = 0xFF264280.toInt()
        const val CLOTH_FOREST: Int = 0xFF36624E.toInt()
        const val CLOTH_OCHRE: Int = 0xFFCEB270.toInt()
        const val CLOTH_PLUM: Int = 0xFF683E54.toInt()
        const val CLOTH_GOLD_INK: Int = 0xFFF3E3B8.toInt()
        const val CLOTH_DARK_INK: Int = 0xFF3A2F1C.toInt()

        const val BOOK_MIST_BG: Int = 0xFFCFD6D6.toInt()
        const val BOOK_MIST_INK: Int = 0xFF1D2628.toInt()
        const val BOOK_CHARCOAL_BG: Int = 0xFF1D2628.toInt()
        const val BOOK_CHARCOAL_INK: Int = 0xFFF1F0EC.toInt()
        const val BOOK_SAND_BG: Int = 0xFFE7DCCB.toInt()
        const val BOOK_SAND_INK: Int = 0xFF231D12.toInt()
        const val BOOK_PAPER_BG: Int = 0xFFF7F7F5.toInt()
        const val BOOK_PAPER_INK: Int = 0xFF141414.toInt()

        const val MARKED_BG: Int = 0xFFFFFFFF.toInt()
        const val MARKED_INK: Int = 0xFF141414.toInt()

        val swatchBorder: Color = Color(0x22000000)
        val swatchBorderDark: Color = Color(0x44FFFFFF)
        val markedCardBorder: Color = Color(0x22000000)
        const val CARD_SHADOW_TIGHT_ARGB: Int = 0x36000000
        const val CARD_SHADOW_DEEP_ARGB: Int = 0x5A000000
        const val CARD_SHADOW_DARK_ARGB: Int = 0x55000000
    }

    /** A picture inside a book. See-through drawings stand on white in every color mode, or black lines would vanish. */
    object Picture {
        val paper = Color.White
        const val neighborAlpha = 0.55f
        /** The most of the page's height that a picture takes. */
        const val heightShare = 0.62f
    }

    object Spacing {
        val pageEdge = 24.dp
        val controlRadius = 8.dp
        val panelRadius = 12.dp
        val coverRadius = 3.dp
        val quoteRuleWidth = 2.dp
        val minTouchTarget = 48.dp
        val minTapZoneWidth = 72.dp
        const val tapZoneFraction = 0.38f
        const val hairlineAlpha = 0.12f
        const val disabledAlpha = 0.28f
    }

    object Typography {
        const val headingScale = 1.12f
    }
}

/**
 * Sticky note paper swatches and contrast-tested inks.
 * Kept as a separate top-level declaration at the end of ReaderTokens.kt.
 */
internal object NotePaperTokens {
    const val lightInkArgb: Int = 0xFF192922.toInt()
    const val lightSecondaryInkArgb: Int = 0xFF3F4E47.toInt()
    const val lightAccentArgb: Int = 0xFF11634E.toInt()
    val lightOnAccent = Color.White
    const val lightCategoryBaseArgb: Int = 0xFFFAFAF6.toInt()

    const val darkInkArgb: Int = 0xFFF4F2EC.toInt()
    const val darkSecondaryInkArgb: Int = 0xFFD4D7D4.toInt()
    const val darkAccentArgb: Int = 0xFFE7C17B.toInt()
    val darkOnAccent = Color(0xFF252017)
    const val darkCategoryBaseArgb: Int = 0xFF1B2126.toInt()

    const val butterLightSurfaceArgb: Int = 0xFFF8EDB2.toInt()
    const val butterLightFoldArgb: Int = 0xFFE6D68B.toInt()
    const val butterLightBorderArgb: Int = 0xFFD2C17A.toInt()
    const val butterLightTopEdgeArgb: Int = 0xFFC8B464.toInt()

    const val butterDarkSurfaceArgb: Int = 0xFF40391F.toInt()
    const val butterDarkFoldArgb: Int = 0xFF564D2C.toInt()
    const val butterDarkBorderArgb: Int = 0xFF6B603A.toInt()
    const val butterDarkTopEdgeArgb: Int = 0xFF8C7D4A.toInt()

    const val mintLightSurfaceArgb: Int = 0xFFDDEED7.toInt()
    const val mintLightFoldArgb: Int = 0xFFC2DCBA.toInt()
    const val mintLightBorderArgb: Int = 0xFFAECBA6.toInt()
    const val mintLightTopEdgeArgb: Int = 0xFF93B88B.toInt()

    const val mintDarkSurfaceArgb: Int = 0xFF223C31.toInt()
    const val mintDarkFoldArgb: Int = 0xFF315244.toInt()
    const val mintDarkBorderArgb: Int = 0xFF436858.toInt()
    const val mintDarkTopEdgeArgb: Int = 0xFF598270.toInt()

    const val powderLightSurfaceArgb: Int = 0xFFDCECF7.toInt()
    const val powderLightFoldArgb: Int = 0xFFC0D9EB.toInt()
    const val powderLightBorderArgb: Int = 0xFFA9C6DC.toInt()
    const val powderLightTopEdgeArgb: Int = 0xFF8EB1CC.toInt()

    const val powderDarkSurfaceArgb: Int = 0xFF213647.toInt()
    const val powderDarkFoldArgb: Int = 0xFF304A60.toInt()
    const val powderDarkBorderArgb: Int = 0xFF436079.toInt()
    const val powderDarkTopEdgeArgb: Int = 0xFF5A7B97.toInt()

    const val blushLightSurfaceArgb: Int = 0xFFF7DDDC.toInt()
    const val blushLightFoldArgb: Int = 0xFFE5C1BF.toInt()
    const val blushLightBorderArgb: Int = 0xFFD4ACAA.toInt()
    const val blushLightTopEdgeArgb: Int = 0xFFC29593.toInt()

    const val blushDarkSurfaceArgb: Int = 0xFF452B32.toInt()
    const val blushDarkFoldArgb: Int = 0xFF5C3B44.toInt()
    const val blushDarkBorderArgb: Int = 0xFF724D57.toInt()
    const val blushDarkTopEdgeArgb: Int = 0xFF8E636F.toInt()

    const val lavenderLightSurfaceArgb: Int = 0xFFEAE1F7.toInt()
    const val lavenderLightFoldArgb: Int = 0xFFD5C6EC.toInt()
    const val lavenderLightBorderArgb: Int = 0xFFC1B0DC.toInt()
    const val lavenderLightTopEdgeArgb: Int = 0xFFA995C9.toInt()

    const val lavenderDarkSurfaceArgb: Int = 0xFF372C48.toInt()
    const val lavenderDarkFoldArgb: Int = 0xFF4A3C60.toInt()
    const val lavenderDarkBorderArgb: Int = 0xFF605079.toInt()
    const val lavenderDarkTopEdgeArgb: Int = 0xFF796796.toInt()
}
