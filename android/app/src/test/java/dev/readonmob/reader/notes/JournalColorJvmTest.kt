package dev.readonmob.reader.notes

import androidx.compose.ui.geometry.Offset
import androidx.core.graphics.ColorUtils
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.JournalCoverFace
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.data.AnnotationIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Any color on the wheel can be stored, read again and written on. */
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class JournalColorJvmTest {
    /** Colors spread over the whole range. */
    private val many = (0..255 step 15).flatMap { r -> (0..255 step 15).flatMap { g -> (0..255 step 15).map { b -> (0xFF shl 24) or (r shl 16) or (g shl 8) or b } } }

    @Test
    fun anyColorIsStoredAndReadAsItself() {
        for (argb in many) {
            val stored = JournalBookAppearance.clothOf(argb)
            assertTrue(stored, AnnotationIds.isValidOptionId(stored))
            assertEquals(argb, JournalBookAppearance.clothArgb(stored))
        }
        assertEquals("#0A0B0C", JournalBookAppearance.clothOf(0xFF0A0B0C.toInt()))
    }

    @Test
    fun theSixColorsKeepTheirNamesAndAnythingElseIsBlue() {
        for ((id, argb) in ReaderTokens.JournalCloth.cloths) assertEquals(argb, JournalBookAppearance.clothArgb(id))
        for (wrong in listOf("", "velvet", "#12345", "#1234567", "#GGGGGG", "123456")) {
            assertEquals(wrong, ReaderTokens.JournalCloth.NAVY, JournalBookAppearance.clothArgb(wrong))
        }
    }

    @Test
    fun theNameCanBeReadOnEveryColor() {
        for (argb in many) {
            val contrast = ColorUtils.calculateContrast(JournalCoverFace(argb).inkArgb, argb)
            assertTrue("${JournalBookAppearance.clothOf(argb)} has $contrast", contrast >= 3.0)
        }
        // The approved books keep their ink.
        for ((id, argb) in ReaderTokens.JournalCloth.cloths) {
            val ink = if (id == "sand") ReaderTokens.JournalCloth.DARK_INK else ReaderTokens.JournalCloth.GOLD_INK
            assertEquals(id, ink, JournalCoverFace(argb).inkArgb)
        }
    }

    @Test
    fun theWheelShowsAColorWhereAFingerFindsItAgain() {
        for (argb in many) {
            val color = WheelColor.of(argb)
            assertEquals(argb, color.argb)
            if (color.strength < 0.05f || color.light < 0.05f) continue
            val again = color.at(color.place(94f), 94f)
            assertEquals(color.hue, again.hue, 0.1f)
            assertEquals(color.strength, again.strength, 0.001f)
        }
    }

    @Test
    fun aFingerOutsideTheWheelPicksTheNearestEdgeAndKeepsTheLightness() {
        val color = WheelColor(hue = 10f, strength = 0.2f, light = 0.5f).at(Offset(0f, -300f), 94f)
        assertEquals(WheelColor(hue = 270f, strength = 1f, light = 0.5f), color)
    }

    @Test
    fun talkBackHearsTheNameOfEachColor() {
        val hues = listOf(0f, 30f, 60f, 120f, 180f, 220f, 270f, 320f, 350f)
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8, 1), hues.map { WheelColor(it, 1f, 1f).nameIndex })
        assertEquals(0, WheelColor(220f, 0f, 0.5f).nameIndex)
    }
}
