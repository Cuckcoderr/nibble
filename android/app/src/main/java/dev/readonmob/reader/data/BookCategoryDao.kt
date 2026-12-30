package dev.readonmob.reader.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
abstract class BookCategoryDao {
    @Query("SELECT * FROM book_categories WHERE bookId = :bookId ORDER BY position, createdAtMillis, id")
    abstract suspend fun forBook(bookId: String): List<BookCategoryEntity>

    @Query("SELECT * FROM book_categories WHERE bookId = :bookId ORDER BY position, createdAtMillis, id")
    abstract fun observeForBook(bookId: String): Flow<List<BookCategoryEntity>>

    @Query("SELECT * FROM book_categories ORDER BY bookId, position, createdAtMillis, id")
    abstract suspend fun all(): List<BookCategoryEntity>

    @Query("SELECT * FROM book_categories ORDER BY bookId, position, createdAtMillis, id")
    abstract fun observeAll(): Flow<List<BookCategoryEntity>>

    @Query("SELECT * FROM usual_categories ORDER BY position, id")
    abstract suspend fun usual(): List<UsualCategoryEntity>

    @Query("SELECT * FROM usual_categories ORDER BY position, id")
    abstract fun observeUsual(): Flow<List<UsualCategoryEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertIgnore(rows: List<BookCategoryEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertUsualIgnore(rows: List<UsualCategoryEntity>)

    @Query("UPDATE book_categories SET name = :name, colorId = :colorId, updatedAtMillis = :updatedAtMillis WHERE bookId = :bookId AND id = :id")
    abstract suspend fun update(bookId: String, id: String, name: String, colorId: String, updatedAtMillis: Long)

    @Query("UPDATE usual_categories SET name = :name, colorId = :colorId, updatedAtMillis = :updatedAtMillis WHERE id = :id")
    abstract suspend fun updateUsual(id: String, name: String, colorId: String, updatedAtMillis: Long)

    @Query("DELETE FROM book_categories WHERE bookId = :bookId AND id = :id")
    abstract suspend fun delete(bookId: String, id: String)

    @Query("UPDATE notes SET categoryId = :categoryId, paperTone = :paperTone, updatedAtMillis = :updatedAtMillis WHERE id = :noteId")
    abstract suspend fun setNoteCategory(noteId: String, categoryId: String?, paperTone: String?, updatedAtMillis: Long)

    @Query("UPDATE notes SET isQuote = :isQuote, updatedAtMillis = MAX(createdAtMillis, :updatedAtMillis) WHERE id = :noteId")
    abstract suspend fun setNoteQuote(noteId: String, isQuote: Boolean, updatedAtMillis: Long)

    @Query("SELECT name FROM note_categories UNION SELECT name FROM book_categories ORDER BY name")
    abstract suspend fun namesUsedBefore(): List<String>

    @Query("UPDATE highlights SET categoryId = :categoryId, markerId = :markerId, updatedAtMillis = :updatedAtMillis WHERE id = :highlightId")
    abstract suspend fun setHighlightCategory(highlightId: String, categoryId: String?, markerId: String, updatedAtMillis: Long)
}
