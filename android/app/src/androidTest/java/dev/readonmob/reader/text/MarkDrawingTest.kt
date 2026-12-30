package dev.readonmob.reader.text

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The mark drawing on a plain screen, with no reader around it. Profile uses it the same way. */
@RunWith(AndroidJUnit4::class)
class MarkDrawingTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun drawsTwoMarksOnATextThatWrapsAndEndsAfterThreeLines() {
        val text = List(40) { "harbor" }.joinToString(" ")
        lateinit var laidOut: TextLayoutResult
        compose.setContent {
            var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
            Box(Modifier.testTag("page").background(Color.White).width(220.dp).padding(horizontal = 10.dp)) {
                BasicText(
                    text = text,
                    modifier = Modifier.drawMarks(
                        listOf(MarkedWords(0, 6, Color.Yellow, Color.Red), MarkedWords(14, text.length, Color.Cyan, Color.Blue)),
                        { layout },
                    ),
                    style = TextStyle(color = Color.White, fontSize = 20.sp, lineHeight = 30.sp),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { layout = it; laidOut = it },
                )
            }
        }
        val picture = compose.onNodeWithTag("page").captureToImage().toPixelMap()
        val dp = compose.density.density
        fun color(x: Float, y: Float) = picture[(x + 10 * dp).toInt(), y.toInt()]
        val middle = (laidOut.getLineTop(0) + laidOut.getLineBottom(0)) / 2
        assertEquals("The fill starts before the first letter", Color.Yellow, color(-2 * dp, middle))
        assertEquals("The space between two marks stays plain", Color.White, color(laidOut.getHorizontalPosition(9, true), laidOut.getLineTop(0) + 1))
        for (line in 1..2) {
            val x = 12 * dp
            val column = (laidOut.getLineTop(line).toInt() until laidOut.getLineBottom(line).toInt()).map { color(x, it.toFloat()) }
            assertTrue("Line $line has the fill", Color.Cyan in column)
            assertTrue("Line $line has the darker line under the fill", column.indexOf(Color.Blue) > column.indexOf(Color.Cyan))
        }
    }
}
