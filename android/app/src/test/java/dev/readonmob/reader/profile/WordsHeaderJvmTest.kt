package dev.readonmob.reader.profile

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WordsHeaderJvmTest {
    @Test
    fun theTitleStaysBesideFindWhileItKeepsEightDp() {
        assertTrue(titleFitsBeside(360.dp, title = 200.dp, find = 34.dp))
        assertFalse(titleFitsBeside(360.dp, title = 201.dp, find = 34.dp))
        assertTrue("A wide Find takes more room", titleFitsBeside(360.dp, title = 178.dp, find = 59.dp))
        assertFalse(titleFitsBeside(360.dp, title = 179.dp, find = 59.dp))
    }
}
