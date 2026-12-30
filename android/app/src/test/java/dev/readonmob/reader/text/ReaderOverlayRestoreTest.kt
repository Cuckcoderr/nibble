package dev.readonmob.reader.text

import androidx.compose.runtime.saveable.SaverScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.notes.ReaderNoteRequest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

private const val WORDS = "silver lantern"

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class ReaderOverlayRestoreTest {
    @Test
    fun aNoteOnChosenWordsStillBringsItsMarkWhenThePhoneTurns() {
        val open = ReaderOverlayState()
        open.write(ReaderNoteRequest("a".repeat(64), 1, 3, WORDS, marksWords = true))
        val saved = with(ReaderOverlayState.Saver) { SaverScope { true }.save(open) }
        assertEquals(open.noteRequest, ReaderOverlayState.Saver.restore(requireNotNull(saved))?.noteRequest)
    }
}
