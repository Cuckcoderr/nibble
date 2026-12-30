package dev.readonmob.reader.data

import androidx.room.withTransaction
import dev.readonmob.reader.notes.NotePaperPalette.USE_CATEGORY_COLOR
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal sealed interface CategoryChange {
    data class Done(val category: BookCategory) : CategoryChange
    data object NameEmpty : CategoryChange
    data object NameTooLong : CategoryChange
    data object NameTaken : CategoryChange
    data object NoColorLeft : CategoryChange
    data object Missing : CategoryChange
}

/** Marks before and after a move. Undo needs both, so it never overwrites a later edit. */
internal data class MovedMarks(
    val notesBefore: List<NoteEntity> = emptyList(),
    val notesAfter: List<NoteEntity> = emptyList(),
    val highlightsBefore: List<HighlightEntity> = emptyList(),
    val highlightsAfter: List<HighlightEntity> = emptyList(),
)

/** [before] is every category of the book at the time of the delete, the deleted one too. */
internal data class DeletedCategory(val row: BookCategoryEntity, val moved: MovedMarks, val before: List<BookCategoryEntity>)

internal class BookCategories(private val own: Map<String, List<BookCategory>>, val usual: List<BookCategory>) {
    fun forBook(bookId: String): List<BookCategory> = own[bookId] ?: usual
}

internal suspend fun BookCategoryDao.usualOrStarting(): List<UsualCategoryEntity> = usual().ifEmpty { CategoryRules.starting }

/** The book's own rows, or the rows it would get from the usual names. Writes nothing. */
internal suspend fun BookCategoryDao.rowsOrUsual(bookId: String, nowMillis: Long): List<BookCategoryEntity> = forBook(bookId).ifEmpty {
    CategoryRules.rowsFor(bookId, emptyList(), usualOrStarting()).map { it.copy(createdAtMillis = nowMillis, updatedAtMillis = nowMillis) }
}

/** Gives the book its own rows on its first mark, note or category edit. Call it inside the transaction of that change. */
internal suspend fun BookCategoryDao.start(bookId: String, nowMillis: Long): List<BookCategoryEntity> =
    rowsOrUsual(bookId, nowMillis).also { insertIgnore(it) }

