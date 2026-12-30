package dev.readonmob.reader.data

import androidx.room.withTransaction
import java.util.UUID

internal class JournalStore(private val db: ReaderDatabase) {
    private val dao = db.readerDao()
    private val entries = db.highlightDao()
    private val annotations = AnnotationStore(db)

    suspend fun removeSection(id: String, destination: String?, expectedCount: Int) = db.withTransaction {
        val rows = dao.journalEntries(id)
        check(rows.size == expectedCount)
        if (destination != null) {
            require(destination != id && dao.journalSections().any { it.id == destination })
            val first = (dao.journalEntries(destination).maxOfOrNull { it.position } ?: -1) + 1
            rows.forEachIndexed { index, entry ->
                entries.updateJournalEntry(entry.copy(sectionId = destination, position = first + index))
            }
        }
        dao.deleteJournalSection(id)
    }

    /** Gives back what it deleted, for [restoreEntry]. */
    suspend fun deleteEntry(id: String): JournalEntryEntity? = db.withTransaction {
        entries.journalEntryById(id)?.also { dao.deleteJournalEntry(id) }
    }

    /** The same entry at its old place. A note or book that has gone since leaves the entry without that link. */
    suspend fun restoreEntry(entry: JournalEntryEntity): Boolean = db.withTransaction {
        if (entries.journalEntryById(entry.id) != null || dao.journalSections().none { it.id == entry.sectionId }) return@withTransaction false
        val note = entry.noteId?.takeIf { dao.note(it) != null }
        val book = entry.bookId?.takeIf { dao.book(it) != null }
        dao.insertJournalEntryIgnore(entry.copy(noteId = note, bookId = book, startWord = entry.startWord.takeIf { book != null }))
        true
    }

    suspend fun commit(
        record: WritingDraftRecord,
        defaultTitle: String,
        now: Long = System.currentTimeMillis(),
    ): JournalEntryEntity? = db.withTransaction {
        val input = record.payload as WritingDraftPayload.JournalDraft
        val previous = record.targetId?.let { entries.journalEntryById(it) }
        if (record.targetId != null && (previous == null || previous.updatedAtMillis != record.baseRevisionMillis ||
                previous.sectionId != input.sectionId)
        ) return@withTransaction null
        val sections = dao.journalSections()
        val section = if (input.sectionId.isEmpty()) {
            if (sections.isNotEmpty()) return@withTransaction null
            db.createJournalBook(defaultTitle, now).id
        } else {
            if (sections.none { it.id == input.sectionId }) return@withTransaction null
            input.sectionId
        }
        val book = input.bookId?.let { dao.book(it) }
        val note = input.noteId?.let { dao.note(it) }?.takeIf { it.bookId == book?.id }
        val result = annotations.saveJournalEntry(
            JournalEntrySaveRequest(
                entryId = record.targetId ?: UUID.randomUUID().toString(),
                sectionId = section,
                noteId = note?.id,
                bookId = book?.id,
                startWord = input.startWord.takeIf { book != null },
                excerpt = input.excerpt,
                reflection = input.reflection,
                draftIdToClear = record.id,
                expectedBaseRevisionMillis = record.baseRevisionMillis,
                nowMillis = now,
            ),
        )
        // Roll back the provisional section too if validation failed.
        check(result is JournalEntrySaveResult.Saved)
        result.entry
    }
}
