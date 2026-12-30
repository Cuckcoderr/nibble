package dev.readonmob.reader.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import java.util.UUID
import kotlinx.coroutines.flow.Flow

@Dao
abstract class ReaderDao {
    @Query("SELECT * FROM books ORDER BY importedAtMillis DESC, id")
    abstract fun observeBooks(): Flow<List<BookEntity>>

    @Query("SELECT * FROM books ORDER BY importedAtMillis DESC, id")
    abstract suspend fun allBooks(): List<BookEntity>

    @Query(
        """
        SELECT books.*,
            (SELECT COUNT(*) FROM reading_runs WHERE bookId = books.id AND finishedAtMillis IS NOT NULL) AS finishedRunCount,
            EXISTS(SELECT 1 FROM reading_runs WHERE bookId = books.id AND finishedAtMillis IS NULL) AS hasActiveRun,
            (SELECT MIN(finishedAtMillis) FROM reading_runs WHERE bookId = books.id AND finishedAtMillis IS NOT NULL) AS firstFinishedAtMillis,
            (SELECT resumeWord FROM reading_runs WHERE bookId = books.id AND finishedAtMillis IS NULL ORDER BY startedAtMillis DESC, id DESC LIMIT 1) AS activeResumeWord,
            (SELECT MAX(startedAtMillis) FROM reading_runs WHERE bookId = books.id AND finishedAtMillis IS NULL) AS activeStartedAtMillis
        FROM books
        ORDER BY importedAtMillis DESC, id
        """,
    )
    abstract fun observeLibraryBooks(): Flow<List<LibraryBookItem>>

    @Query("SELECT * FROM books WHERE id = :id")
    abstract suspend fun book(id: String): BookEntity?

    @Query("SELECT id FROM books")
    abstract suspend fun bookIds(): List<String>

    @Query("SELECT * FROM reading_runs WHERE bookId = :bookId ORDER BY startedAtMillis, id")
    abstract suspend fun readingRuns(bookId: String): List<ReadingRunEntity>

    @Query("SELECT * FROM reading_runs ORDER BY startedAtMillis, id")
    abstract suspend fun allReadingRuns(): List<ReadingRunEntity>

    @Query("SELECT * FROM reading_runs WHERE id = :runId")
    abstract suspend fun readingRun(runId: String): ReadingRunEntity?

    @Query("SELECT * FROM read_word_ranges WHERE runId = :runId ORDER BY startWord")
    abstract suspend fun wordCredit(runId: String): List<ReadWordRangeEntity>

    @Query("SELECT * FROM read_word_ranges ORDER BY runId, startWord")
    abstract suspend fun allWordCredit(): List<ReadWordRangeEntity>

    @Query("SELECT COALESCE(SUM(endWordExclusive - startWord), 0) FROM read_word_ranges WHERE runId = :runId")
    abstract suspend fun creditedWordCount(runId: String): Int

