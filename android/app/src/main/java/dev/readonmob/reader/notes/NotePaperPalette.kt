package dev.readonmob.reader.notes

import androidx.compose.material3.ColorScheme
import dev.readonmob.reader.NotePaperTokens
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.data.NotePaperTone
import kotlin.math.pow

internal data class NotePaperArgbPalette(
    val surfaceArgb: Int,
    val foldArgb: Int,
    val borderArgb: Int,
    val topEdgeArgb: Int,
    val inkArgb: Int,
    val secondaryInkArgb: Int,
    val accentArgb: Int,
)

internal object NotePaperPalette {
    const val USE_CATEGORY_COLOR: String = "category"
    private const val MIN_TEXT_CONTRAST: Double = 4.5

    fun resolveArgb(
        paperTone: String?,
        categoryColorArgb: Long?,
        dark: Boolean,
        plainFallback: NotePaperArgbPalette,
    ): NotePaperArgbPalette {
        val normalized = paperTone?.trim()?.lowercase()
        val namedTone = NotePaperTone.fromId(normalized)
        if (namedTone != null) {
            return namedPalette(namedTone, dark, plainFallback)
        }
        val shouldUseCategory = normalized == USE_CATEGORY_COLOR || (normalized == null && categoryColorArgb != null)
        if (shouldUseCategory && categoryColorArgb != null) {
            val derived = deriveFromCategory(categoryColorArgb.toInt(), dark)
            if (meetsTextContrast(derived)) return derived
            return namedPalette(NotePaperTone.BUTTER, dark, plainFallback)
        }
        if (normalized == null || normalized == USE_CATEGORY_COLOR) {
            return namedPalette(NotePaperTone.BUTTER, dark, plainFallback)
        }
        return plainFallback
    }

