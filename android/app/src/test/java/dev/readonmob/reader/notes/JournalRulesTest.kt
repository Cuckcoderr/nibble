package dev.readonmob.reader.notes

import org.junit.Assert.*
import org.junit.Test

class JournalRulesTest {
    @Test fun recoveryKeepsReversedSelectionAndRequiresANewDestinationForStaleEdits() {
        assertEquals(4 to 0, journalSelection("text", 100, -2))
        assertEquals(2 to 2, journalSelection("ok", null, null))
        assertTrue(needsJournalCopy(false, 5L, 6L))
        assertTrue(needsJournalCopy(false, 5L, null))
        assertTrue(needsJournalCopy(true, null, null))
        assertFalse(needsJournalCopy(false, 5L, 5L))
        assertFalse(needsJournalCopy(false, null, null))
    }
}