    @Query("SELECT * FROM notes WHERE bookId = :bookId ORDER BY createdAtMillis, id")
    abstract suspend fun notes(bookId: String): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE bookId = :bookId ORDER BY createdAtMillis, id")
    abstract fun observeNotes(bookId: String): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes ORDER BY updatedAtMillis DESC, id")
    abstract fun observeAllNotes(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes ORDER BY updatedAtMillis DESC, id")
    abstract suspend fun allNotes(): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE id = :noteId")
    abstract suspend fun note(noteId: String): NoteEntity?

    @Query("SELECT * FROM note_categories ORDER BY createdAtMillis, id")
    abstract fun observeNoteCategories(): Flow<List<NoteCategoryEntity>>

    @Query("SELECT * FROM note_categories ORDER BY createdAtMillis, id")
    abstract suspend fun noteCategories(): List<NoteCategoryEntity>

    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId ORDER BY wordOffset, createdAtMillis, id")
    abstract fun observeBookmarks(bookId: String): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId ORDER BY wordOffset, createdAtMillis, id")
    abstract suspend fun bookmarks(bookId: String): List<BookmarkEntity>

    @Query("SELECT * FROM bookmarks ORDER BY bookId, wordOffset, createdAtMillis, id")
    abstract suspend fun allBookmarks(): List<BookmarkEntity>

    @Query("SELECT * FROM shelves ORDER BY position, createdAtMillis, id")
    abstract fun observeShelves(): Flow<List<ShelfEntity>>

    @Query("SELECT * FROM shelves ORDER BY position, createdAtMillis, id")
    abstract suspend fun shelves(): List<ShelfEntity>

    @Query("SELECT * FROM shelf_books ORDER BY shelfId, position, bookId")
    abstract fun observeShelfBooks(): Flow<List<ShelfBookEntity>>

    @Query("SELECT * FROM shelf_books ORDER BY shelfId, position, bookId")
    abstract suspend fun allShelfBooks(): List<ShelfBookEntity>

    @Query("SELECT * FROM shelf_books WHERE shelfId = :shelfId ORDER BY position, bookId")
    abstract suspend fun shelfBooks(shelfId: String): List<ShelfBookEntity>

    @Query("SELECT shelfId FROM shelf_books WHERE bookId = :bookId")
    abstract suspend fun shelfIdsForBook(bookId: String): List<String>

    @Query("SELECT * FROM journal_sections ORDER BY position, createdAtMillis, id")
    abstract fun observeJournalSections(): Flow<List<JournalSectionEntity>>

    @Query("SELECT * FROM journal_sections ORDER BY position, createdAtMillis, id")
    abstract suspend fun journalSections(): List<JournalSectionEntity>

    @Query("SELECT * FROM journal_entries ORDER BY sectionId, position, createdAtMillis, id")
    abstract fun observeJournalEntries(): Flow<List<JournalEntryEntity>>

    @Query("SELECT * FROM journal_entries ORDER BY sectionId, position, createdAtMillis, id")
    abstract suspend fun allJournalEntries(): List<JournalEntryEntity>

    @Query("SELECT * FROM journal_entries WHERE sectionId = :sectionId ORDER BY position, createdAtMillis, id")
    abstract suspend fun journalEntries(sectionId: String): List<JournalEntryEntity>

    @Query("SELECT * FROM vocabulary ORDER BY createdAtMillis DESC, id")
    abstract fun observeVocabulary(): Flow<List<VocabularyEntity>>

    @Query("SELECT * FROM vocabulary WHERE bookId = :bookId ORDER BY word COLLATE NOCASE, id")
    abstract fun observeVocabulary(bookId: String): Flow<List<VocabularyEntity>>

    @Query("SELECT * FROM highlights WHERE bookId = :bookId ORDER BY startWord, id")
    abstract fun observeHighlights(bookId: String): Flow<List<HighlightEntity>>

    @Query("SELECT * FROM journal_entries WHERE bookId = :bookId ORDER BY createdAtMillis, id")
    abstract fun observeJournalEntries(bookId: String): Flow<List<JournalEntryEntity>>

    @Query("SELECT * FROM vocabulary ORDER BY createdAtMillis DESC, id")
    abstract suspend fun allVocabulary(): List<VocabularyEntity>

    @Query("SELECT * FROM reading_activity_days ORDER BY dayEpoch")
    abstract suspend fun allReadingActivityDays(): List<ReadingActivityDayEntity>

    suspend fun addBook(book: BookEntity) {
        require(book.id.matches(sha256Pattern)) { "Book ID must be a lowercase SHA-256 digest." }
        require(book.wordCount > 0) { "A book needs readable words." }
        insertBook(book)
    }

    @Transaction
    open suspend fun addRun(run: ReadingRunEntity) {
        require(run.id.matches(uuidPattern)) { "Reading run ID must be a lowercase UUID." }
        require(run.activeMillis >= 0) { "Active reading time cannot be negative." }
        require(run.finishedAtMillis == null || run.finishedAtMillis >= run.startedAtMillis) {
            "A reading run cannot finish before it starts."
        }
        val book = requireNotNull(book(run.bookId)) { "Unknown book." }
        requireResumeInBook(book, run.resumeWord)
        insertRun(run)
    }

    @Transaction
    open suspend fun markRunFinished(runId: String, finishedAtMillis: Long) {
        val target = requireNotNull(readingRun(runId)) { "Unknown reading run." }
        val siblings = readingRuns(target.bookId).filter { it.id != runId && it.finishedAtMillis == null }
        siblings.forEach { s -> wordCredit(s.id).forEach { mergeWordCredit(runId, it.startWord, it.endWordExclusive) } }
        val earliestStart = minOf(target.startedAtMillis, siblings.minOfOrNull { it.startedAtMillis } ?: target.startedAtMillis)
        updateFinishedRun(runId, minOf(earliestStart, finishedAtMillis), finishedAtMillis, target.activeMillis + siblings.sumOf { it.activeMillis })
        siblings.forEach { deleteRun(it.id) }
    }

    @Transaction
    open suspend fun addNote(note: NoteEntity) {
        validateNote(note)
        insertNote(note)
    }

    @Transaction
    open suspend fun updateNote(note: NoteEntity) {
        validateNote(note)
        replaceNote(note)
    }

    @Transaction
    open suspend fun toggleNoteStar(noteId: String, updatedAtMillis: Long) {
        val current = note(noteId) ?: return
        updateNoteStar(noteId, !current.starred, maxOf(updatedAtMillis, current.createdAtMillis))
    }

    @Query("DELETE FROM notes WHERE id = :noteId")
    abstract suspend fun deleteNote(noteId: String)

    @Transaction
    open suspend fun createNoteCategory(
        name: String,
        colorArgb: Long,
        createdAtMillis: Long = System.currentTimeMillis(),
        id: String = UUID.randomUUID().toString(),
    ): NoteCategoryEntity {
        val trimmed = name.trim()
        require(id.matches(uuidPattern) && trimmed.isNotEmpty()) { "Invalid category." }
        return NoteCategoryEntity(id, trimmed, colorArgb, createdAtMillis).also { insertNoteCategory(it) }
    }

    @Transaction
    open suspend fun addBookmark(bookmark: BookmarkEntity) {
        require(bookmark.id.matches(uuidPattern)) { "Bookmark ID must be a lowercase UUID." }
        val book = requireNotNull(book(bookmark.bookId)) { "Unknown book." }
        require(bookmark.wordOffset in 0 until book.wordCount) { "Bookmark word offset is outside the book." }
        insertBookmark(bookmark)
    }

    @Query("DELETE FROM bookmarks WHERE id = :bookmarkId")
    abstract suspend fun deleteBookmark(bookmarkId: String)

    @Transaction
    open suspend fun createShelf(
        name: String,
        createdAtMillis: Long = System.currentTimeMillis(),
        id: String = UUID.randomUUID().toString(),
    ): ShelfEntity {
        val trimmed = name.trim()
        require(id.matches(uuidPattern) && trimmed.isNotEmpty()) { "Invalid shelf." }
        return ShelfEntity(id, trimmed, shelves().size, createdAtMillis).also { insertShelf(it) }
    }

    @Transaction
    open suspend fun renameShelf(shelfId: String, name: String) {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "Shelf name cannot be blank." }
        updateShelfName(shelfId, trimmed)
    }

