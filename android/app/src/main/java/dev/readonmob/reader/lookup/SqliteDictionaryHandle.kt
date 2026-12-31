package dev.readonmob.reader.lookup

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import java.io.Closeable
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write
import org.json.JSONArray

/** Marks that a book puts around a word. A dash and a single quote of any kind are these two after [normalizeLookupKey]. */
private const val EDGE_MARKS = ".-' "

private val opened = AtomicLong()

/** The longest word of the built-in edition has 2,372 letters of meanings, and one lookup reads up to 40 words. */
private const val MOST_LOOKUP_LETTERS = 4_000_000

/** Counts the text read from a dictionary, so a damaged or hostile one cannot fill the memory. */
internal class DictionaryReadLimit(private var letters: Int) {
    fun <T : String?> take(text: T): T {
        // Short rows need room too.
        letters -= (text?.length ?: 0) + 16
        if (letters < 0) throw SQLiteException("The dictionary has too much text in one place.")
        return text
    }
}

internal class SqliteDictionaryHandle(
    val file: File,
    val editionId: String,
    val language: String,
    val languageName: String,
    val displayName: String,
    val entryCount: Int,
    val senseCount: Int,
    val lookupKeyCount: Int,
    val provenance: DictionaryEditionProvenance,
    private val db: SQLiteDatabase,
) : Closeable {
    private val rwLock = ReentrantReadWriteLock()

    /** Tells this opening of a dictionary from every other one. */
    val number: Long = opened.incrementAndGet()

    @Volatile
    private var closed = false

    val isOpen: Boolean get() = !closed && db.isOpen

    fun toPackInfo(builtIn: Boolean): DictionaryPackInfo = DictionaryPackInfo(
        language = language,
        displayName = displayName,
        entryCount = entryCount,
        builtIn = builtIn,
        editionId = editionId,
        languageName = languageName,
        senseCount = senseCount,
        lookupKeyCount = lookupKeyCount,
        installedSizeBytes = file.length(),
        format = DictionaryEditionFormat.SQLITE_INDEX,
        status = DictionaryEditionStatus.READY,
        provenance = provenance,
    )

    fun lookup(
        rawQuery: String,
        limit: Int = DictionaryQueryOptions.DEFAULT_LOOKUP_LIMIT,
        includeRelations: Boolean = true,
    ): List<DictionaryLookupResult> = rwLock.read {
        checkOpen()
        val safeLimit = limit.coerceIn(1, 40)
        val norm = normalizeLookupKey(rawQuery)
        if (norm.isEmpty()) return@read emptyList()

        val room = DictionaryReadLimit(MOST_LOOKUP_LETTERS)
        var rows = queryIndexRows(norm, safeLimit, room, exactOrFoldedOnly = false)

        val bare = norm.trim { it in EDGE_MARKS }
        if (rows.isEmpty() && bare.isNotEmpty() && bare != norm) {
            rows = queryIndexRows(bare, safeLimit, room, exactOrFoldedOnly = false)
        }

        if (rows.isEmpty()) {
            val folded = foldLookupKey(bare.ifEmpty { norm })
            if (folded.isNotEmpty() && folded != norm && folded != bare) {
                rows = queryIndexRows(folded, safeLimit, room, exactOrFoldedOnly = false)
            }
        }

        if (rows.isEmpty() && language == "en" && ' ' !in bare && bare.length >= 4) {
            for (fallback in englishFallbackStems(bare)) {
                val stemRows = queryIndexRows(fallback.stem, safeLimit, room, exactOrFoldedOnly = true)
                if (stemRows.isNotEmpty()) {
                    rows = stemRows.map { row ->
                        row.copy(
                            keyKind = "stem_fallback",
                            matchLabel = "${fallback.label} of ${row.headword}",
                            priority = 4,
                        )
                    }
                    break
                }
            }
        }

        if (rows.isEmpty()) return@read emptyList()

        val deduped = LinkedHashMap<Long, MatchedEntryRow>()
        for (row in rows) {
            if (row.entryId !in deduped) deduped[row.entryId] = row
        }
        val orderedIds = deduped.keys.toList()
        val sensesByEntry = loadSensesByEntry(orderedIds, room)
        val relationsByEntry = if (includeRelations) loadRelationsByEntry(orderedIds, room) else emptyMap()

        orderedIds.mapNotNull { entryId ->
            val row = deduped.getValue(entryId)
            val senses = sensesByEntry[entryId].orEmpty()
            if (senses.isEmpty()) return@mapNotNull null
            val kind = parseMatchKind(row.keyKind)
            val pronunciations = parsePronunciations(row.pronunciationsJson, row.pronunciation)
            DictionaryLookupResult(
                headword = row.headword,
                language = row.langCode,
                languageName = languageName,
                pronunciation = row.pronunciation,
                meanings = senses.map { formatLegacyMeaning(row.pos, it.gloss) },
                editionId = editionId,
                editionName = displayName,
                entryId = entryId,
                partOfSpeech = row.pos,
                etymologyNumber = row.etymologyNum,
                pronunciations = pronunciations,
                etymology = row.etymology,
                matchKind = kind,
                matchLabel = row.matchLabel,
                sourceRef = row.sourceRef,
                senses = senses,
                relations = relationsByEntry[entryId].orEmpty(),
                provenance = provenance,
            )
        }
    }

    fun suggestOnMiss(
        normalizedQuery: String,
        limit: Int = DictionaryQueryOptions.DEFAULT_SUGGESTION_LIMIT,
    ): Pair<List<DictionarySuggestion>, List<String>> = rwLock.read {
        checkOpen()
        val safeLimit = limit.coerceIn(1, 20)
        val clean = normalizedQuery.trim { it in EDGE_MARKS }
        if (clean.isEmpty()) return@read emptyList<DictionarySuggestion>() to emptyList()

        val phraseWords = extractPhraseWordCandidates(clean).filter { word ->
            hasLookupKeyInternal(word) || foldLookupKey(word).let { it.isNotEmpty() && it != word && hasLookupKeyInternal(it) }
        }

        val seen = LinkedHashSet<String>()
        val suggestions = ArrayList<DictionarySuggestion>(safeLimit)
        for (hw in queryPrefixHeadwords(clean, safeLimit)) {
            if (seen.add(hw.lowercase(Locale.ROOT))) {
                suggestions.add(DictionarySuggestion(hw, language, editionId, DictionarySuggestionKind.PREFIX))
            }
        }

        if (suggestions.size < safeLimit && ' ' !in clean && clean.length >= 4) {
            val maxDist = if (clean.length <= 4) 1 else 2
            val minPrefixLen = maxOf(3, clean.length - 3)
            val candidates = ArrayList<Triple<Int, Int, String>>()
            var len = clean.length - 1
            var steps = 0
            while (len >= minPrefixLen && steps < 3) {
                val prefix = clean.substring(0, len)
                for ((key, hw, rank) in queryPrefixCandidates(prefix, 24)) {
                    val lower = hw.lowercase(Locale.ROOT)
                    if (lower in seen) continue
                    val dist = damerauLevenshteinBounded(clean, key, maxDist)
                    if (dist in 1..maxDist) candidates.add(Triple(dist, rank, hw))
                }
                if (candidates.isNotEmpty()) break
                len--
                steps++
            }
            candidates
                .sortedWith(compareBy<Triple<Int, Int, String>> { it.first }.thenBy { it.second }.thenBy { it.third })
                .forEach { (_, _, hw) ->
                    if (suggestions.size < safeLimit && seen.add(hw.lowercase(Locale.ROOT))) {
                        suggestions.add(DictionarySuggestion(hw, language, editionId, DictionarySuggestionKind.SPELLING))
                    }
                }
        }

        suggestions to phraseWords
    }

    override fun close() {
        rwLock.write {
            if (!closed) {
                closed = true
                runCatching { db.close() }
            }
        }
    }

    private fun checkOpen() {
        if (closed || !db.isOpen) throw SQLiteException("Dictionary SQLite handle is closed ($editionId)")
    }

    private fun hasLookupKeyInternal(key: String): Boolean =
        db.rawQuery("SELECT 1 FROM lookup_index WHERE lookup_key = ? LIMIT 1;", arrayOf(key)).use { it.moveToFirst() }

    private fun queryIndexRows(key: String, limit: Int, room: DictionaryReadLimit, exactOrFoldedOnly: Boolean): List<MatchedEntryRow> {
        val priorityClause = if (exactOrFoldedOnly) "AND li.priority <= 1" else ""
        val sql = """
            SELECT li.key_kind, li.match_label, li.priority,
                   e.id, e.headword, e.lang_code, e.pos, e.etymology_num,
                   e.pronunciation, e.pronunciations_json, e.etymology, e.source_ref
            FROM lookup_index li
            JOIN entries e ON e.id = li.entry_id
            WHERE li.lookup_key = ? $priorityClause
            ORDER BY li.priority ASC, e.entry_rank ASC, e.id ASC
            LIMIT ?;
        """.trimIndent()
        return db.rawQuery(sql, arrayOf(key, limit.toString())).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        MatchedEntryRow(
                            keyKind = room.take(c.getString(0)),
                            matchLabel = room.take(c.getStringOrNull(1)),
                            priority = c.getInt(2),
                            entryId = c.getLong(3),
                            headword = room.take(c.getString(4)),
                            langCode = room.take(c.getString(5)),
                            pos = room.take(c.getString(6)),
                            etymologyNum = c.getInt(7),
                            pronunciation = room.take(c.getStringOrNull(8)),
                            pronunciationsJson = room.take(c.getStringOrNull(9)),
                            etymology = room.take(c.getStringOrNull(10)),
                            sourceRef = room.take(c.getString(11)),
                        ),
                    )
                }
            }
        }
    }

    private fun loadSensesByEntry(entryIds: List<Long>, room: DictionaryReadLimit): Map<Long, List<DictionarySense>> {
        if (entryIds.isEmpty()) return emptyMap()
        val placeholders = entryIds.joinToString(",") { "?" }
        val args = entryIds.map { it.toString() }.toTypedArray()
        val sql = """
            SELECT entry_id, sense_order, gloss, tags_json, synonyms_json
            FROM senses WHERE entry_id IN ($placeholders)
            ORDER BY entry_id ASC, sense_order ASC;
        """.trimIndent()
        val grouped = LinkedHashMap<Long, MutableList<DictionarySense>>(entryIds.size)
        db.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                grouped.getOrPut(c.getLong(0)) { ArrayList() }.add(
                    DictionarySense(
                        order = c.getInt(1),
                        gloss = room.take(c.getString(2)),
                        usageTags = parseJsonStringList(room.take(c.getStringOrNull(3))),
                        synonyms = parseJsonStringList(room.take(c.getStringOrNull(4))),
                    ),
                )
            }
        }
        return grouped
    }

    private fun loadRelationsByEntry(entryIds: List<Long>, room: DictionaryReadLimit): Map<Long, List<DictionaryRelation>> {
        if (entryIds.isEmpty()) return emptyMap()
        val placeholders = entryIds.joinToString(",") { "?" }
        val args = entryIds.map { it.toString() }.toTypedArray()
        val sql = """
            SELECT entry_id, relation_type, target_word
            FROM entry_relations WHERE entry_id IN ($placeholders)
            ORDER BY entry_id ASC, relation_type ASC, relation_order ASC;
        """.trimIndent()
        val grouped = LinkedHashMap<Long, MutableList<DictionaryRelation>>(entryIds.size)
        db.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                val type = parseRelationType(room.take(c.getString(1))) ?: continue
                grouped.getOrPut(c.getLong(0)) { ArrayList() }.add(DictionaryRelation(type, room.take(c.getString(2))))
            }
        }
        return grouped
    }

    private fun <T> queryPrefixRows(
        prefix: String,
        limit: Int,
        selectClause: String,
        read: (Cursor) -> T,
    ): List<T> {
        val upper = prefixUpperBound(prefix) ?: return emptyList()
        val sql = """
            SELECT $selectClause
            FROM lookup_index li JOIN entries e ON e.id = li.entry_id
            WHERE li.lookup_key >= ? AND li.lookup_key < ? AND li.priority <= 1
            ORDER BY li.lookup_key ASC, e.entry_rank ASC LIMIT ?;
        """.trimIndent()
        return db.rawQuery(sql, arrayOf(prefix, upper, limit.toString())).use { c ->
            buildList { while (c.moveToNext()) add(read(c)) }
        }
    }

    private fun queryPrefixHeadwords(prefix: String, limit: Int): List<String> =
        queryPrefixRows(prefix, limit, "DISTINCT e.headword") { it.getString(0) }

    private fun queryPrefixCandidates(prefix: String, limit: Int): List<Triple<String, String, Int>> =
        queryPrefixRows(prefix, limit, "li.lookup_key, e.headword, e.entry_rank") {
            Triple(it.getString(0), it.getString(1), it.getInt(2))
        }

    private fun parsePronunciations(jsonText: String?, primary: String?): List<DictionaryPronunciation> {
        if (!jsonText.isNullOrBlank()) {
            val parsed = runCatching {
                val arr = JSONArray(jsonText)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val ipa = obj.optString("ipa", "").trim()
                        if (ipa.isEmpty()) continue
                        val tagsArr = obj.optJSONArray("tags")
                        val tags = if (tagsArr != null) {
                            buildList(tagsArr.length()) {
                                for (t in 0 until tagsArr.length()) {
                                    tagsArr.optString(t).trim().takeIf { it.isNotEmpty() }?.let(::add)
                                }
                            }
                        } else {
                            emptyList()
                        }
                        add(DictionaryPronunciation(ipa, tags))
                    }
                }
            }.getOrDefault(emptyList())
            if (parsed.isNotEmpty()) return parsed
        }
        return if (!primary.isNullOrBlank()) listOf(DictionaryPronunciation(primary)) else emptyList()
    }

    private fun parseJsonStringList(jsonText: String?): List<String> {
        if (jsonText.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(jsonText)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun parseMatchKind(raw: String): DictionaryMatchKind = when (raw.lowercase(Locale.ROOT)) {
        "exact" -> DictionaryMatchKind.EXACT
        "folded" -> DictionaryMatchKind.FOLDED
        "form" -> DictionaryMatchKind.FORM
        "redirect" -> DictionaryMatchKind.REDIRECT
        "stem_fallback" -> DictionaryMatchKind.STEM_FALLBACK
        else -> DictionaryMatchKind.EXACT
    }

    private fun parseRelationType(raw: String): DictionaryRelationType? = when (raw.lowercase(Locale.ROOT)) {
        "synonym" -> DictionaryRelationType.SYNONYM
        "antonym" -> DictionaryRelationType.ANTONYM
        "see_also" -> DictionaryRelationType.SEE_ALSO
        else -> null
    }

    private fun Cursor.getStringOrNull(index: Int): String? = if (isNull(index)) null else getString(index)

    private data class MatchedEntryRow(
        val keyKind: String,
        val matchLabel: String?,
        val priority: Int,
        val entryId: Long,
        val headword: String,
        val langCode: String,
        val pos: String,
        val etymologyNum: Int,
        val pronunciation: String?,
        val pronunciationsJson: String?,
        val etymology: String?,
        val sourceRef: String,
    )
}
