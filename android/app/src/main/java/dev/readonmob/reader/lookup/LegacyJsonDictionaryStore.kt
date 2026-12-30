package dev.readonmob.reader.lookup

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import org.json.JSONObject

internal data class LegacyDictionaryEntry(
    val headword: String,
    val pronunciation: String?,
    val meanings: List<String>,
)

internal data class LegacyJsonPack(
    val language: String,
    val displayName: String,
    val editionId: String,
    val entries: Map<String, LegacyDictionaryEntry>,
    val foldedEntries: Map<String, LegacyDictionaryEntry>,
    val sizeBytes: Long,
) {
    fun toPackInfo(): DictionaryPackInfo = DictionaryPackInfo(
        language = language,
        displayName = displayName,
        entryCount = entries.size,
        builtIn = false,
        editionId = editionId,
        languageName = displayName,
        senseCount = entries.values.sumOf { it.meanings.size },
        lookupKeyCount = entries.size,
        installedSizeBytes = sizeBytes,
        format = DictionaryEditionFormat.LEGACY_JSON,
        status = DictionaryEditionStatus.READY,
    )
}

internal class LegacyJsonDictionaryStore(
    private val context: Context,
    private val packsDirectory: File,
    private val rename: (File, File) -> Boolean = File::renameTo,
) {
    private val lock = Any()
    private var cachedPacks: List<LegacyJsonPack>? = null

    fun loadAll(): List<LegacyJsonPack> {
        synchronized(lock) { cachedPacks?.let { return it } }
        val loaded = ArrayList<LegacyJsonPack>()
        if (packsDirectory.isDirectory) {
            packsDirectory.listFiles { file -> file.isFile && file.extension.equals("json", ignoreCase = true) }
                .orEmpty()
                .sortedBy { it.name }
                .forEach { file ->
                    if (file.length() <= MAX_LEGACY_JSON_BYTES) {
                        runCatching { parsePack(file.readText(Charsets.UTF_8)) }
                            .getOrNull()
                            ?.takeIf { pack -> pack.language != "en" && loaded.none { it.language == pack.language } }
                            ?.let(loaded::add)
                    }
                }
        }
        synchronized(lock) { cachedPacks = loaded }
        return loaded
    }

    fun importPack(uri: Uri): LegacyJsonPack {
        val raw = readBoundedUtf8(uri, MAX_LEGACY_JSON_BYTES)
        val parsed = parsePack(raw)
        require(parsed.language != "en") { "Built-in English dictionary cannot be overwritten." }
        if (!packsDirectory.mkdirs() && !packsDirectory.isDirectory) {
            throw IOException("Couldn't create dictionary directory")
        }
        val target = File(packsDirectory, "${parsed.language}.json")
        val tmp = File(packsDirectory, "${parsed.language}.json.tmp.${UUID.randomUUID().toString().take(8)}")
        try {
            tmp.writeText(raw, Charsets.UTF_8)
            replace(tmp, target)
        } finally {
            if (tmp.exists()) tmp.delete()
        }
        clearCache()
        return parsed
    }

    private fun replace(tmp: File, target: File) {
        // Android replaces the file in one step. The rest is for file systems that do not.
        if (rename(tmp, target)) return
        val backup = File(target.parentFile, "${target.name}.bak")
        backup.delete()
        val moved = target.exists() && rename(target, backup)
        if (rename(tmp, target)) {
            if (moved) backup.delete()
            return
        }
        if (moved && !target.exists()) rename(backup, target)
        throw IOException("Couldn't save imported dictionary pack.")
    }

    fun removePack(language: String): Boolean {
        val clean = language.trim().lowercase(Locale.ROOT)
        if (clean == "en" || !isValidLanguageCode(clean)) return false
        val deleted = File(packsDirectory, "$clean.json").delete()
        clearCache()
        return deleted
    }

    fun query(pack: LegacyJsonPack, normalized: String): List<DictionaryLookupResult> {
        val dotTrimmed = normalized.trim('.')
        val folded = foldLookupKey(dotTrimmed.ifEmpty { normalized })
        val exactMatch = pack.entries[normalized] ?: pack.entries[dotTrimmed]
        val matchedEntry = exactMatch ?: pack.foldedEntries[folded] ?: return emptyList()
        val matchKind = if (exactMatch != null) DictionaryMatchKind.EXACT else DictionaryMatchKind.FOLDED
        val senses = matchedEntry.meanings.mapIndexed { idx, gloss ->
            DictionarySense(order = idx + 1, gloss = gloss)
        }
        return listOf(
            DictionaryLookupResult(
                headword = matchedEntry.headword,
                language = pack.language,
                languageName = pack.displayName,
                pronunciation = matchedEntry.pronunciation,
                meanings = matchedEntry.meanings,
                editionId = pack.editionId,
                editionName = pack.displayName,
                matchKind = matchKind,
                senses = senses,
            ),
        )
    }

    fun clearCache() {
        synchronized(lock) { cachedPacks = null }
    }

    private fun parsePack(jsonText: String): LegacyJsonPack {
        val root = JSONObject(jsonText)
        val language = root.getString("language").trim().lowercase(Locale.ROOT)
        require(isValidLanguageCode(language)) { "Invalid dictionary language code." }
        val name = root.optString("name", language).trim().ifEmpty { language }
        val entriesObject = root.getJSONObject("entries")
        val entries = LinkedHashMap<String, LegacyDictionaryEntry>(entriesObject.length())
        val foldedEntries = LinkedHashMap<String, LegacyDictionaryEntry>(entriesObject.length())
        val keys = entriesObject.keys()
        while (keys.hasNext()) {
            val rawKey = keys.next()
            val headword = rawKey.trim()
            val normKey = normalizeLookupKey(rawKey)
            if (normKey.isEmpty()) continue
            val item = entriesObject.getJSONObject(rawKey)
            val pronunciation = item.optString("pronunciation", "").trim().takeIf { it.isNotEmpty() }
            val meaningsArray = item.getJSONArray("meanings")
            val meanings = buildList {
                for (i in 0 until meaningsArray.length()) {
                    meaningsArray.optString(i).trim().takeIf { it.isNotEmpty() }?.let(::add)
                }
            }
            if (meanings.isNotEmpty()) {
                val entry = LegacyDictionaryEntry(headword, pronunciation, meanings)
                entries[normKey] = entry
                val folded = foldLookupKey(normKey)
                if (folded.isNotEmpty() && folded !in foldedEntries) {
                    foldedEntries[folded] = entry
                }
            }
        }
        require(entries.isNotEmpty()) { "Dictionary pack contains no entries." }
        return LegacyJsonPack(
            language = language,
            displayName = name,
            editionId = "legacy-json:$language",
            entries = entries,
            foldedEntries = foldedEntries,
            sizeBytes = jsonText.toByteArray(Charsets.UTF_8).size.toLong(),
        )
    }

    private fun readBoundedUtf8(uri: Uri, maxBytes: Long): String {
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Couldn't read dictionary file")
        stream.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > maxBytes) {
                    throw IOException("Legacy JSON dictionary exceeds ${maxBytes / (1024 * 1024)} MiB limit.")
                }
                out.write(buffer, 0, n)
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }

    companion object {
        const val MAX_LEGACY_JSON_BYTES = 16L * 1024L * 1024L
    }
}