    @Transaction
    open suspend fun deleteShelf(shelfId: String) {
        removeShelf(shelfId)
        shelves().forEachIndexed { pos, s -> if (s.position != pos) updateShelfPosition(s.id, pos) }
    }

    @Transaction
    open suspend fun moveShelf(shelfId: String, direction: Int) {
        reorder(shelves(), { it.id == shelfId }, direction) { s, pos -> updateShelfPosition(s.id, pos) }
    }

    @Transaction
    open suspend fun setBookShelves(bookId: String, shelfIds: Set<String>) {
        requireNotNull(book(bookId)) { "Unknown book." }
        require(readingRuns(bookId).any { it.finishedAtMillis != null }) {
            "Only finished books can be assigned to named shelves."
        }
        val valid = shelves().mapTo(HashSet()) { it.id }
        val target = shelfIds.filterTo(HashSet()) { it in valid }
        val current = shelfIdsForBook(bookId).toSet()
        for (removed in current - target) {
            removeBookFromShelf(removed, bookId)
            shelfBooks(removed).forEachIndexed { pos, e -> if (e.position != pos) updateShelfBookPosition(removed, e.bookId, pos) }
        }
        for (added in target - current) {
            insertShelfBook(ShelfBookEntity(added, bookId, shelfBooks(added).size))
        }
    }

    @Transaction
    open suspend fun moveBookOnShelf(shelfId: String, bookId: String, direction: Int) {
        reorder(shelfBooks(shelfId), { it.bookId == bookId }, direction) { e, pos ->
            updateShelfBookPosition(shelfId, e.bookId, pos)
        }
    }

