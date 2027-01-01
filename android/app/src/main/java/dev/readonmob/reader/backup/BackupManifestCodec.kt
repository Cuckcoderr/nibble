package dev.readonmob.reader.backup

import dev.readonmob.reader.data.AnnotationIds
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.BookmarkEntity
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.JournalSectionEntity
import dev.readonmob.reader.data.NoteCategoryEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ProgressDao
import dev.readonmob.reader.data.ReadWordRangeEntity
import dev.readonmob.reader.data.ReadingActivityDayEntity
import dev.readonmob.reader.data.ReadingRunEntity
import dev.readonmob.reader.data.ShelfBookEntity
import dev.readonmob.reader.data.ShelfEntity
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.data.endPosition
import dev.readonmob.reader.data.overlapsCoordinates
import dev.readonmob.reader.data.startPosition
import dev.readonmob.reader.text.TextSourcePosition
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Encodes and validates manifest version 1 archives while preserving compatibility
 * with minimal version 1 manifests and forward-compatible optional fields.
 */
internal object BackupManifestCodec {
    const val FORMAT_ID = "readonmob.local-backup"
    const val FORMAT_VERSION = 1
    const val MANIFEST_ENTRY = "manifest.json"
    /** A save and a restore share this limit, so the app never makes a copy that it refuses. */
    const val MAX_MANIFEST_BYTES = 32 * 1024 * 1024
    val SHA256_REGEX = Regex("[a-f0-9]{64}")
    val UUID_REGEX = Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")
    val EPUB_ENTRY_REGEX = Regex("epubs/[a-f0-9]{64}\\.epub")

