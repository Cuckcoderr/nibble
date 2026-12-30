package dev.readonmob.reader.text

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderOverlayStateJvmTest {
    @Test
    fun `an open Look up panel comes back`() {
        val state = ReaderOverlayState().apply { lookUp(ReaderLookup("whale", 12, 13)) }
        val saved = requireNotNull(with(ReaderOverlayState.Saver) { SaverScope { true }.save(state) })
        val back = requireNotNull(ReaderOverlayState.Saver.restore(saved))
        assertEquals(ReaderOverlay.LOOKUP, back.open)
        assertEquals(ReaderLookup("whale", 12, 13), back.lookup)
    }

    /** Android keeps what an older version saved. It had the ID of a note to send as its third value. */
    @Test
    fun `a panel saved by an older version stays closed and does not stop the app`() {
        assertNull(ReaderOverlayState.Saver.restore(listOf("LOOKUP", null, null, "whale", 12, 13)))
    }
}