    @Transaction
    open suspend fun createJournalSection(
        title: String,
        createdAtMillis: Long = System.currentTimeMillis(),
        id: String = UUID.randomUUID().toString(),
    ): JournalSectionEntity {
        val trimmed = title.trim()
        require(id.matches(uuidPattern) && trimmed.isNotEmpty()) { "Invalid journal section." }
        return JournalSectionEntity(id, trimmed, journalSections().size, createdAtMillis).also { insertJournalSection(it) }
    }

    @Transaction
    open suspend fun renameJournalSection(sectionId: String, title: String) {
        val trimmed = title.trim()
        require(trimmed.isNotEmpty()) { "Journal section title cannot be blank." }
        updateJournalSectionTitle(sectionId, trimmed)
    }

    @Transaction
    open suspend fun deleteJournalSection(sectionId: String) {
        removeJournalSection(sectionId)
        journalSections().forEachIndexed { pos, s -> if (s.position != pos) updateJournalSectionPosition(s.id, pos) }
    }

    @Transaction
    open suspend fun moveJournalSection(sectionId: String, direction: Int) {
        reorder(journalSections(), { it.id == sectionId }, direction) { s, pos -> updateJournalSectionPosition(s.id, pos) }
    }

    @Transaction
    open suspend fun addJournalEntry(
        sectionId: String,
        reflection: String,
        noteId: String? = null,
        bookId: String? = null,
        startWord: Int? = null,
        excerpt: String? = null,
        createdAtMillis: Long = System.currentTimeMillis(),
        id: String = UUID.randomUUID().toString(),
    ): JournalEntryEntity {
        require(id.matches(uuidPattern)) { "Journal entry ID must be a lowercase UUID." }
        val cleanReflection = reflection.trim()
        val cleanExcerpt = excerpt?.trim()?.takeIf { it.isNotEmpty() }
        require(cleanReflection.isNotEmpty() || cleanExcerpt != null || noteId != null) { "A journal entry needs writing or a linked quote." }
        return JournalEntryEntity(
            id, sectionId, noteId, bookId, startWord, cleanExcerpt, cleanReflection,
            (journalEntries(sectionId).maxOfOrNull { it.position } ?: -1) + 1, createdAtMillis, createdAtMillis,
        ).also { insertJournalEntry(it) }
    }

    @Query("DELETE FROM journal_entries WHERE id = :entryId")
    abstract suspend fun deleteJournalEntry(entryId: String)

    @Query("UPDATE books SET bookplateId = :bookplateId, bookmarkDesignId = :bookmarkDesignId WHERE id = :bookId")
    abstract suspend fun updateBookCosmetics(bookId: String, bookplateId: String?, bookmarkDesignId: String?)

    @Transaction
    open suspend fun addVocabulary(entry: VocabularyEntity) {
        require(entry.id.matches(uuidPattern) && entry.word.isNotBlank() && entry.definition.isNotBlank()) {
            "Vocabulary needs a valid ID, word, and definition."
        }
        insertVocabulary(entry)
    }

    @Query("DELETE FROM vocabulary WHERE id = :id")
    abstract suspend fun deleteVocabulary(id: String)

    @Transaction
    open suspend fun recordReadingVisit(
        runId: String,
        creditedRanges: List<WordRangeInput>,
        activeDeltaMillis: Long,
        dayEpoch: Long,
    ): ReadingVisitCommit {
        require(activeDeltaMillis >= 0L) { "Active reading time cannot be negative." }
        if (creditedRanges.isEmpty() && activeDeltaMillis == 0L) return ReadingVisitCommit.EMPTY
        val book = requireNotNull(bookForRun(runId)) { "Unknown reading run." }
        val normalized = ReadingActivityRanges.normalizeAndValidate(creditedRanges, book.wordCount)
        val newlyCredited = normalized.sumOf { mergeWordCredit(runId, it.startWord, it.endWordExclusive) }
        if (activeDeltaMillis > 0L) incrementActiveMillis(runId, activeDeltaMillis)
        val qualifiedWords = normalized.sumOf { it.wordCount }
        if (qualifiedWords > 0) {
            upsertReadingActivityDay(ReadingActivityRanges.addDayActivity(readingActivityDay(dayEpoch), dayEpoch, activeDeltaMillis, qualifiedWords))
        }
        return ReadingActivityRanges.buildCommit(newlyCredited, activeDeltaMillis, qualifiedWords, dayEpoch)
    }

