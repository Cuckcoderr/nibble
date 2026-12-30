package dev.readonmob.reader.notes

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.data.HighlightMarker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class NoteWithMarkTest : NoteWithMarkFixture() {
    @Test
    fun aNoteOnChosenWordsBringsItsMarkAndASecondNoteLeavesThatLinkAlone() {
        write("First thought") { press("Habits") }
        val note = notes().single()
        val mark = stored().single()
        assertEquals(note.id to HighlightMarker.SAGE.id, mark.noteId to mark.markerId)
        assertEquals(1 to 3, mark.startWord to mark.endWordExclusive)

        write("Second thought") { press("Habits") }
        assertEquals(setOf("First thought", "Second thought"), notes().map { it.body }.toSet())
        assertEquals("The mark belongs to the first note", note.id, stored().single().noteId)
    }

    /** TalkBack reads what nothing else covers, so this asks Android and not the layout. A narrow window wraps the choices. */
    @Test
    fun talkBackGetsAllOfEveryChoice() {
        showQuestion(width = 360.dp, height = 380.dp, textScale = 1f, leftHanded = false)
        val least = 47.5f * context.resources.displayMetrics.density
        choices.forEach { label ->
            ui.waitUntil(5_000) { readAloud(label) != null }
            val bounds = Rect().also { requireNotNull(readAloud(label)).getBoundsInScreen(it) }
            assertTrue("$label is read as ${bounds.width()} by ${bounds.height()} pixels, not $least", bounds.width() >= least && bounds.height() >= least)
        }
    }

    /** The button that carries [label], as TalkBack gets it. */
    private fun readAloud(label: String): AccessibilityNodeInfo? {
        val open = ArrayDeque(listOfNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow))
        while (open.isNotEmpty()) {
            val next = open.removeFirst()
            if (next.text?.toString() == label) return generateSequence(next) { it.parent }.firstOrNull { it.isClickable }
            repeat(next.childCount) { index -> next.getChild(index)?.let(open::add) }
        }
        return null
    }
}
