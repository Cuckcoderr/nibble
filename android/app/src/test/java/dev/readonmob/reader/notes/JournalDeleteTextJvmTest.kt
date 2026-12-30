package dev.readonmob.reader.notes

import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class JournalDeleteTextJvmTest {
    /** The title above the sentence already names the book. */
    @Test
    fun theSentenceForAnEmptyBookDoesNotRepeatTheTitle() =
        assertEquals("It has no entries.", RuntimeEnvironment.getApplication().getString(R.string.journal_delete_empty_book))
}