/** The categories of each book. A book without rows of its own shows the usual names. */
internal class BookCategoryStore(
    private val database: ReaderDatabase,
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val dao = database.bookCategoryDao()
    private val readerDao = database.readerDao()
    private val highlightDao = database.highlightDao()

    /** In the reader's order. A book without its own rows gives the usual names. Never empty. */
    fun observe(bookId: String): Flow<List<BookCategory>> = combine(dao.observeForBook(bookId), observeUsual()) { rows, usual ->
        rows.map { it.asCategory() }.ifEmpty { usual }
    }.distinctUntilChanged()

    suspend fun forBook(bookId: String): List<BookCategory> = dao.rowsOrUsual(bookId, 0L).map { it.asCategory() }

    /** Takes the next unused color and goes to the end. */
    suspend fun add(bookId: String, name: String): CategoryChange = database.withTransaction {
        if (readerDao.book(bookId) == null) return@withTransaction CategoryChange.Missing
        val rows = dao.rowsOrUsual(bookId, now())
        val list = rows.map { it.asCategory() }
        refuse(name, list)?.let { return@withTransaction it }
        val color = list.nextColor() ?: return@withTransaction CategoryChange.NoColorLeft
        val row = BookCategoryEntity(bookId, newId(), name.trim(), color.id, rows.maxOf { it.position } + 1, now(), now())
        dao.insertIgnore(rows + row)
        CategoryChange.Done(row.asCategory())
    }

    suspend fun rename(bookId: String, categoryId: String, name: String): CategoryChange = database.withTransaction {
        if (readerDao.book(bookId) == null) return@withTransaction CategoryChange.Missing
        val rows = dao.rowsOrUsual(bookId, now())
        val row = rows.firstOrNull { it.id == categoryId } ?: return@withTransaction CategoryChange.Missing
        if (name.trim() == row.name) return@withTransaction CategoryChange.Done(row.asCategory())
        refuse(name, (rows - row).map { it.asCategory() })?.let { return@withTransaction it }
        dao.insertIgnore(rows)
        dao.update(bookId, row.id, name.trim(), row.colorId, now())
        CategoryChange.Done(row.asCategory().copy(name = name.trim()))
    }

    /** Null when the category is gone, is the last one, or has marks and [moveTo] is null. */
    suspend fun delete(bookId: String, categoryId: String, moveTo: String?): DeletedCategory? = database.withTransaction {
        if (readerDao.book(bookId) == null) return@withTransaction null
        val rows = dao.rowsOrUsual(bookId, now())
        val row = rows.firstOrNull { it.id == categoryId } ?: return@withTransaction null
        val target = rows.firstOrNull { it.id == moveTo && it.id != categoryId }?.asCategory()
        if (rows.size == 1 || (moveTo != null && target == null)) return@withTransaction null
        val (notes, highlights) = marksIn(bookId, categoryId, rows.map { it.asCategory() })
        if (target == null && (notes.isNotEmpty() || highlights.isNotEmpty())) return@withTransaction null
        dao.insertIgnore(rows)
        val moved = if (target == null) MovedMarks() else change(notes, highlights, target)
        dao.delete(bookId, categoryId)
        DeletedCategory(row, moved, rows)
    }

    /**
     * Puts everything back, or changes nothing and gives false: when one of the marks changed after the delete, or when another
     * category has taken the deleted one's name, color or place among the eight.
     */
    suspend fun undoDelete(deleted: DeletedCategory): Boolean = database.withTransaction {
        val row = deleted.row
        if (readerDao.book(row.bookId) == null) return@withTransaction false
        if (!fits(deleted, dao.forBook(row.bookId)) || !putBack(deleted.moved)) return@withTransaction false
        dao.insertIgnore(listOf(row))
        true
    }

    /** An older book may hold a shared color or more than eight from the start. Undo may give back that, and no more. */
    private fun fits(deleted: DeletedCategory, now: List<BookCategoryEntity>): Boolean {
        val row = deleted.row
        val others = deleted.before.filter { it.id != row.id }
        fun List<BookCategoryEntity>.colored() = count { it.colorId == row.colorId }
        fun List<BookCategoryEntity>.named() = count { it.name.trim().equals(row.name.trim(), ignoreCase = true) }
        return now.none { it.id == row.id } && now.size < maxOf(CategoryRules.MAX_CATEGORIES, deleted.before.size) &&
            now.colored() <= others.colored() && now.named() <= others.named()
    }

    /** The category of the newest note or highlight in the book. Null when it has none. Nothing extra is stored. */
    suspend fun lastUsed(bookId: String): BookCategory? = database.withTransaction {
        val list = forBook(bookId)
        val notes = readerDao.notes(bookId)
        val highlights = highlightDao.forBook(bookId)
        val noteOf = notes.associateBy { it.id }
        val markOf = highlights.filter { it.noteId != null }.groupBy { it.noteId }
        val marks = notes.map { it.createdAtMillis to list.of(it, markOf[it.id]?.first()) } +
            highlights.map { it.createdAtMillis to list.of(noteOf[it.noteId], it) }
        marks.sortedByDescending { it.first }.firstNotNullOfOrNull { it.second }
    }

    /**
     * Moves a note and highlights together, with their color. It changes only the marks it is given, so name every part of a split
     * highlight. Null when nothing was found.
     */
    suspend fun move(bookId: String, noteId: String?, highlightIds: List<String>, toCategoryId: String): MovedMarks? =
        database.withTransaction {
            val note = noteId?.let { readerDao.note(it) }?.takeIf { it.bookId == bookId }
            val highlights = highlightDao.byIds(highlightIds).filter { it.bookId == bookId }
            if (note == null && highlights.isEmpty()) return@withTransaction null
            val rows = dao.rowsOrUsual(bookId, now())
            val target = rows.firstOrNull { it.id == toCategoryId }?.asCategory() ?: return@withTransaction null
            dao.insertIgnore(rows)
            change(listOfNotNull(note), highlights, target)
        }

    suspend fun undoMove(moved: MovedMarks): Boolean = database.withTransaction { putBack(moved) }

    /** Only books with their own rows. [BookCategories.forBook] adds the usual names for the others. */
    fun observeAll(): Flow<BookCategories> = combine(dao.observeAll(), observeUsual()) { rows, usual ->
        BookCategories(rows.groupBy({ it.bookId }, { it.asCategory() }), usual)
    }

    fun observeUsual(): Flow<List<BookCategory>> =
        dao.observeUsual().map { rows -> rows.ifEmpty { CategoryRules.starting }.map { it.asCategory() } }.distinctUntilChanged()

    /** Every name in any book, and the names from before each book had its own. */
    suspend fun namesUsedBefore(): List<String> = dao.namesUsedBefore().distinctBy { it.lowercase() }

    suspend fun renameUsual(categoryId: String, name: String): CategoryChange = database.withTransaction {
        val rows = dao.usualOrStarting()
        val row = rows.firstOrNull { it.id == categoryId } ?: return@withTransaction CategoryChange.Missing
        if (name.trim() == row.name) return@withTransaction CategoryChange.Done(row.asCategory())
        refuse(name, (rows - row).map { it.asCategory() })?.let { return@withTransaction it }
        dao.insertUsualIgnore(rows)
        dao.updateUsual(row.id, name.trim(), row.colorId, now())
        CategoryChange.Done(row.asCategory().copy(name = name.trim()))
    }

    private fun refuse(name: String, others: List<BookCategory>): CategoryChange? {
        val clean = name.trim()
        return when {
            clean.isEmpty() -> CategoryChange.NameEmpty
            clean.codePointCount(0, clean.length) > CategoryRules.MAX_NAME_LENGTH -> CategoryChange.NameTooLong
            others.any { it.name.trim().equals(clean, ignoreCase = true) } -> CategoryChange.NameTaken
            else -> null
        }
    }

    /** A note without a category of its own belongs here only when all its highlights do. */
    private suspend fun marksIn(bookId: String, categoryId: String, list: List<BookCategory>): Pair<List<NoteEntity>, List<HighlightEntity>> {
        val notes = readerDao.notes(bookId)
        val noteOf = notes.associateBy { it.id }
        val highlights = highlightDao.forBook(bookId)
        val markOf = highlights.groupBy { it.noteId }
        val ownNotes = notes.filter { note ->
            (markOf[note.id] ?: listOf(null)).all { list.of(note, it)?.id == categoryId }
        }
        return ownNotes to highlights.filter { list.of(noteOf[it.noteId], it)?.id == categoryId }
    }

    private suspend fun change(notes: List<NoteEntity>, highlights: List<HighlightEntity>, target: BookCategory): MovedMarks {
        val notesBefore = notes.filter { it.categoryId != target.id || it.paperTone != USE_CATEGORY_COLOR }
        val highlightsBefore = highlights.filter { it.categoryId != target.id || it.markerId != target.color.id }
        val notesAfter = notesBefore.map {
            it.copy(categoryId = target.id, paperTone = USE_CATEGORY_COLOR, updatedAtMillis = maxOf(now(), it.createdAtMillis))
        }
        val highlightsAfter = highlightsBefore.map {
            it.copy(categoryId = target.id, markerId = target.color.id, updatedAtMillis = maxOf(now(), it.createdAtMillis))
        }
        write(notesAfter, highlightsAfter)
        return MovedMarks(notesBefore, notesAfter, highlightsBefore, highlightsAfter)
    }

    private suspend fun putBack(moved: MovedMarks): Boolean {
        if (moved.notesAfter.any { readerDao.note(it.id) != it } || moved.highlightsAfter.any { highlightDao.byId(it.id) != it }) return false
        write(moved.notesBefore, moved.highlightsBefore)
        return true
    }

    private suspend fun write(notes: List<NoteEntity>, highlights: List<HighlightEntity>) {
        for (note in notes) dao.setNoteCategory(note.id, note.categoryId, note.paperTone, note.updatedAtMillis)
        for (mark in highlights) dao.setHighlightCategory(mark.id, mark.categoryId, mark.markerId, mark.updatedAtMillis)
    }
}
