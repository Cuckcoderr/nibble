package dev.readonmob.reader.backup

import dev.readonmob.reader.data.AnnotationIds
import dev.readonmob.reader.data.JournalLook
import dev.readonmob.reader.data.JournalLooks
import dev.readonmob.reader.data.JournalPlace
import dev.readonmob.reader.data.OldJournalCover
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.completeJournalBooks
import org.json.JSONArray
import org.json.JSONObject

/** The copy's names, by ID, for rows that the phone has under another name. A blank name in a copy says nothing. */
internal fun otherNames(phone: Map<String, String>, copy: List<Pair<String, String>>): List<Pair<String, String>> =
    copy.filter { (id, name) -> name.isNotBlank() && phone[id]?.let { it.trim() != name.trim() } == true }

internal object JournalBackup {
    fun encodeBooks(looks: List<JournalLook>) = JSONArray(looks.map { look ->
        JSONObject().put("sectionId", look.sectionId).put("cloth", look.cloth).put("coverTitle", look.coverTitle)
            .put("updatedAtMillis", look.updatedAtMillis)
            .also { row -> look.place?.let { row.put("place", encodePlace(it)) } }
    })

    private fun encodePlace(place: JournalPlace) = JSONObject()
        .put("x", place.x.toDouble()).put("y", place.y.toDouble()).put("width", place.width.toDouble()).put("layer", place.layer)

    private fun decodePlace(row: JSONObject) =
        JournalPlace(row.getDouble("x").toFloat(), row.getDouble("y").toFloat(), row.getDouble("width").toFloat(), row.getInt("layer"))

    /** The one cover of an older archive. Its stamp, stickers, paper and font are no longer read. */
    fun decode(root: JSONObject): OldJournalCover? {
        if (!root.has("journalAppearance")) return null
        val board = root.getJSONObject("journalAppearance")
        val cover = OldJournalCover(board.getString("leather"), board.getString("title"))
        if (!AnnotationIds.isValidOptionId(cover.color) || cover.title.length > 512) throw BackupFormatException("Invalid journal cover.")
        return cover
    }

    fun decodeBooks(root: JSONObject, sectionIds: Set<String>): List<JournalLook>? {
        if (!root.has("journalBooks")) return null
        val rows = root.getJSONArray("journalBooks")
        val looks = List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            JournalLook(
                row.getString("sectionId"), row.getString("cloth"), row.getString("coverTitle"), row.getLong("updatedAtMillis"),
                row.optJSONObject("place")?.let(::decodePlace),
            )
        }
        try {
            looks.forEach { it.validate() }
            require(looks.all { it.sectionId in sectionIds } && looks.distinctBy { it.sectionId }.size == looks.size)
        } catch (error: IllegalArgumentException) {
            throw BackupFormatException("Invalid journal book.", error)
        }
        return looks
    }

    /** A look from the archive beside the look that the phone has for the same journal book. */
    private data class Found(val archive: JournalLook, val phone: JournalLook?) {
        private val differs = phone != null && !phone.sameAs(archive)
        /** A look that the app chose is never a conflict. */
        val conflict = differs && phone?.updatedAtMillis != JournalLooks.UNTOUCHED && archive.updatedAtMillis != JournalLooks.UNTOUCHED

        fun useArchive(replace: Boolean) =
            phone == null || differs && archive.updatedAtMillis != JournalLooks.UNTOUCHED && (replace || !conflict)
    }

    private suspend fun looksIn(db: ReaderDatabase, payload: BackupPayload): List<Found> {
        val phone = db.journalBookDao().looks()
        payload.journalBooks?.takeIf { it.isNotEmpty() }?.let { books ->
            return books.map { look -> Found(look, phone.find { it.sectionId == look.sectionId }) }
        }
        val cover = payload.journalAppearance ?: return emptyList()
        // An older archive has one cover. Its first section receives it, as in the upgrade to version 11.
        val first = payload.journalSections.minWithOrNull(compareBy({ it.position }, { it.createdAtMillis }, { it.id }))?.id
            ?: phone.firstOrNull()?.sectionId ?: return emptyList()
        return listOf(Found(JournalLooks.fromCover(first, cover), phone.find { it.sectionId == first }))
    }

    private suspend fun titles(db: ReaderDatabase) = db.readerDao().journalSections().associate { it.id to it.title }

    suspend fun conflicts(db: ReaderDatabase, payload: BackupPayload): List<BackupConflict> = buildList {
        val looks = looksIn(db, payload)
        for (look in looks) if (look.conflict) {
            add(BackupConflict("journal", look.archive.sectionId, "Journal cover differs", BackupConflictKind.JOURNAL_EDIT))
        }
        // A book whose look differs is already counted, so another name adds nothing for it.
        val counted = looks.filter { it.conflict }.mapTo(HashSet()) { it.archive.sectionId }
        for ((id, _) in otherNames(titles(db), payload.journalSections.map { it.id to it.title })) if (id !in counted) {
            add(BackupConflict("journal", id, "Journal book name differs", BackupConflictKind.JOURNAL_EDIT))
        }
        val byId = db.readerDao().allJournalEntries().associateBy { it.id }
        for (entry in payload.journalEntries) {
            val current = byId[entry.id] ?: continue
            if (current != entry) {
                add(BackupConflict("journal", entry.id, "Journal entry differs", BackupConflictKind.JOURNAL_EDIT))
            }
        }
    }

    suspend fun merge(db: ReaderDatabase, payload: BackupPayload, choice: RestoreConflictChoice) {
        val replace = choice == RestoreConflictChoice.USE_BACKUP
        val dao = db.readerDao()
        val phoneTitles = titles(db)
        payload.journalSections.forEach { dao.insertJournalSectionIgnore(it) }
        if (replace) {
            otherNames(phoneTitles, payload.journalSections.map { it.id to it.title })
                .forEach { (id, title) -> dao.renameJournalSection(id, title) }
        }
        for (entry in payload.journalEntries) {
            val note = entry.noteId?.let { dao.note(it) }
            val safe = if (note?.bookId == entry.bookId) entry else entry.copy(noteId = null)
            if (replace && db.highlightDao().journalEntryById(entry.id) != null) {
                db.highlightDao().updateJournalEntry(safe)
            } else {
                dao.insertJournalEntryIgnore(safe)
            }
        }
        val looks = looksIn(db, payload)
        for (look in looks) if (look.useArchive(replace)) db.journalBookDao().put(look.archive)
        db.completeJournalBooks()
    }
}
