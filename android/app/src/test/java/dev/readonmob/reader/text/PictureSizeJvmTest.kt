package dev.readonmob.reader.text

import androidx.compose.ui.unit.IntSize
import dev.readonmob.reader.epub.pictureSample
import org.junit.Assert.assertEquals
import org.junit.Test

class PictureSizeJvmTest {
    @Test
    fun aPictureKeepsItsShapeInsideTheRoomAndIsNeverBlownUp() {
        // Wide: the passage's width decides. Tall: 62% of the page decides.
        assertEquals(IntSize(1000, 667), pictureSize(1500, 1000, maxWidth = 1000f, maxHeight = 1200f, density = 3f))
        assertEquals(IntSize(800, 1200), pictureSize(2000, 3000, maxWidth = 1000f, maxHeight = 1200f, density = 3f))
        // At most one dp for each pixel of its own.
        assertEquals(IntSize(600, 450), pictureSize(200, 150, maxWidth = 1000f, maxHeight = 1200f, density = 3f))
    }

    @Test
    fun aPictureOfThePageIsReadForTheMostRoomItCanTake() {
        assertEquals(IntSize(1080, 1488), pictureRoom(IntSize(1080, 2400)))
        // A low window gives the picture more than that share.
        assertEquals(IntSize(2400, 1080), pictureRoom(IntSize(2400, 1080), low = true))
    }

    @Test
    fun aHugePictureIsReadSmallerThanThePhoneCanDraw() {
        assertEquals(8, pictureSample(8000, 6000, 1000, 750, mostPixels = 8_000_000L))
        assertEquals(1, pictureSample(1200, 900, 1000, 750, mostPixels = 8_000_000L))
        assertEquals(8, pictureSample(20_000, 300, 20_000, 300, mostPixels = 8_000_000L))
    }
}