    fun encode(payload: BackupPayload): String {
        val manifest = jsonObj(
            "format" to FORMAT_ID,
            "version" to FORMAT_VERSION,
            "books" to payload.books.toJsonArray { b ->
                jsonObj(
                    "id" to b.id, "title" to b.title, "author" to b.author, "wordCount" to b.wordCount,
                    "importedAtMillis" to b.importedAtMillis, "bookplateId" to b.bookplateId,
                    "bookmarkDesignId" to b.bookmarkDesignId, "finishedPlace" to b.finishedPlace,
                )
            },
            "readingRuns" to payload.readingRuns.toJsonArray { r ->
                jsonObj(
                    "id" to r.id, "bookId" to r.bookId, "startedAtMillis" to r.startedAtMillis,
                    "finishedAtMillis" to r.finishedAtMillis, "resumeWord" to r.resumeWord,
                    "activeMillis" to r.activeMillis,
                )
            },
            "readWordRanges" to payload.readWordRanges.toJsonArray { w ->
                jsonObj("runId" to w.runId, "startWord" to w.startWord, "endWordExclusive" to w.endWordExclusive)
            },
            "notes" to payload.notes.toJsonArray { n ->
                jsonObj(
                    "id" to n.id, "bookId" to n.bookId, "startWord" to n.startWord, "endWordExclusive" to n.endWordExclusive,
                    "excerpt" to n.excerpt, "body" to n.body, "createdAtMillis" to n.createdAtMillis,
                    "updatedAtMillis" to n.updatedAtMillis, "categoryId" to n.categoryId,
                    "starred" to n.starred, "isQuote" to n.isQuote, "paperTone" to n.paperTone,
                )
            },
            "highlights" to payload.highlights.toJsonArray { h ->
                jsonObj(
                    "id" to h.id, "originalMarkId" to h.originalMarkId, "bookId" to h.bookId,
                    "startWord" to h.startWord, "endWordExclusive" to h.endWordExclusive,
                    "startChapterIndex" to h.startChapterIndex, "startBlockIndex" to h.startBlockIndex,
                    "startCharOffset" to h.startCharOffset, "endChapterIndex" to h.endChapterIndex,
                    "endBlockIndex" to h.endBlockIndex, "endCharOffset" to h.endCharOffset,
                    "markerId" to h.markerId, "noteId" to h.noteId,
                    "createdAtMillis" to h.createdAtMillis, "updatedAtMillis" to h.updatedAtMillis,
                    "categoryId" to h.categoryId,
                )
            },
            "includedEpubs" to JSONArray(payload.includedEpubs),
            "shelves" to payload.shelves.toJsonArray { s ->
                jsonObj("id" to s.id, "name" to s.name, "position" to s.position, "createdAtMillis" to s.createdAtMillis)
            },
            "shelfBooks" to payload.shelfBooks.toJsonArray { sb ->
                jsonObj("shelfId" to sb.shelfId, "bookId" to sb.bookId, "position" to sb.position)
            },
            "noteCategories" to payload.noteCategories.toJsonArray { c ->
                jsonObj("id" to c.id, "name" to c.name, "colorArgb" to c.colorArgb, "createdAtMillis" to c.createdAtMillis)
            },
            "bookmarks" to payload.bookmarks.toJsonArray { bm ->
                jsonObj(
                    "id" to bm.id, "bookId" to bm.bookId, "wordOffset" to bm.wordOffset,
                    "label" to bm.label, "createdAtMillis" to bm.createdAtMillis,
                )
            },
            "journalSections" to payload.journalSections.toJsonArray { s ->
                jsonObj("id" to s.id, "title" to s.title, "position" to s.position, "createdAtMillis" to s.createdAtMillis)
            },
            "journalEntries" to payload.journalEntries.toJsonArray { e ->
                jsonObj(
                    "id" to e.id, "sectionId" to e.sectionId, "noteId" to e.noteId, "bookId" to e.bookId,
                    "startWord" to e.startWord, "excerpt" to e.excerpt, "reflection" to e.reflection,
                    "position" to e.position, "createdAtMillis" to e.createdAtMillis, "updatedAtMillis" to e.updatedAtMillis,
                )
            },
            "vocabulary" to payload.vocabulary.toJsonArray { v ->
                jsonObj(
                    "id" to v.id, "word" to v.word, "language" to v.language, "pronunciation" to v.pronunciation,
                    "definition" to v.definition, "bookId" to v.bookId, "startWord" to v.startWord,
                    "createdAtMillis" to v.createdAtMillis,
                )
            },
            "readingActivityDays" to payload.readingActivityDays.toJsonArray { d ->
                jsonObj("dayEpoch" to d.dayEpoch, "activeMillis" to d.activeMillis, "creditedWords" to d.creditedWords)
            },
            "goalRevisions" to payload.goals.toJsonArray { g ->
                jsonObj("id" to g.id, "familyId" to g.familyId, "goalType" to g.goalType, "target" to g.target,
                    "startEpochDay" to g.startEpochDay, "endEpochDayExclusive" to g.endEpochDayExclusive,
                    "zoneId" to g.zoneId, "includeRereads" to g.includeRereads, "createdAtMillis" to g.createdAtMillis)
            },
            "goalPeriods" to payload.periods.toJsonArray { p ->
                jsonObj("familyId" to p.familyId, "periodKey" to p.periodKey, "revisionId" to p.revisionId,
                    "goalType" to p.goalType, "target" to p.target, "startEpochDay" to p.startEpochDay,
                    "endEpochDayExclusive" to p.endEpochDayExclusive, "actual" to p.actual, "state" to p.state,
                    "completedAtMillis" to p.completedAtMillis, "updatedAtMillis" to p.updatedAtMillis)
            },
            "settings" to BackupSettingsCodec.toJson(payload.settings),
        )
        payload.journalBooks?.let { manifest.put("journalBooks", JournalBackup.encodeBooks(it)) }
        payload.categories?.let { CategoryBackup.encode(it, manifest) }
        return manifest.toString()
    }

    fun decodeAndValidate(rawJson: String, actualEpubIds: Set<String>): BackupPayload = try {
        decodeV1(JSONObject(rawJson), actualEpubIds)
    } catch (error: BackupFormatException) {
        throw error
    } catch (error: JSONException) {
        throw BackupFormatException("Malformed backup manifest: ${error.message}", error)
    }

