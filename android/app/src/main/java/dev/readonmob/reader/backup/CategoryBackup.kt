package dev.readonmob.reader.backup

import dev.readonmob.reader.data.AnnotationIds
import dev.readonmob.reader.data.BookCategoryEntity
import dev.readonmob.reader.data.CategoryRules
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.NoteCategoryEntity
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.UsualCategoryEntity
import dev.readonmob.reader.data.usualOrStarting
import org.json.JSONArray
import org.json.JSONObject

/** The categories of each book and the usual names, as a new archive holds them. */
internal data class CategoryLists(val books: List<BookCategoryEntity>, val usual: List<UsualCategoryEntity>)

/** An archive without a category on a highlight says nothing about it, so the phone's category stays while the color agrees. */
internal fun HighlightEntity.withCategoryFrom(existing: HighlightEntity): HighlightEntity =
    if (categoryId == null && markerId == existing.markerId) copy(categoryId = existing.categoryId) else this

/** Writes, checks and merges the category lists. An archive without them gets the same rows as an upgraded phone. */
internal object CategoryBackup {
    private const val BOOKS = "bookCategories"
    private const val USUAL = "usualCategories"

    suspend fun export(database: ReaderDatabase): CategoryLists =
        CategoryLists(database.bookCategoryDao().all(), database.bookCategoryDao().usual())

    fun encode(lists: CategoryLists, manifest: JSONObject) {
        manifest.put(BOOKS, JSONArray(lists.books.map {
            JSONObject().put("bookId", it.bookId).put("id", it.id).put("name", it.name).put("colorId", it.colorId)
                .put("position", it.position).put("createdAtMillis", it.createdAtMillis).put("updatedAtMillis", it.updatedAtMillis)
        }))
        manifest.put(USUAL, JSONArray(lists.usual.map {
            JSONObject().put("id", it.id).put("name", it.name).put("colorId", it.colorId)
                .put("position", it.position).put("updatedAtMillis", it.updatedAtMillis)
        }))
    }

    fun decode(root: JSONObject, bookIds: Set<String>): CategoryLists? {
        if (!root.has(BOOKS) && !root.has(USUAL)) return null
        val books = root.records(BOOKS) {
            BookCategoryEntity(
                it.getString("bookId"), it.getString("id"), it.getString("name").trim(), it.getString("colorId"),
                it.getInt("position"), it.getLong("createdAtMillis"), it.getLong("updatedAtMillis"),
            )
        }
        val usual = root.records(USUAL) {
            UsualCategoryEntity(
                it.getString("id"), it.getString("name").trim(), it.getString("colorId"), it.getInt("position"), it.getLong("updatedAtMillis"),
            )
        }
        val valid = books.all { it.bookId in bookIds && isValid(it.id, it.name, it.colorId, it.position) } &&
            usual.all { isValid(it.id, it.name, it.colorId, it.position) } &&
            books.distinctBy { it.bookId to it.id }.size == books.size && usual.distinctBy { it.id }.size == usual.size
        if (!valid) throw BackupFormatException("Invalid or duplicate book category.")
        return CategoryLists(books, usual)
    }

    suspend fun conflicts(database: ReaderDatabase, payload: BackupPayload): List<BackupConflict> {
        val dao = database.bookCategoryDao()
        val books = dao.all().associateBy { it.bookId to it.id }
        val usual = dao.usual().associateBy { it.id }
        val changed = rowsIn(payload).filter { row -> books[row.bookId to row.id]?.let { differs(it.name, it.colorId, row.name, row.colorId) } == true }.map { it.id } +
            payload.categories?.usual.orEmpty().filter { row -> usual[row.id]?.let { differs(it.name, it.colorId, row.name, row.colorId) } == true }.map { it.id }
        return changed.map { BackupConflict("Category", it, "Existing category differs from backup.", BackupConflictKind.CATEGORY_EDIT) }
    }

    /** Call it after the notes and highlights are merged, inside the same transaction. */
    suspend fun merge(database: ReaderDatabase, payload: BackupPayload, choice: RestoreConflictChoice) {
        val replace = choice == RestoreConflictChoice.USE_BACKUP
        mergeUsual(database, payload, replace)
        val dao = database.bookCategoryDao()
        val old = payload.categories == null
        for ((bookId, rows) in rowsIn(payload).groupBy { it.bookId }) {
            val phone = dao.forBook(bookId)
            if (phone.isEmpty()) {
                dao.insertIgnore(if (old) CategoryRules.rowsFor(bookId, usedIn(payload).getValue(bookId), dao.usualOrStarting()) else rows)
                continue
            }
            var position = phone.maxOf { it.position }
            for (row in rows) {
                val current = phone.firstOrNull { it.id == row.id }
                when {
                    current == null -> dao.insertIgnore(listOf(row.copy(position = ++position)))
                    replace && differs(current.name, current.colorId, row.name, row.colorId) ->
                        dao.update(bookId, row.id, row.name, row.colorId, row.updatedAtMillis)
                }
            }
        }
    }

    private suspend fun mergeUsual(database: ReaderDatabase, payload: BackupPayload, replace: Boolean) {
        val dao = database.bookCategoryDao()
        val phone = dao.usual()
        if (phone.isEmpty()) {
            dao.insertUsualIgnore(payload.categories?.usual ?: CategoryRules.usualFrom(payload.noteCategories))
            return
        }
        val colors = phone.map { it.colorId }.toMutableSet()
        var position = phone.maxOf { it.position }
        for (row in payload.categories?.usual.orEmpty()) {
            val current = phone.firstOrNull { it.id == row.id }
            when {
                current != null -> if (replace && differs(current.name, current.colorId, row.name, row.colorId)) {
                    dao.updateUsual(row.id, row.name, row.colorId, row.updatedAtMillis)
                }
                colors.add(row.colorId) -> dao.insertUsualIgnore(listOf(row.copy(position = ++position)))
            }
        }
    }

    /** The rows a new archive holds. For an old archive, the categories that its notes use in each book. */
    private fun rowsIn(payload: BackupPayload): List<BookCategoryEntity> =
        payload.categories?.books ?: usedIn(payload).flatMap { (bookId, used) -> CategoryRules.rowsFor(bookId, used, emptyList()) }

    private fun usedIn(payload: BackupPayload): Map<String, List<NoteCategoryEntity>> {
        val byId = payload.noteCategories.associateBy { it.id }
        return payload.notes.groupBy({ it.bookId }, { byId[it.categoryId] })
            .mapValues { (_, used) -> used.filterNotNull().distinct() }.filterValues { it.isNotEmpty() }
    }

    private fun differs(name: String, colorId: String, otherName: String, otherColorId: String) = name != otherName || colorId != otherColorId

    private fun isValid(id: String, name: String, colorId: String, position: Int) =
        AnnotationIds.isValidUuid(id) && name.isNotEmpty() && AnnotationIds.isValidOptionId(colorId) && position >= 0

    private inline fun <T> JSONObject.records(key: String, read: (JSONObject) -> T): List<T> =
        if (!has(key)) emptyList() else getJSONArray(key).let { list -> List(list.length()) { read(list.getJSONObject(it)) } }
}