    @Transaction
    open suspend fun recordReadingActivity(dayEpoch: Long, activeMillis: Long, creditedWords: Int) {
        if (activeMillis <= 0L && creditedWords <= 0) return
        upsertReadingActivityDay(ReadingActivityRanges.addDayActivity(readingActivityDay(dayEpoch), dayEpoch, activeMillis, creditedWords))
    }

    @Transaction
    open suspend fun mergeReadingActivityDay(day: ReadingActivityDayEntity) {
        upsertReadingActivityDay(ReadingActivityRanges.mergeDayActivity(readingActivityDay(day.dayEpoch), day))
    }

    @Transaction
    open suspend fun saveResume(runId: String, resumeWord: Int) {
        val book = requireNotNull(bookForRun(runId)) { "Unknown reading run." }
        requireResumeInBook(book, resumeWord)
        updateResume(runId, resumeWord)
    }

    @Transaction
    open suspend fun addWordCredit(runId: String, startWord: Int, endWordExclusive: Int): Int {
        val book = requireNotNull(bookForRun(runId)) { "Unknown reading run." }
        ReadingActivityRanges.normalizeAndValidate(listOf(WordRangeInput(startWord, endWordExclusive)), book.wordCount)
        return mergeWordCredit(runId, startWord, endWordExclusive)
    }

