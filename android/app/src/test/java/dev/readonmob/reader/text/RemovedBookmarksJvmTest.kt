package dev.readonmob.reader.text

import dev.readonmob.reader.data.BookmarkEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemovedBookmarksJvmTest {
    private fun bookmark(n: Int, word: Int, label: String? = "Line $n") =
        BookmarkEntity("$n".repeat(8) + "-1111-1111-1111-111111111111", "a".repeat(64), word, label, n * 1_000L)

    private val one = bookmark(1, 12)
    private val two = bookmark(2, 75)
    private val three = bookmark(3, 125, label = null)
    private fun RemovedBookmarks.seen(stored: List<BookmarkEntity>) = rows(stored).map { it.bookmark to it.removed }

    @Test
    fun aDeletedBookmarkKeepsItsRowUntilUndo() {
        val gone = RemovedBookmarks().remove(two)
        val expected = listOf(one to false, two to true, three to false)
        assertEquals("Before the database answers", expected, gone.seen(listOf(one, two, three)))
        assertEquals("After it answers", expected, gone.reconcile(listOf(one, three)).seen(listOf(one, three)))
        val back = gone.undo(two)
        assertEquals(listOf(one to false, two to false, three to false), back.seen(listOf(one, three)))
        assertTrue(back.reconcile(listOf(one, two, three)).restoring.isEmpty())
    }

    @Test
    fun anyRowCanBeUndoneFirst() {
        val gone = RemovedBookmarks().remove(one).remove(two).remove(three).reconcile(emptyList())
        assertEquals(listOf(one to true, two to true, three to true), gone.seen(emptyList()))
        assertEquals(listOf(one to false, two to true, three to true), gone.undo(one).seen(emptyList()))
        assertEquals(listOf(one to false, two to true, three to false), gone.undo(one).undo(three).seen(emptyList()))
    }

    @Test
    fun quickDeleteUndoDeleteIgnoresLateAnswers() {
        val gone = RemovedBookmarks().remove(one).undo(one).remove(one)
        for (late in listOf(listOf(two), listOf(one, two))) {
            assertEquals(listOf(one to true, two to false), gone.reconcile(late).seen(late))
        }
    }

    @Test
    fun rotationKeepsEveryField() {
        val state = RemovedBookmarks().remove(one).remove(three).undo(one)
        assertEquals(state, RemovedBookmarks.restore(state.save()))
        assertEquals(RemovedBookmarks(), RemovedBookmarks.restore(RemovedBookmarks().save()))
    }
}