    fun contrastRatio(fgArgb: Int, bgArgb: Int): Double {
        val l1 = relativeLuminance(fgArgb)
        val l2 = relativeLuminance(bgArgb)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun namedPalette(
        tone: NotePaperTone,
        dark: Boolean,
        plainFallback: NotePaperArgbPalette,
    ): NotePaperArgbPalette = when (tone) {
        NotePaperTone.PLAIN -> plainFallback
        NotePaperTone.BUTTER -> if (dark) {
            NotePaperArgbPalette(
                surfaceArgb = NotePaperTokens.butterDarkSurfaceArgb,
                foldArgb = NotePaperTokens.butterDarkFoldArgb,
                borderArgb = NotePaperTokens.butterDarkBorderArgb,
                topEdgeArgb = NotePaperTokens.butterDarkTopEdgeArgb,
                inkArgb = NotePaperTokens.darkInkArgb,
                secondaryInkArgb = NotePaperTokens.darkSecondaryInkArgb,
                accentArgb = NotePaperTokens.darkAccentArgb,
            )
        } else {
            NotePaperArgbPalette(
                surfaceArgb = NotePaperTokens.butterLightSurfaceArgb,
                foldArgb = NotePaperTokens.butterLightFoldArgb,
                borderArgb = NotePaperTokens.butterLightBorderArgb,
                topEdgeArgb = NotePaperTokens.butterLightTopEdgeArgb,
                inkArgb = NotePaperTokens.lightInkArgb,
                secondaryInkArgb = NotePaperTokens.lightSecondaryInkArgb,
                accentArgb = NotePaperTokens.lightAccentArgb,
            )
        }
        NotePaperTone.MINT -> if (dark) {
            NotePaperArgbPalette(
                surfaceArgb = NotePaperTokens.mintDarkSurfaceArgb,
                foldArgb = NotePaperTokens.mintDarkFoldArgb,
                borderArgb = NotePaperTokens.mintDarkBorderArgb,
                topEdgeArgb = NotePaperTokens.mintDarkTopEdgeArgb,
                inkArgb = NotePaperTokens.darkInkArgb,
                secondaryInkArgb = NotePaperTokens.darkSecondaryInkArgb,
                accentArgb = NotePaperTokens.darkAccentArgb,
            )
        } else {
            NotePaperArgbPalette(
                surfaceArgb = NotePaperTokens.mintLightSurfaceArgb,
                foldArgb = NotePaperTokens.mintLightFoldArgb,
                borderArgb = NotePaperTokens.mintLightBorderArgb,
                topEdgeArgb = NotePaperTokens.mintLightTopEdgeArgb,
                inkArgb = NotePaperTokens.lightInkArgb,
                secondaryInkArgb = NotePaperTokens.lightSecondaryInkArgb,
                accentArgb = NotePaperTokens.lightAccentArgb,
            )
        }
        NotePaperTone.POWDER -> if (dark) {
            NotePaperArgbPalette(
                surfaceArgb = NotePaperTokens.powderDarkSurfaceArgb,
                foldArgb = NotePaperTokens.powderDarkFoldArgb,
                borderArgb = NotePaperTokens.powderDarkBorderArgb,
                topEdgeArgb = NotePaperTokens.powderDarkTopEdgeArgb,
                inkArgb = NotePaperTokens.darkInkArgb,
                secondaryInkArgb = NotePaperTokens.darkSecondaryInkArgb,
                accentArgb = NotePaperTokens.darkAccentArgb,
            )
        } else {
            NotePaperArgbPalette(
                surfaceArgb = NotePaperTokens.powderLightSurfaceArgb,
                foldArgb = NotePaperTokens.powderLightFoldArgb,
                borderArgb = NotePaperTokens.powderLightBorderArgb,
                topEdgeArgb = NotePaperTokens.powderLightTopEdgeArgb,
                inkArgb = NotePaperTokens.lightInkArgb,
                secondaryInkArgb = NotePaperTokens.lightSecondaryInkArgb,
                accentArgb = NotePaperTokens.lightAccentArgb,
            )
        }
        NotePaperTone.BLUSH -> if (dark) {
            NotePaperArgbPalette(
                surfaceArgb = NotePaperTokens.blushDarkSurfaceArgb,
                foldArgb = NotePaperTokens.blushDarkFoldArgb,
                borderArgb = NotePaperTokens.blushDarkBorderArgb,
                topEdgeArgb = NotePaperTokens.blushDarkTopEdgeArgb,
                inkArgb = NotePaperTokens.darkInkArgb,
                secondaryInkArgb = NotePaperTokens.darkSecondaryInkArgb,
                accentArgb = NotePaperTokens.darkAccentArgb,
            )
        } else {
            NotePaperArgbPalette(
                surfaceArgb = NotePaperTokens.blushLightSurfaceArgb,
                foldArgb = NotePaperTokens.blushLightFoldArgb,
                borderArgb = NotePaperTokens.blushLightBorderArgb,
                topEdgeArgb = NotePaperTokens.blushLightTopEdgeArgb,
                inkArgb = NotePaperTokens.lightInkArgb,
                secondaryInkArgb = NotePaperTokens.lightSecondaryInkArgb,
                accentArgb = NotePaperTokens.lightAccentArgb,
            )
        }
        NotePaperTone.LAVENDER -> if (dark) {
            NotePaperArgbPalette(
                surfaceArgb = NotePaperTokens.lavenderDarkSurfaceArgb,
                foldArgb = NotePaperTokens.lavenderDarkFoldArgb,
                borderArgb = NotePaperTokens.lavenderDarkBorderArgb,
                topEdgeArgb = NotePaperTokens.lavenderDarkTopEdgeArgb,
                inkArgb = NotePaperTokens.darkInkArgb,
                secondaryInkArgb = NotePaperTokens.darkSecondaryInkArgb,
                accentArgb = NotePaperTokens.darkAccentArgb,
            )
        } else {
            NotePaperArgbPalette(
                surfaceArgb = NotePaperTokens.lavenderLightSurfaceArgb,
                foldArgb = NotePaperTokens.lavenderLightFoldArgb,
                borderArgb = NotePaperTokens.lavenderLightBorderArgb,
                topEdgeArgb = NotePaperTokens.lavenderLightTopEdgeArgb,
                inkArgb = NotePaperTokens.lightInkArgb,
                secondaryInkArgb = NotePaperTokens.lightSecondaryInkArgb,
                accentArgb = NotePaperTokens.lightAccentArgb,
            )
        }
    }

    private fun deriveFromCategory(categoryArgb: Int, dark: Boolean): NotePaperArgbPalette {
        val base = if (dark) NotePaperTokens.darkCategoryBaseArgb else NotePaperTokens.lightCategoryBaseArgb
        val surface = blendOpaque(base, categoryArgb, weight = if (dark) 0.22f else 0.16f)
        val fold = blendOpaque(base, categoryArgb, weight = if (dark) 0.34f else 0.28f)
        val border = blendOpaque(base, categoryArgb, weight = if (dark) 0.44f else 0.38f)
        val topEdge = blendOpaque(base, categoryArgb, weight = if (dark) 0.56f else 0.52f)
        val ink = if (dark) NotePaperTokens.darkInkArgb else NotePaperTokens.lightInkArgb
        val secondaryInk = if (dark) NotePaperTokens.darkSecondaryInkArgb else NotePaperTokens.lightSecondaryInkArgb
        val accent = if (dark) NotePaperTokens.darkAccentArgb else NotePaperTokens.lightAccentArgb
        return NotePaperArgbPalette(
            surfaceArgb = surface,
            foldArgb = fold,
            borderArgb = border,
            topEdgeArgb = topEdge,
            inkArgb = ink,
            secondaryInkArgb = secondaryInk,
            accentArgb = accent,
        )
    }

    private fun meetsTextContrast(palette: NotePaperArgbPalette): Boolean =
        contrastRatio(palette.inkArgb, palette.surfaceArgb) >= MIN_TEXT_CONTRAST &&
            contrastRatio(palette.secondaryInkArgb, palette.surfaceArgb) >= MIN_TEXT_CONTRAST &&
            contrastRatio(palette.accentArgb, palette.surfaceArgb) >= MIN_TEXT_CONTRAST

    private fun blendOpaque(baseArgb: Int, tintArgb: Int, weight: Float): Int {
        val w = weight.coerceIn(0f, 1f)
        val inv = 1f - w
        val r = (((baseArgb ushr 16) and 0xFF) * inv + ((tintArgb ushr 16) and 0xFF) * w + 0.5f).toInt().coerceIn(0, 255)
        val g = (((baseArgb ushr 8) and 0xFF) * inv + ((tintArgb ushr 8) and 0xFF) * w + 0.5f).toInt().coerceIn(0, 255)
        val b = ((baseArgb and 0xFF) * inv + (tintArgb and 0xFF) * w + 0.5f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun relativeLuminance(argb: Int): Double {
        fun channel(component: Int): Double {
            val c = component / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        val r = channel((argb ushr 16) and 0xFF)
        val g = channel((argb ushr 8) and 0xFF)
        val b = channel(argb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }
}

internal fun ColorScheme.plainPaperFallback(): NotePaperArgbPalette = when (background) {
    ReaderTokens.Dark.background -> ReaderTokens.KeptDark
    ReaderTokens.Cream.background -> ReaderTokens.KeptSepia
    else -> ReaderTokens.KeptLight
}.let {
    NotePaperArgbPalette(it.backgroundArgb, it.foldArgb, it.ruleArgb, it.outlineArgb, it.inkArgb, it.mutedArgb, it.accentArgb)
}
