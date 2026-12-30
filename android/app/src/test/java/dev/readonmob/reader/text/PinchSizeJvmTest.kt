package dev.readonmob.reader.text

import org.junit.Assert.assertEquals
import org.junit.Test

class PinchSizeJvmTest {
    @Test
    fun thePinchHasTheStepsAndTheLimitsOfReadingSettings() {
        assertEquals(23, pinchedSize(23, 1.01f))
        assertEquals(24, pinchedSize(23, 1.04f))
        assertEquals(35, pinchedSize(23, 1.5f))
        assertEquals(36, pinchedSize(23, 4f))
        assertEquals(16, pinchedSize(23, 0.2f))
    }
}
