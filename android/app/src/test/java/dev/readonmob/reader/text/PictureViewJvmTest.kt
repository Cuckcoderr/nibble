package dev.readonmob.reader.text

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

class PictureViewJvmTest {
    private val room = Size(1000f, 2000f)
    private val fitted = Size(1000f, 500f)

    @Test
    fun theSizeStaysBetweenOneAndFourAndThePictureLeavesNoGap() {
        val twice = PictureView().changed(2f, focus = Offset.Zero, pan = Offset(900f, 300f), fitted, room)
        // 2000 wide in 1000 can move 500 either way. 1000 high in 2000 stays in the middle.
        assertEquals(PictureView(2f, Offset(500f, 0f)), twice)
        assertEquals(4f, twice.changed(9f, Offset.Zero, Offset.Zero, fitted, room).scale)
        assertEquals(PictureView(), twice.changed(0.1f, Offset.Zero, Offset.Zero, fitted, room))
    }

    @Test
    fun thePointUnderTheFingersStaysUnderThem() {
        val view = PictureView().changed(2f, focus = Offset(200f, 0f), pan = Offset.Zero, fitted, room)
        assertEquals(Offset(-200f, 0f), view.offset)
    }
}