    private suspend fun mergeWordCredit(runId: String, startWord: Int, endWordExclusive: Int): Int {
        val delta = ReadingActivityRanges.coalesceWithTouching(startWord, endWordExclusive, touchingWordRanges(runId, startWord, endWordExclusive))
        if (delta.newlyCredited == 0) return 0
        deleteTouchingWordRanges(runId, startWord, endWordExclusive)
        insertWordRange(ReadWordRangeEntity(runId, delta.mergedStart, delta.mergedEnd))
        return delta.newlyCredited
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun insertBookIgnore(book: BookEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun replaceRun(run: ReadingRunEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun insertShelfIgnore(shelf: ShelfEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun insertShelfBookIgnore(entry: ShelfBookEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun insertNoteCategoryIgnore(category: NoteCategoryEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun insertBookmarkIgnore(bookmark: BookmarkEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun insertJournalSectionIgnore(section: JournalSectionEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun insertJournalEntryIgnore(entry: JournalEntryEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun insertVocabularyIgnore(entry: VocabularyEntity)

    @Insert protected abstract suspend fun insertBook(book: BookEntity)
    @Insert protected abstract suspend fun insertRun(run: ReadingRunEntity)
    @Insert protected abstract suspend fun insertNote(note: NoteEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) protected abstract suspend fun replaceNote(note: NoteEntity)
    @Insert protected abstract suspend fun insertNoteCategory(category: NoteCategoryEntity)
    @Insert protected abstract suspend fun insertBookmark(bookmark: BookmarkEntity)
    @Insert protected abstract suspend fun insertShelf(shelf: ShelfEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) protected abstract suspend fun insertShelfBook(entry: ShelfBookEntity)
    @Insert protected abstract suspend fun insertJournalSection(section: JournalSectionEntity)
    @Insert protected abstract suspend fun insertJournalEntry(entry: JournalEntryEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) protected abstract suspend fun insertVocabulary(entry: VocabularyEntity)
    @Insert protected abstract suspend fun insertWordRange(range: ReadWordRangeEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) protected abstract suspend fun upsertReadingActivityDay(day: ReadingActivityDayEntity)

    @Query("SELECT books.* FROM books JOIN reading_runs ON books.id = reading_runs.bookId WHERE reading_runs.id = :runId")
    protected abstract suspend fun bookForRun(runId: String): BookEntity?

    @Query("UPDATE reading_runs SET resumeWord = :word WHERE id = :runId")
    protected abstract suspend fun updateResume(runId: String, word: Int)

    @Query("UPDATE reading_runs SET activeMillis = activeMillis + :deltaMillis WHERE id = :runId")
    protected abstract suspend fun incrementActiveMillis(runId: String, deltaMillis: Long)

    // A run that seems to start after its finish was started with a wrong clock.
    @Query("UPDATE reading_runs SET startedAtMillis = :startedAtMillis, finishedAtMillis = :finishedAtMillis, activeMillis = :activeMillis WHERE id = :runId")
    protected abstract suspend fun updateFinishedRun(runId: String, startedAtMillis: Long, finishedAtMillis: Long, activeMillis: Long)

    @Query("DELETE FROM reading_runs WHERE id = :runId")
    protected abstract suspend fun deleteRun(runId: String)

    @Query("UPDATE notes SET starred = :starred, updatedAtMillis = :updatedAtMillis WHERE id = :noteId")
    protected abstract suspend fun updateNoteStar(noteId: String, starred: Boolean, updatedAtMillis: Long)

    @Query("UPDATE shelves SET name = :name WHERE id = :shelfId")
    protected abstract suspend fun updateShelfName(shelfId: String, name: String)

    @Query("UPDATE shelves SET position = :position WHERE id = :shelfId")
    protected abstract suspend fun updateShelfPosition(shelfId: String, position: Int)

    @Query("DELETE FROM shelves WHERE id = :shelfId")
    protected abstract suspend fun removeShelf(shelfId: String)

    @Query("UPDATE shelf_books SET position = :position WHERE shelfId = :shelfId AND bookId = :bookId")
    protected abstract suspend fun updateShelfBookPosition(shelfId: String, bookId: String, position: Int)

    @Query("DELETE FROM shelf_books WHERE shelfId = :shelfId AND bookId = :bookId")
    protected abstract suspend fun removeBookFromShelf(shelfId: String, bookId: String)

    @Query("UPDATE journal_sections SET title = :title WHERE id = :sectionId")
    protected abstract suspend fun updateJournalSectionTitle(sectionId: String, title: String)

    @Query("UPDATE journal_sections SET position = :position WHERE id = :sectionId")
    protected abstract suspend fun updateJournalSectionPosition(sectionId: String, position: Int)

    @Query("DELETE FROM journal_sections WHERE id = :sectionId")
    protected abstract suspend fun removeJournalSection(sectionId: String)

    @Query("SELECT * FROM reading_activity_days WHERE dayEpoch = :dayEpoch")
    protected abstract suspend fun readingActivityDay(dayEpoch: Long): ReadingActivityDayEntity?

    @Query("SELECT * FROM read_word_ranges WHERE runId = :runId AND startWord <= :endWordExclusive AND endWordExclusive >= :startWord")
    protected abstract suspend fun touchingWordRanges(runId: String, startWord: Int, endWordExclusive: Int): List<ReadWordRangeEntity>

    @Query("DELETE FROM read_word_ranges WHERE runId = :runId AND startWord <= :endWordExclusive AND endWordExclusive >= :startWord")
    protected abstract suspend fun deleteTouchingWordRanges(runId: String, startWord: Int, endWordExclusive: Int)

    private suspend fun validateNote(note: NoteEntity) {
        require(note.id.matches(uuidPattern)) { "Note ID must be a lowercase UUID." }
        require(note.updatedAtMillis >= note.createdAtMillis) { "A note update must follow its creation." }
        val book = requireNotNull(book(note.bookId)) { "Unknown book." }
        require(note.startWord in 0..book.wordCount && note.endWordExclusive in note.startWord..book.wordCount) {
            "Note word range is outside the book."
        }
    }

    private suspend fun <T> reorder(
        items: List<T>,
        match: (T) -> Boolean,
        direction: Int,
        update: suspend (T, Int) -> Unit,
    ) {
        if (direction == 0) return
        val ordered = items.toMutableList()
        val index = ordered.indexOfFirst(match)
        val target = index + direction
        if (index < 0 || target !in ordered.indices) return
        ordered.add(target, ordered.removeAt(index))
        ordered.forEachIndexed { pos, item -> update(item, pos) }
    }

    private fun requireResumeInBook(book: BookEntity, word: Int?) {
        require(word == null || word in 0 until book.wordCount) { "Resume word is outside the book." }
    }

    private companion object {
        val sha256Pattern = Regex("[a-f0-9]{64}")
        val uuidPattern = Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")
    }
}
