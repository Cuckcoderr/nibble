package dev.readonmob.reader.notes

import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.NotePaperTone
import dev.readonmob.reader.data.WritingDraftKind
import dev.readonmob.reader.data.WritingDraftPayload
import dev.readonmob.reader.data.WritingDraftRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteEditorSessionJvmTest {
    @Test
    fun aNewNoteWithoutWordsKeepsNoDraft() {
        val empty = NoteEditorSessionState.fromNew(ReaderNoteRequest(bookA, 10, 10, ""))
        assertFalse(empty.keepsADraft)
        assertFalse("A star alone", empty.withStarred(true).keepsADraft)
        assertFalse("A category alone", empty.withCategory("cat-2").withBody("  ").keepsADraft)
        assertTrue("One word", empty.withStarred(true).withBody("Sea").keepsADraft)

        val chosen = NoteEditorSessionState.fromNew(ReaderNoteRequest(bookA, 10, 20, "Chosen words"))
        assertFalse(chosen.keepsADraft)
        assertTrue("A star on chosen words can be saved", chosen.withStarred(true).keepsADraft)

        val saved = NoteEntity(noteId1, bookA, 10, 20, null, "Sea", createdAtMillis = 1L, updatedAtMillis = 2L)
        val emptied = NoteEditorSessionState.fromExisting(ReaderNoteRequest(bookA, 10, 20, "", noteId = noteId1), saved).withBody("")
        assertTrue("A saved note that was emptied", emptied.keepsADraft)
    }


    private val bookA = "a".repeat(64)
    private val bookB = "b".repeat(64)
    private val noteId1 = "11111111-1111-1111-1111-111111111111"
    private val hlId1 = "22222222-2222-2222-2222-222222222222"
    private val hlId2 = "33333333-3333-3333-3333-333333333333"

    @Test
    fun matchesRecoverableDraftByExactSourceWordBoundsAndHighlightContextWithoutMixing() {
        val draftEarly = WritingDraftRecord(
            id = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
            kind = WritingDraftKind.NOTE,
            targetId = null,
            updatedAtMillis = 100L,
            baseRevisionMillis = null,
            payload = WritingDraftPayload.NoteDraft(
                bookId = bookA,
                startWord = 10,
                endWordExclusive = 20,
                excerpt = "Early passage",
                body = "Private thought on chapter 1",
                categoryId = null,
                starred = false,
                isQuote = false,
                paperTone = NotePaperTone.BUTTER.id,
            ),
        )
        val draftLater = WritingDraftRecord(
            id = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
            kind = WritingDraftKind.NOTE,
            targetId = null,
            updatedAtMillis = 200L,
            baseRevisionMillis = null,
            payload = WritingDraftPayload.NoteDraft(
                bookId = bookA,
                startWord = 50,
                endWordExclusive = 65,
                excerpt = "Later passage",
                body = "Private thought on chapter 2",
                categoryId = null,
                starred = false,
                isQuote = false,
                paperTone = NotePaperTone.MINT.id,
            ),
        )
        val draftLinkedHighlight = WritingDraftRecord(
            id = "cccccccc-cccc-cccc-cccc-cccccccccccc",
            kind = WritingDraftKind.NOTE,
            targetId = null,
            updatedAtMillis = 300L,
            baseRevisionMillis = null,
            payload = WritingDraftPayload.NoteDraft(
                bookId = bookA,
                startWord = 50,
                endWordExclusive = 65,
                excerpt = "Highlighted phrase",
                body = "Private thought on highlight",
                categoryId = null,
                starred = false,
                isQuote = false,
                paperTone = NotePaperTone.POWDER.id,
                linkedHighlightIds = listOf(hlId1),
            ),
        )
        val draftEditExisting = WritingDraftRecord(
            id = "dddddddd-dddd-dddd-dddd-dddddddddddd",
            kind = WritingDraftKind.NOTE,
            targetId = noteId1,
            updatedAtMillis = 400L,
            baseRevisionMillis = 150L,
            payload = WritingDraftPayload.NoteDraft(
                bookId = bookA,
                startWord = 10,
                endWordExclusive = 20,
                excerpt = "Edited excerpt",
                body = "Updated existing note draft",
                categoryId = null,
                starred = true,
                isQuote = false,
                paperTone = NotePaperTone.LAVENDER.id,
            ),
        )
        val allDrafts = listOf(draftEditExisting, draftLinkedHighlight, draftLater, draftEarly)

        // New note at (10, 20) gets draftEarly — never draftLater or draftEditExisting.
        assertEquals(
            draftEarly,
            findMatchingRecoverableNoteDraft(
                drafts = allDrafts,
                request = ReaderNoteRequest(bookA, 10, 20, "Early passage"),
            ),
        )

        // New note at (50, 65) without highlight gets draftLater — never draftLinkedHighlight.
        assertEquals(
            draftLater,
            findMatchingRecoverableNoteDraft(
                drafts = allDrafts,
                request = ReaderNoteRequest(bookA, 50, 65, "Later passage"),
            ),
        )

        // New note at (50, 65) for hlId1 gets draftLinkedHighlight.
        assertEquals(
            draftLinkedHighlight,
            findMatchingRecoverableNoteDraft(
                drafts = allDrafts,
                request = ReaderNoteRequest(bookA, 50, 65, "Highlighted phrase", highlightId = hlId1),
            ),
        )

        // New note at (50, 65) for a DIFFERENT highlight hlId2 gets null (never leaks hlId1 draft!).
        assertNull(
            findMatchingRecoverableNoteDraft(
                drafts = allDrafts,
                request = ReaderNoteRequest(bookA, 50, 65, "Other highlight", highlightId = hlId2),
            ),
        )

        // New note at an unrelated passage in same book gets null.
        assertNull(
            findMatchingRecoverableNoteDraft(
                drafts = allDrafts,
                request = ReaderNoteRequest(bookA, 90, 105, "Chapter 3"),
            ),
        )

        // New note in another book gets null.
        assertNull(
            findMatchingRecoverableNoteDraft(
                drafts = allDrafts,
                request = ReaderNoteRequest(bookB, 10, 20, "Book B"),
            ),
        )

        // Editing existing noteId1 gets ONLY draftEditExisting.
        assertEquals(
            draftEditExisting,
            findMatchingRecoverableNoteDraft(
                drafts = allDrafts,
                request = ReaderNoteRequest(bookA, 10, 20, "Early passage", noteId = noteId1),
            ),
        )
    }

    @Test
    fun preservesOriginalSourceBoundsPaperIndependenceAndRevisionAcrossEdits() {
        val existing = NoteEntity(
            id = noteId1,
            bookId = bookA,
            startWord = 42,
            endWordExclusive = 55,
            excerpt = "Original selected passage",
            body = "Initial note",
            createdAtMillis = 1_000L,
            updatedAtMillis = 1_500L,
            categoryId = "cat-1",
            starred = false,
            isQuote = false,
            paperTone = NotePaperTone.MINT.id,
        )
        val request = ReaderNoteRequest(
            bookId = bookA,
            startWord = 42,
            endWordExclusive = 55,
            initialExcerpt = "Original selected passage",
            noteId = noteId1,
            highlightId = hlId1,
        )
        val initial = NoteEditorSessionState.fromExisting(
            request = request,
            existing = existing,
            existingLinkedHighlightIds = listOf(hlId2),
        )

        assertFalse(initial.hasMeaningfulChanges)
        assertEquals(1_500L, initial.baseRevisionMillis)
        assertEquals(listOf(hlId2, hlId1), initial.linkedHighlightIds)
        assertEquals(NotePaperTone.MINT.id, initial.paperTone)

        // Changing excerpt and category keeps original word bounds AND keeps explicit Mint paper tone.
        val edited = initial
            .withExcerpt("Shortened quote only")
            .withCategory("cat-2")
            .withBody("Refined thought")
        assertTrue(edited.hasMeaningfulChanges)
        assertEquals(42, edited.startWord)
        assertEquals(55, edited.endWordExclusive)
        assertEquals(NotePaperTone.MINT.id, edited.paperTone)
        assertEquals("cat-2", edited.categoryId)

        val saveReq = edited.toNoteSaveRequest(
            fallbackNoteId = "99999999-9999-9999-9999-999999999999",
            nowMillis = 2_000L,
        )
        assertEquals(noteId1, saveReq.noteId)
        assertEquals(42, saveReq.startWord)
        assertEquals(55, saveReq.endWordExclusive)
        assertEquals(1_500L, saveReq.expectedBaseRevisionMillis)
        assertEquals("Shortened quote only", saveReq.excerpt)
        assertEquals("Refined thought", saveReq.body)
        assertEquals(NotePaperTone.MINT.id, saveReq.paperTone)
        assertEquals(listOf(hlId2, hlId1), saveReq.linkedHighlightIds)
    }

    @Test
    fun loadsOutsideWordsIntoTheFieldOnlyForADraftTheReaderResumes() {
        val draft = WritingDraftRecord(
            id = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
            kind = WritingDraftKind.NOTE,
            targetId = null,
            updatedAtMillis = 100L,
            baseRevisionMillis = null,
            payload = WritingDraftPayload.NoteDraft(
                bookId = bookA, startWord = 10, endWordExclusive = 20, excerpt = "Passage", body = "Half a thought",
                categoryId = null, starred = true, isQuote = false, paperTone = NotePaperTone.BUTTER.id,
            ),
        )
        val opened = NoteEditorSessionState.fromNew(ReaderNoteRequest(bookA, 10, 20, "Passage"), draft)

        assertEquals(0, opened.withBody("A").withExcerpt("B").withStarred(true).textsLoaded)
        assertEquals(1, opened.applyRecoverableDraft().textsLoaded)

        val another = opened.writingInto(hlId1)
        assertEquals(hlId1, another.draftId)
        assertEquals(draft, another.recoverableDraft)
        assertEquals("", another.body)

        val own = opened.writingInto(draft.id)
        assertEquals(draft.id, own.draftId)
        assertEquals(100L, own.draftUpdatedAtMillis)
        assertNull(own.recoverableDraft)
        assertEquals("Half a thought", own.body)
        assertTrue(own.starred)
        assertEquals(0, own.textsLoaded)
    }

    @Test
    fun roundTripsReaderNoteRequestThroughCodecForSaveableState() {
        val original = ReaderNoteRequest(
            bookId = bookA,
            startWord = 12,
            endWordExclusive = 28,
            initialExcerpt = "Line one;\nLine two: \"quoted\"",
            initialIsQuote = true,
            noteId = noteId1,
            highlightId = hlId1,
            categoryId = "sea",
        )
        val encoded = ReaderNoteRequestCodec.encode(original)
        val decoded = ReaderNoteRequestCodec.decode(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun aRequestWrittenByTheLastVersionStillLoads() {
        val request = ReaderNoteRequest("book", 1, 3, "silver lantern", marksWords = true)
        assertEquals(request, ReaderNoteRequestCodec.decode("2;4:book;1;3;14:silver lantern;0;-1;-1;1;"))
    }
}
