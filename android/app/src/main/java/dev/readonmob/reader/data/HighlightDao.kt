package dev.readonmob.reader.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
abstract class HighlightDao {
    @Query(
        """
        SELECT * FROM highlights
        WHERE bookId = :bookId
        ORDER BY startChapterIndex, startBlockIndex, startCharOffset, endChapterIndex, endBlockIndex, endCharOffset, id
        """,
    )
    abstract fun observeForBook(bookId: String): Flow<List<HighlightEntity>>

    @Query(
        """
        SELECT * FROM highlights
        ORDER BY updatedAtMillis DESC, createdAtMillis DESC, id
        """,
    )
    abstract fun observeAll(): Flow<List<HighlightEntity>>

    @Query(
        """
        SELECT * FROM highlights
        ORDER BY bookId, startChapterIndex, startBlockIndex, startCharOffset, id
        """,
    )
    abstract suspend fun all(): List<HighlightEntity>

    @Query(
        """
        SELECT * FROM highlights
        WHERE bookId = :bookId
        ORDER BY startChapterIndex, startBlockIndex, startCharOffset, endChapterIndex, endBlockIndex, endCharOffset, id
        """,
    )
    abstract suspend fun forBook(bookId: String): List<HighlightEntity>

    @Query("SELECT * FROM highlights WHERE id = :highlightId")
    abstract suspend fun byId(highlightId: String): HighlightEntity?

    @Query("SELECT * FROM highlights WHERE id IN (:ids)")
    abstract suspend fun byIds(ids: List<String>): List<HighlightEntity>

    @Query("SELECT * FROM highlights WHERE noteId = :noteId ORDER BY startChapterIndex, startBlockIndex, startCharOffset, id")
    abstract suspend fun forNote(noteId: String): List<HighlightEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsert(highlight: HighlightEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertAll(highlights: List<HighlightEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertIgnore(highlight: HighlightEntity)

    @Query("DELETE FROM highlights WHERE id = :highlightId")
    abstract suspend fun deleteById(highlightId: String)

    @Query("DELETE FROM highlights WHERE id IN (:ids)")
    abstract suspend fun deleteByIds(ids: List<String>)

    @Query("UPDATE highlights SET noteId = :noteId, updatedAtMillis = :updatedAtMillis WHERE id = :highlightId")
    abstract suspend fun updateNoteLink(highlightId: String, noteId: String?, updatedAtMillis: Long)

    @Query("UPDATE highlights SET noteId = :noteId WHERE id IN (:highlightIds) AND bookId = :bookId")
    abstract suspend fun reattachNoteLink(highlightIds: List<String>, bookId: String, noteId: String)

    @Query(
        """
        UPDATE notes
        SET startWord = :startWord,
            endWordExclusive = :endWordExclusive,
            excerpt = :excerpt,
            body = :body,
            updatedAtMillis = :updatedAtMillis,
            categoryId = :categoryId,
            starred = :starred,
            isQuote = :isQuote,
            paperTone = :paperTone
        WHERE id = :id
        """,
    )
    abstract suspend fun updateNoteInPlace(
        id: String,
        startWord: Int,
        endWordExclusive: Int,
        excerpt: String?,
        body: String,
        updatedAtMillis: Long,
        categoryId: String?,
        starred: Boolean,
        isQuote: Boolean,
        paperTone: String?,
    ): Int

    @Query("SELECT id FROM journal_entries WHERE noteId = :noteId")
    abstract suspend fun journalEntryIdsForNote(noteId: String): List<String>

    @Query("UPDATE journal_entries SET noteId = :noteId WHERE id IN (:entryIds)")
    abstract suspend fun reattachJournalEntriesToNote(entryIds: List<String>, noteId: String)

    @Query("SELECT * FROM journal_entries WHERE id = :entryId")
    abstract suspend fun journalEntryById(entryId: String): JournalEntryEntity?

    @androidx.room.Update
    abstract suspend fun updateJournalEntry(entry: JournalEntryEntity)

    @Query(
        """
        UPDATE journal_entries
        SET sectionId = :sectionId,
            noteId = :noteId,
            bookId = :bookId,
            startWord = :startWord,
            excerpt = :excerpt,
            reflection = :reflection,
            updatedAtMillis = :updatedAtMillis
        WHERE id = :id
        """,
    )
    abstract suspend fun updateJournalEntryInPlace(
        id: String,
        sectionId: String,
        noteId: String?,
        bookId: String?,
        startWord: Int?,
        excerpt: String?,
        reflection: String,
        updatedAtMillis: Long,
    ): Int
}
