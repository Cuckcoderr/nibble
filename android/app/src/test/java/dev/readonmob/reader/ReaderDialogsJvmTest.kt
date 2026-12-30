package dev.readonmob.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderDialogsJvmTest {
    @Test
    fun aDialogKeepsAnEdgeAtTheSidesAndStaysAsWideAsOnAStandardPhone() {
        assertEquals(320f, dialogWidth(390f), 0f)
        assertEquals(320f, dialogWidth(800f), 0f)
        assertEquals(312f, dialogWidth(360f), 0f)
        assertEquals(280f, dialogWidth(328f), 0f)
        // Too narrow for both edges, so the phone's own window decides as before.
        assertEquals(320f, dialogWidth(320f), 0f)
    }

    @Test
    fun aDialogKeepsAnEdgeAboveAndBelowButNeverAtTheCostOfItsButtons() {
        assertEquals(312f, dialogHeight(360f), 0f)
        assertEquals(796f, dialogHeight(844f), 0f)
        // With the keyboard open on a phone on its side there is little room.
        assertEquals(240f, dialogHeight(260f), 0f)
        assertEquals(130f, dialogHeight(130f), 0f)
    }
}
