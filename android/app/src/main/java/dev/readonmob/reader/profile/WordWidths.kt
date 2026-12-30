package dev.readonmob.reader.profile

import android.graphics.Typeface
import android.text.TextPaint
import androidx.compose.ui.text.font.FontFamily
import dev.readonmob.reader.appearance.ReadingFont
import dev.readonmob.reader.appearance.ReadingFonts

/**
 * How wide words are on the page of words. Each word is measured once in each cut it needs, at 100, and that gives its width
 * at every size. Hundreds of words take longer than a frame, so [SavedWordsViewModel] measures them before the page opens.
 */
internal class WordWidths(private val fonts: FontFamily.Resolver) {
    private val paints by lazy { listOf(ReadingFonts.fontFamily(ReadingFont.LITERATA), ReadingFonts.literataDisplayFamily).map(::paint) }
    private val measured = listOf(HashMap<String, Float>(), HashMap())

    private fun paint(family: FontFamily) = TextPaint().apply { typeface = fonts.resolve(family).value as? Typeface; textSize = 100f }

    @Synchronized
    fun of(word: String, size: Float, spacing: Float = WordWall.SPACING): Float {
        val cut = if (WordWall.large(size)) 1 else 0
        return measured[cut].getOrPut(word) { paints[cut].measureText(word) } * size / 100 + spacing * word.length
    }
}
