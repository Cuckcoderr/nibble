package dev.readonmob.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.ReaderType.fullLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The cursor is as tall as the letters, about 23 dp, and not as tall as the line. After the last letter it stands 2 dp away. */
@RunWith(AndroidJUnit4::class)
class LetterCursorTest {
    @get:Rule
    val compose = createComposeRule()

    private var textSize by mutableStateOf(1f)
    private var letters by mutableStateOf(true)
    private var field by mutableStateOf(TextFieldState())
    private var layout: TextLayoutResult? = null

    /** The left edge and the height of the cursor in dots, looked at until the blinking cursor is there. */
    private fun cursor(): Pair<Int, Int> {
        var found = 0 to 0
        compose.waitUntil("a cursor at $textSize with ${field.text.length} letters", 5_000) {
            val picture = compose.onNodeWithTag("page").captureToImage().toPixelMap()
            val columns = (0 until picture.width).map { x -> (0 until picture.height).count { y -> picture[x, y].let { it.red > 0.8f && it.green < 0.3f } } }
            found = columns.indexOfFirst { it > 0 } - with(compose.density) { BESIDE.roundToPx() } to columns.max()
            found.second > 0
        }
        return found
    }

    private fun cursorHeight() = cursor().second / compose.density.density

    @Composable
    private fun Field() = CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, textSize)) {
        val interaction = remember { MutableInteractionSource() }
        val scroll = rememberScrollState()
        // The cursor may stand just left of the field, so the picture is taken of a wider page.
        Box(Modifier.testTag("page").background(Color.White).padding(start = BESIDE)) { BasicTextField(
            field, Modifier.testTag("field").width(300.dp).height(150.dp).background(Color.White),
            textStyle = ReaderType.ui(fontSize = 20.sp, lineHeight = 30.sp).fullLines().copy(textDirection = TextDirection.Content),
            cursorBrush = if (letters) NoFieldCursor else SolidColor(Color.Red),
            interactionSource = interaction,
            scrollState = scroll,
            onTextLayout = { layout = it() },
            // The box is as wide as the longest line, as on both screens.
            decorator = { words -> Box { LetterCursor(field, Color.Red, 20.sp, interaction, { layout }, enabled = letters, scroll) { words() } } },
        ) }
    }

    private fun write(words: String, at: Int = words.length) {
        field = TextFieldState(words, TextRange(words.length))
        compose.onNodeWithTag("field").performClick()
        compose.runOnIdle { field.edit { selection = TextRange(at) } }
        compose.waitForIdle()
    }

    @Test
    fun theCursorIsAsTallAsTheLettersAtEveryTextSize() {
        compose.setContent { Field() }
        // The last one is longer than the field, so the field has scrolled.
        val longText = "James has waited years for one day. ".repeat(20)
        for (size in listOf(1f, 1.3f, 2f)) for (words in listOf("", "James has waited", longText)) {
            textSize = size
            write(words)
            // Android makes large text grow less than small text, so the letter's size comes from the phone.
            val letter = with(Density(compose.density.density, size)) { 20.sp.toDp().value }
            letters = true
            val short = cursorHeight()
            assertEquals("Letters at $size, ${words.length} long", 1.14f * letter, short, 2f)
            letters = false
            val whole = cursorHeight()
            assertTrue("The whole line at $size is $whole, the letters $short", whole > short + 4)
        }
    }

    /** As in pictures 05 and 09. Inside a word it stays between its two letters, and in an empty field at the start. */
    @Test
    fun theCursorStandsTwoDpAfterTheLastLetter() {
        compose.setContent { Field() }
        val words = "James has waited\nyears."
        for ((text, at, gap) in listOf(Triple("", 0, 0f), Triple("James has waited", 16, 2f), Triple(words, words.length, 2f), Triple(words, 16, 2f), Triple(words, 8, 0f), Triple(words, 17, 0f))) {
            write(text, at)
            val end = compose.runOnIdle { checkNotNull(layout).getHorizontalPosition(at, true) }
            assertEquals("At $at of ${text.length}", gap, (cursor().first - end) / compose.density.density, 0.7f)
        }
    }

    /** Hebrew and Arabic end on the left. The cursor's left edge then stands 4 dp before the end, 2 dp of it free. */
    @Test
    fun inARightToLeftParagraphTheCursorStandsTwoDpLeftOfTheLastLetter() {
        compose.setContent { Field() }
        val one = "שלום עולם"
        val two = "$one\nשלום"
        val cases = listOf(
            Triple(one, one.length, -4f), Triple(one, 2, 0f),
            Triple(two, two.length, -4f), Triple(two, one.length, -4f),
            // The paragraph decides the side, not the last word.
            Triple("שלום abc", 8, -4f), Triple("say שלום", 8, 2f),
        )
        for ((text, at, gap) in cases) {
            write(text, at)
            val end = compose.runOnIdle { checkNotNull(layout).getHorizontalPosition(at, true) }
            assertEquals("At $at of $text", gap, (cursor().first - end) / compose.density.density, 0.7f)
        }
    }

    private companion object {
        val BESIDE = 10.dp
    }
}