    private fun decodeV1(root: JSONObject, actualEpubIds: Set<String>): BackupPayload {
        if (root.optString("format") != FORMAT_ID) throw BackupFormatException("Unsupported backup format.")
        if (root.optInt("version", -1) != FORMAT_VERSION) throw BackupFormatException("Unsupported backup version.", plain = true)

        val booksById = LinkedHashMap<String, BookEntity>()
        val books = root.getJSONArray("books").mapObjects { o ->
            val id = o.getString("id")
            val wordCount = o.getInt("wordCount")
            val importedAt = o.getLong("importedAtMillis")
            if (!id.matches(SHA256_REGEX) || id in booksById || wordCount <= 0 || importedAt < 0L) {
                throw BackupFormatException("Invalid or duplicate book record: $id")
            }
            BookEntity(
                id, o.getString("title"), o.strOrNull("author"), wordCount, importedAt,
                o.strOrNull("bookplateId"), o.strOrNull("bookmarkDesignId"),
                o.optInt("finishedPlace", -1).takeIf { it >= 0 },
            ).also { booksById[id] = it }
        }

        val includedArray = root.getJSONArray("includedEpubs")
        val seenIncluded = HashSet<String>()
        val includedEpubs = List(includedArray.length()) { i ->
            val id = includedArray.getString(i)
            if (!seenIncluded.add(id)) throw BackupFormatException("Duplicate declared EPUB: $id")
            if (id !in booksById || id !in actualEpubIds) {
                throw BackupFormatException("Invalid or missing declared EPUB: $id")
            }
            id
        }
        if (actualEpubIds != seenIncluded) throw BackupFormatException("Backup contains undeclared EPUB files.")

        val runsById = LinkedHashMap<String, ReadingRunEntity>()
        val runs = root.getJSONArray("readingRuns").mapObjects { o ->
            val id = o.getString("id")
            val bookId = o.getString("bookId")
            val book = booksById[bookId] ?: throw BackupFormatException("Reading run $id references unknown book.")
            val started = o.getLong("startedAtMillis")
            val finished = o.longOrNull("finishedAtMillis")
            val resume = o.intOrNull("resumeWord")
            val activeMillis = o.optLong("activeMillis", 0L)
            if (!id.matches(UUID_REGEX) || id in runsById) throw BackupFormatException("Invalid or duplicate run ID: $id")
            if (finished != null && finished < started) throw BackupFormatException("Reading run $id finishes before it starts.")
            if (resume != null && resume !in 0 until book.wordCount) throw BackupFormatException("Resume word out of bounds.")
            if (activeMillis < 0L) throw BackupFormatException("Reading run $id has negative active time.")
            ReadingRunEntity(id, bookId, started, finished, resume, activeMillis).also { runsById[id] = it }
        }

        val ranges = root.getJSONArray("readWordRanges").mapObjects { o ->
            val run = runsById[o.getString("runId")] ?: throw BackupFormatException("Word range references unknown run.")
            val book = booksById.getValue(run.bookId)
            val start = o.getInt("startWord")
            val end = o.getInt("endWordExclusive")
            if (start < 0 || start >= end || end > book.wordCount) throw BackupFormatException("Word range out of bounds.")
            ReadWordRangeEntity(run.id, start, end)
        }

        val categoryIds = HashSet<String>()
        val categories = root.optJSONArray("noteCategories").mapObjects { o ->
            val id = o.getString("id")
            val name = o.getString("name").trim()
            if (!id.matches(UUID_REGEX) || !categoryIds.add(id) || name.isEmpty()) {
                throw BackupFormatException("Invalid or duplicate note category: $id")
            }
            NoteCategoryEntity(id, name, o.getLong("colorArgb"), o.getLong("createdAtMillis"))
        }

        val notesById = LinkedHashMap<String, NoteEntity>()
        val notes = root.getJSONArray("notes").mapObjects { o ->
            val id = o.getString("id")
            val book = booksById[o.getString("bookId")] ?: throw BackupFormatException("Note $id references unknown book.")
            val start = o.getInt("startWord")
            val end = o.getInt("endWordExclusive")
            val created = o.getLong("createdAtMillis")
            val updated = o.getLong("updatedAtMillis")
            val categoryId = o.strOrNull("categoryId")
            val paperTone = o.strOrNull("paperTone")
            if (!id.matches(UUID_REGEX) || id in notesById) throw BackupFormatException("Invalid or duplicate note ID: $id")
            if (start !in 0..book.wordCount || end !in start..book.wordCount || updated < created) {
                throw BackupFormatException("Invalid note bounds or timestamps: $id")
            }
            if (categoryId != null && !categoryId.matches(UUID_REGEX)) {
                throw BackupFormatException("Invalid note category ID on note $id.")
            }
            if (paperTone != null && !AnnotationIds.isValidOptionId(paperTone)) {
                throw BackupFormatException("Invalid paperTone on note $id.")
            }
            NoteEntity(
                id, book.id, start, end, o.strOrNull("excerpt"), o.getString("body"), created, updated,
                categoryId, o.optBoolean("starred", false), o.optBoolean("isQuote", false), paperTone,
            ).also { notesById[id] = it }
        }
        val noteIds = notesById.keys

        val highlightIds = HashSet<String>()
        val highlightsByBook = HashMap<String, MutableList<HighlightEntity>>()
        val highlights = root.optJSONArray("highlights").mapObjects { o ->
            val id = o.getString("id")
            val originalMarkId = o.getString("originalMarkId")
            val book = booksById[o.getString("bookId")] ?: throw BackupFormatException("Highlight $id references unknown book.")
            val startWord = o.getInt("startWord")
            val endWord = o.getInt("endWordExclusive")
            val startChapter = o.getInt("startChapterIndex")
            val startBlock = o.getInt("startBlockIndex")
            val startChar = o.getInt("startCharOffset")
            val endChapter = o.getInt("endChapterIndex")
            val endBlock = o.getInt("endBlockIndex")
            val endChar = o.getInt("endCharOffset")
            val markerId = o.getString("markerId")
            val noteId = o.strOrNull("noteId")
            val categoryId = o.strOrNull("categoryId")
            val created = o.getLong("createdAtMillis")
            val updated = o.getLong("updatedAtMillis")
            if (!id.matches(UUID_REGEX) || !highlightIds.add(id) || !originalMarkId.matches(UUID_REGEX)) {
                throw BackupFormatException("Invalid or duplicate highlight ID: $id")
            }
            if (categoryId != null && !categoryId.matches(UUID_REGEX)) {
                throw BackupFormatException("Invalid category ID on highlight $id.")
            }
            if (startWord < 0 || startWord >= endWord || endWord > book.wordCount) {
                throw BackupFormatException("Highlight $id word bounds out of range.")
            }
            if (startChapter < 0 || startBlock < 0 || startChar < 0 || endChapter < 0 || endBlock < 0 || endChar < 0) {
                throw BackupFormatException("Highlight $id has negative source coordinates.")
            }
            val startPos = TextSourcePosition(startChapter, startBlock, startChar)
            val endPos = TextSourcePosition(endChapter, endBlock, endChar)
            if (startPos >= endPos || !AnnotationIds.isValidOptionId(markerId) || created < 0L || updated < created) {
                throw BackupFormatException("Invalid highlight coordinates, marker, or timestamps: $id")
            }
            if (noteId != null) {
                val linkedNote = notesById[noteId]
                    ?: throw BackupFormatException("Highlight $id references unknown note: $noteId")
                if (linkedNote.bookId != book.id) {
                    throw BackupFormatException("Highlight $id references a note from a different book.")
                }
            }
            val entity = HighlightEntity(
                id, originalMarkId, book.id, startWord, endWord,
                startChapter, startBlock, startChar, endChapter, endBlock, endChar,
                markerId, noteId, created, updated, categoryId,
            )
            val bookList = highlightsByBook.getOrPut(book.id) { ArrayList() }
            if (bookList.any { it.overlapsCoordinates(entity.startPosition(), entity.endPosition()) }) {
                throw BackupFormatException("Backup contains overlapping highlights in book ${book.id}.")
            }
            bookList.add(entity)
            entity
        }

        val shelfIds = HashSet<String>()
        val shelves = root.optJSONArray("shelves").mapObjects { o ->
            val id = o.getString("id")
            val name = o.getString("name").trim()
            val pos = o.getInt("position")
            if (!id.matches(UUID_REGEX) || !shelfIds.add(id) || name.isEmpty() || pos < 0) {
                throw BackupFormatException("Invalid or duplicate shelf: $id")
            }
            ShelfEntity(id, name, pos, o.getLong("createdAtMillis"))
        }
        val shelfBookPairs = HashSet<Pair<String, String>>()
        val shelfBooks = root.optJSONArray("shelfBooks").mapObjects { o ->
            val shelfId = o.getString("shelfId")
            val bookId = o.getString("bookId")
            val pos = o.getInt("position")
            if (shelfId !in shelfIds || bookId !in booksById || pos < 0 || !shelfBookPairs.add(shelfId to bookId)) {
                throw BackupFormatException("Invalid shelf membership.")
            }
            ShelfBookEntity(shelfId, bookId, pos)
        }

        val bookmarkIds = HashSet<String>()
        val bookmarks = root.optJSONArray("bookmarks").mapObjects { o ->
            val id = o.getString("id")
            val book = booksById[o.getString("bookId")] ?: throw BackupFormatException("Bookmark references unknown book.")
            val offset = o.getInt("wordOffset")
            if (!id.matches(UUID_REGEX) || !bookmarkIds.add(id) || offset !in 0 until book.wordCount) {
                throw BackupFormatException("Invalid bookmark: $id")
            }
            BookmarkEntity(id, book.id, offset, o.strOrNull("label"), o.getLong("createdAtMillis"))
        }

        val sectionIds = HashSet<String>()
        val journalSections = root.optJSONArray("journalSections").mapObjects { o ->
            val id = o.getString("id")
            val title = o.getString("title").trim()
            val pos = o.getInt("position")
            if (!id.matches(UUID_REGEX) || !sectionIds.add(id) || title.isEmpty() || pos < 0) {
                throw BackupFormatException("Invalid or duplicate journal section: $id")
            }
            JournalSectionEntity(id, title, pos, o.getLong("createdAtMillis"))
        }
        val entryIds = HashSet<String>()
        val journalEntries = root.optJSONArray("journalEntries").mapObjects { o ->
            val id = o.getString("id")
            val sectionId = o.getString("sectionId")
            val bookId = o.strOrNull("bookId")?.takeIf { it in booksById }
            val startWord = o.intOrNull("startWord")
            val created = o.getLong("createdAtMillis")
            val updated = o.getLong("updatedAtMillis")
            val pos = o.getInt("position")
            if (!id.matches(UUID_REGEX) || !entryIds.add(id) || sectionId !in sectionIds || pos < 0 || updated < created) {
                throw BackupFormatException("Invalid journal entry: $id")
            }
            if (bookId != null && startWord != null && startWord !in 0..booksById.getValue(bookId).wordCount) {
                throw BackupFormatException("Journal entry $id word offset out of bounds.")
            }
            JournalEntryEntity(
                id, sectionId, o.strOrNull("noteId")?.takeIf { it in noteIds },
                bookId, startWord, o.strOrNull("excerpt"), o.getString("reflection"),
                pos, created, updated,
            )
        }

        val vocabIds = HashSet<String>()
        val vocabulary = root.optJSONArray("vocabulary").mapObjects { o ->
            val id = o.getString("id")
            val word = o.getString("word")
            val definition = o.getString("definition")
            val bookId = o.strOrNull("bookId")?.takeIf { it in booksById }
            val startWord = o.intOrNull("startWord")
            if (!id.matches(UUID_REGEX) || !vocabIds.add(id) || word.isBlank() || definition.isBlank()) {
                throw BackupFormatException("Invalid vocabulary record: $id")
            }
            if (bookId != null && startWord != null && startWord !in 0..booksById.getValue(bookId).wordCount) {
                throw BackupFormatException("Vocabulary $id word offset out of bounds.")
            }
            VocabularyEntity(
                id, word, o.getString("language"), o.strOrNull("pronunciation"),
                definition, bookId, startWord, o.getLong("createdAtMillis"),
            )
        }

        val dayEpochs = HashSet<Long>()
        val activityDays = root.optJSONArray("readingActivityDays").mapObjects { o ->
            val dayEpoch = o.getLong("dayEpoch")
            val activeMillis = o.getLong("activeMillis")
            val creditedWords = o.getInt("creditedWords")
            val isDay = dayEpoch in ProgressDao.MIN_EPOCH_DAY..ProgressDao.MAX_EPOCH_DAY
            if (!isDay || !dayEpochs.add(dayEpoch) || activeMillis < 0L || creditedWords < 0) {
                throw BackupFormatException("Invalid reading activity day: $dayEpoch")
            }
            ReadingActivityDayEntity(dayEpoch, activeMillis, creditedWords)
        }

        val settingsObj = if (root.isNull("settings")) {
            null
        } else {
            root.optJSONObject("settings") ?: throw BackupFormatException("Invalid backup settings object.")
        }
        val settings = BackupSettingsCodec.fromJson(settingsObj)
        val darkTheme = settings.legacyDark
        val (goals, periods) = decodeGoals(root)

        return BackupPayload(
            books, runs, ranges, notes, includedEpubs, shelves, shelfBooks, categories,
            bookmarks, journalSections, journalEntries, vocabulary, activityDays, darkTheme, settings, highlights, goals, periods,
            journalAppearance = JournalBackup.decode(root),
            journalBooks = JournalBackup.decodeBooks(root, sectionIds),
            categories = CategoryBackup.decode(root, booksById.keys),
        )
    }

    private fun jsonObj(vararg fields: Pair<String, Any?>): JSONObject = JSONObject().apply {
        fields.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) }
    }

    private inline fun <T> Iterable<T>.toJsonArray(encode: (T) -> JSONObject): JSONArray = JSONArray().apply {
        forEach { put(encode(it)) }
    }

    private fun JSONObject.strOrNull(key: String): String? = if (isNull(key)) null else getString(key)
    private fun JSONObject.longOrNull(key: String): Long? = if (isNull(key)) null else getLong(key)
    private fun JSONObject.intOrNull(key: String): Int? = if (isNull(key)) null else getInt(key)

    private inline fun <T> JSONArray?.mapObjects(transform: (JSONObject) -> T): List<T> =
        if (this == null) emptyList() else List(length()) { transform(getJSONObject(it)) }
}
