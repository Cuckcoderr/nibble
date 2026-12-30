package dev.readonmob.reader.lookup

import android.content.Context
import android.database.sqlite.SQLiteException
import android.net.Uri
import dev.readonmob.reader.searchedPart
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class OfflineDictionary internal constructor(
    context: Context,
    packsDirectory: File,
    assetSource: DictionaryAssetSource,
    availableSpaceProvider: (File) -> Long = BuiltInDictionaryInstaller::defaultUsableSpaceBytes,
    cacheCapacity: Int = BoundedDictionaryLruCache.DEFAULT_MAX_ENTRIES,
) : Closeable {

    constructor(
        context: Context,
        packsDirectory: File = File(context.filesDir, "dictionaries"),
    ) : this(
        context = context,
        packsDirectory = packsDirectory,
        assetSource = AndroidDictionaryAssetSource(context.assets),
    )

    private val handleMutex = Mutex()
    private val installer = BuiltInDictionaryInstaller(File(packsDirectory, EDITIONS_SUBDIR), assetSource, availableSpaceProvider)
    private val optionalStore = OptionalDictionaryStore(context, File(packsDirectory, OPTIONAL_SUBDIR), availableSpaceProvider)
    private val legacyStore = LegacyJsonDictionaryStore(context, packsDirectory)
    private val resultCache = BoundedDictionaryLruCache<DictionaryCacheKey, List<DictionaryLookupResult>>(cacheCapacity)

    @Volatile
    private var builtInHandle: SqliteDictionaryHandle? = null
    @Volatile
    private var optionalLoaded = false
    private val optionalSqliteHandles = LinkedHashMap<String, SqliteDictionaryHandle>()

    suspend fun ensureBuiltInEditionReady(forceReinstall: Boolean = false): DictionaryInstallResult =
        withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            when (val outcome = installer.ensureInstalled(forceReinstall, ::closeBuiltInHandleSync)) {
                is BuiltInEnsureOutcome.Ready -> {
                    try {
                        val opened = openAndActivateBuiltInHandle(outcome.sqliteFile, outcome.provenance)
                        if (outcome.unpackedNow) evictEditionCache(opened.editionId, opened.language)
                        DictionaryInstallResult.Ready(opened.toPackInfo(true), outcome.unpackedNow, outcome.durationMs)
                    } catch (err: SQLiteException) {
                        val error = DictionaryError.CorruptedEdition(err.message ?: "SQLite open failed")
                        DictionaryInstallResult.Failed(error, null)
                    }
                }
                is BuiltInEnsureOutcome.Failed -> {
                    val preserved = outcome.preservedPriorReceipt?.let { receipt ->
                        val prov = outcome.preservedPriorFile?.let { f ->
                            runCatching { openAndActivateBuiltInHandle(f, null).provenance }.getOrNull()
                        }
                        receipt.toPackInfo(DictionaryEditionStatus.READY, prov)
                    }
                    DictionaryInstallResult.Failed(outcome.error, preserved)
                }
            }
        }

    suspend fun repairBuiltInEdition(): DictionaryInstallResult = ensureBuiltInEditionReady(forceReinstall = true)

    suspend fun installedPacks(): List<DictionaryPackInfo> = withContext(Dispatchers.IO) {
        ensureOptionalEditionsLoaded()
        buildList {
            builtInPackInfoSnapshot()?.let(::add)
            optionalHandles().forEach { add(it.toPackInfo(builtIn = false)) }
            legacyStore.loadAll().forEach { add(it.toPackInfo()) }
        }
    }

    suspend fun lookup(rawQuery: String): List<DictionaryLookupResult> =
        lookupDetailed(rawQuery, DictionaryQueryOptions(includeSuggestionsOnMiss = false)).results

    suspend fun lookupDetailed(
        rawQuery: String,
        options: DictionaryQueryOptions = DictionaryQueryOptions(),
    ): DictionaryLookupOutcome = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        // The dictionaries get the searched part only. The outcome keeps the reader's whole text.
        val searched = searchedPart(rawQuery)
        val normalized = normalizeLookupKey(searched)
        if (normalized.isEmpty()) {
            return@withContext DictionaryLookupOutcome(rawQuery, "", currentActiveEditionIds())
        }

        val targetLang = options.language?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        val targetEditionId = options.editionId?.trim()?.takeIf { it.isNotEmpty() }

        val queriedEditions = ArrayList<String>()
        val results = ArrayList<DictionaryLookupResult>()
        val errors = LinkedHashMap<String, DictionaryError>()
        val activeSqliteHandles = ArrayList<SqliteDictionaryHandle>()

        if (matchesBuiltInFilter(targetLang, targetEditionId)) {
            when (val resolved = resolveBuiltInHandleForQuery()) {
                is ResolvedBuiltIn.Available -> {
                    queriedEditions.add(resolved.handle.editionId)
                    activeSqliteHandles.add(resolved.handle)
                    resolved.upgradeError?.let { (id, err) -> errors[id] = err }
                    querySqliteWithSelfRepair(resolved.handle, true, searched, normalized, options, results, errors)
                }
                is ResolvedBuiltIn.Unavailable -> {
                    queriedEditions.add(resolved.editionId)
                    errors[resolved.editionId] = resolved.error
                }
            }
        }

        ensureOptionalEditionsLoaded()
        val optionalHandles = optionalHandles()
        onOptionalHandlesTaken?.invoke()
        for (handle in optionalHandles) {
            currentCoroutineContext().ensureActive()
            if (!matchesFilter(handle.language, handle.editionId, targetLang, targetEditionId)) continue
            queriedEditions.add(handle.editionId)
            activeSqliteHandles.add(handle)
            querySqliteWithSelfRepair(handle, false, searched, normalized, options, results, errors)
        }

        for (legacy in legacyStore.loadAll()) {
            currentCoroutineContext().ensureActive()
            if (!matchesFilter(legacy.language, legacy.editionId, targetLang, targetEditionId)) continue
            queriedEditions.add(legacy.editionId)
            val key = DictionaryCacheKey(legacy.editionId, legacy.language, normalized, options.limit, options.includeRelations)
            val hits = resultCache.get(key) ?: legacyStore.query(legacy, normalized).also { resultCache.put(key, it) }
            results.addAll(hits)
        }

        val (suggestions, phraseWords) = if (results.isEmpty() && options.includeSuggestionsOnMiss && activeSqliteHandles.isNotEmpty()) {
            collectMissSuggestions(activeSqliteHandles, normalized, options.maxSuggestions)
        } else {
            emptyList<DictionarySuggestion>() to emptyList()
        }

        DictionaryLookupOutcome(rawQuery, normalized, queriedEditions, results, suggestions, phraseWords, errors)
    }

    suspend fun editionProvenance(editionId: String): DictionaryEditionProvenance? =
        withContext(Dispatchers.IO) {
            ensureOptionalEditionsLoaded()
            builtInHandle?.takeIf { it.editionId == editionId }?.provenance
                ?: installer.readManifestOrNull()?.takeIf { it.editionId == editionId }?.provenance
                ?: synchronized(optionalSqliteHandles) { optionalSqliteHandles[editionId]?.provenance }
        }

    suspend fun readEditionCredits(editionId: String): DictionaryCreditsText? = withContext(Dispatchers.IO) {
        ensureOptionalEditionsLoaded()
        installer.readManifestOrNull()?.takeIf { it.editionId == editionId }?.let(installer::readCreditsText)
            ?: optionalStore.readCreditsText(editionId, editionProvenance(editionId))
    }

    suspend fun previewEditionFile(uri: Uri): DictionaryImportPreview = withContext(Dispatchers.IO) {
        val packs = installedPacks()
        val builtInId = installer.readManifestOrNull()?.editionId ?: builtInHandle?.editionId
        optionalStore.previewImport(uri, packs, builtInId)
    }

    suspend fun importEdition(uri: Uri): DictionaryPackInfo = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        ensureOptionalEditionsLoaded()
        if (optionalStore.looksLikeJsonStream(uri)) {
            val parsed = legacyStore.importPack(uri)
            evictEditionCache(parsed.editionId, parsed.language)
            return@withContext parsed.toPackInfo()
        }
        val builtInId = installer.readManifestOrNull()?.editionId ?: builtInHandle?.editionId
        var activatedHandle: SqliteDictionaryHandle? = null
        optionalStore.importFromUri(uri, builtInId) { imported ->
            val fresh = SqliteDictionaryStore.openHandle(imported.sqliteFile, imported.provenance, runQuickCheck = false)
            synchronized(optionalSqliteHandles) { optionalSqliteHandles.put(fresh.editionId, fresh) }?.close()
            evictEditionCache(fresh.editionId, fresh.language)
            activatedHandle = fresh
        }
        checkNotNull(activatedHandle).toPackInfo(builtIn = false)
    }

    suspend fun removeEdition(editionIdOrLanguage: String): Boolean = withContext(Dispatchers.IO) {
        ensureOptionalEditionsLoaded()
        val key = editionIdOrLanguage.trim()
        val builtInId = installer.readManifestOrNull()?.editionId ?: builtInHandle?.editionId
        if (key.isEmpty() || key == builtInId || key.equals("en", ignoreCase = true)) return@withContext false
        if (key.startsWith("legacy-json:")) return@withContext removePack(key.removePrefix("legacy-json:"))
        val removedPersisted = optionalStore.deactivateAndRemove(key) {
            unregisterSqliteEdition(key)
        }
        if (removedPersisted) return@withContext true
        if (unregisterSqliteEdition(key)) return@withContext true
        removePack(key)
    }

    /** For tests: runs after a lookup has copied the optional handles and before it asks them. */
    internal var onOptionalHandlesTaken: (suspend () -> Unit)? = null

    /** For tests: runs after a dictionary has answered and before the answer is kept. */
    internal var onLookedUp: (suspend () -> Unit)? = null

    internal fun setOptionalStoreTestHooks(
        onBeforeRegistryCommit: (() -> Unit)? = null,
        onAfterRegistryCommit: (() -> Unit)? = null,
    ) = optionalStore.setTestHooks(onBeforeRegistryCommit, onAfterRegistryCommit)

    suspend fun registerSqliteEdition(
        sqliteFile: File,
        provenanceOverride: DictionaryEditionProvenance? = null,
    ): DictionaryPackInfo = withContext(Dispatchers.IO) {
        ensureOptionalEditionsLoaded()
        val validation = SqliteDictionaryStore.validateDatabaseFile(sqliteFile, runQuickCheck = true)
        if (validation is SqliteEditionValidationResult.Invalid) throw IOException(validation.error.message)
        val handle = SqliteDictionaryStore.openHandle(sqliteFile, provenanceOverride, runQuickCheck = false)
        if (handle.editionId == builtInEditionId()) {
            handle.close()
            throw IllegalArgumentException("Built-in dictionary edition cannot be overwritten.")
        }
        synchronized(optionalSqliteHandles) { optionalSqliteHandles.put(handle.editionId, handle) }?.close()
        evictEditionCache(handle.editionId, handle.language)
        handle.toPackInfo(builtIn = false)
    }

    suspend fun unregisterSqliteEdition(editionId: String): Boolean = withContext(Dispatchers.IO) {
        if (editionId == builtInEditionId()) return@withContext false
        val removed = synchronized(optionalSqliteHandles) { optionalSqliteHandles.remove(editionId) }
            ?: return@withContext false
        removed.close()
        resultCache.evictWhere { it.editionId == editionId }
        true
    }

    private fun builtInEditionId(): String? = installer.readManifestOrNull()?.editionId ?: builtInHandle?.editionId

    suspend fun importPack(uri: Uri): DictionaryPackInfo = importEdition(uri)

    suspend fun removePack(language: String): Boolean = withContext(Dispatchers.IO) {
        val clean = language.trim().lowercase(Locale.ROOT)
        val deleted = legacyStore.removePack(clean)
        if (deleted) resultCache.evictWhere { it.language == clean }
        deleted
    }

    fun cacheStats(): DictionaryCacheStats = resultCache.stats()

    override fun close() {
        closeBuiltInHandleSync()
        legacyStore.clearCache()
        val toClose = synchronized(optionalSqliteHandles) {
            optionalSqliteHandles.values.toList().also { optionalSqliteHandles.clear() }
        }
        toClose.forEach { it.close() }
        resultCache.clear()
    }

    private sealed interface ResolvedBuiltIn {
        data class Available(val handle: SqliteDictionaryHandle, val upgradeError: Pair<String, DictionaryError>? = null) : ResolvedBuiltIn
        data class Unavailable(val editionId: String, val error: DictionaryError) : ResolvedBuiltIn
    }

    private suspend fun resolveBuiltInHandleForQuery(): ResolvedBuiltIn {
        val current = builtInHandle
        val snap = installer.inspectStatus()
        if (current != null && current.isOpen &&
            snap.status == DictionaryEditionStatus.READY &&
            snap.activeSqliteFile?.absolutePath == current.file.absolutePath
        ) {
            return ResolvedBuiltIn.Available(current)
        }
        val fallbackId = snap.manifest?.editionId ?: BUILT_IN_FALLBACK_ID
        return when (val outcome = installer.ensureInstalled(false, ::closeBuiltInHandleSync)) {
            is BuiltInEnsureOutcome.Ready -> runCatching {
                ResolvedBuiltIn.Available(openAndActivateBuiltInHandle(outcome.sqliteFile, outcome.provenance))
            }.getOrElse {
                when (val repaired = installer.ensureInstalled(true, ::closeBuiltInHandleSync)) {
                    is BuiltInEnsureOutcome.Ready -> {
                        val h = openAndActivateBuiltInHandle(repaired.sqliteFile, repaired.provenance)
                        evictEditionCache(h.editionId, h.language)
                        ResolvedBuiltIn.Available(h)
                    }
                    is BuiltInEnsureOutcome.Failed -> ResolvedBuiltIn.Unavailable(fallbackId, repaired.error)
                }
            }
            is BuiltInEnsureOutcome.Failed -> {
                val priorHandle = outcome.preservedPriorFile?.let { file ->
                    runCatching { openAndActivateBuiltInHandle(file, null) }.getOrNull()
                }
                if (priorHandle != null) {
                    ResolvedBuiltIn.Available(priorHandle, fallbackId to outcome.error)
                } else {
                    ResolvedBuiltIn.Unavailable(fallbackId, outcome.error)
                }
            }
        }
    }

    private suspend fun querySqliteWithSelfRepair(
        handle: SqliteDictionaryHandle,
        isBuiltIn: Boolean,
        rawQuery: String,
        normalized: String,
        options: DictionaryQueryOptions,
        resultsOut: MutableList<DictionaryLookupResult>,
        errorsOut: MutableMap<String, DictionaryError>,
    ) {
        val cacheKey = DictionaryCacheKey(handle.editionId, handle.language, normalized, options.limit, options.includeRelations, handle.number)
        resultCache.get(cacheKey)?.let { resultsOut.addAll(it); return }

        try {
            val hits = handle.lookup(rawQuery, options.limit, options.includeRelations)
            onLookedUp?.invoke()
            resultCache.put(cacheKey, hits)
            resultsOut.addAll(hits)
        } catch (err: SQLiteException) {
            if (!isBuiltIn) {
                if (!handle.isOpen) {
                    // The map changes before an old handle is closed, so a closed handle is never the current one.
                    val current = synchronized(optionalSqliteHandles) { optionalSqliteHandles[handle.editionId] }
                    if (current != null && current !== handle) {
                        querySqliteWithSelfRepair(current, false, rawQuery, normalized, options, resultsOut, errorsOut)
                    }
                    return
                }
                errorsOut[handle.editionId] = DictionaryError.CorruptedEdition(err.message ?: "SQLite lookup failed")
                return
            }
            when (val repaired = installer.ensureInstalled(forceReinstall = handle.isOpen, ::closeBuiltInHandleSync)) {
                is BuiltInEnsureOutcome.Ready -> try {
                    val fresh = openAndActivateBuiltInHandle(repaired.sqliteFile, repaired.provenance)
                    evictEditionCache(fresh.editionId, fresh.language)
                    val retryHits = fresh.lookup(rawQuery, options.limit, options.includeRelations)
                    resultCache.put(cacheKey.copy(editionId = fresh.editionId, language = fresh.language, handleNumber = fresh.number), retryHits)
                    resultsOut.addAll(retryHits)
                } catch (retryErr: SQLiteException) {
                    errorsOut[handle.editionId] = DictionaryError.CorruptedEdition(retryErr.message ?: "Lookup failed after repair")
                }
                is BuiltInEnsureOutcome.Failed -> errorsOut[handle.editionId] = repaired.error
            }
        }
    }

    private suspend fun collectMissSuggestions(
        handles: List<SqliteDictionaryHandle>,
        normalized: String,
        maxSuggestions: Int,
    ): Pair<List<DictionarySuggestion>, List<String>> {
        val suggestions = ArrayList<DictionarySuggestion>()
        val phraseWords = LinkedHashSet<String>()
        val seen = HashSet<String>()
        for (handle in handles) {
            currentCoroutineContext().ensureActive()
            runCatching { handle.suggestOnMiss(normalized, maxSuggestions) }.getOrNull()?.let { (suggs, words) ->
                for (s in suggs) {
                    if (suggestions.size < maxSuggestions && seen.add("${s.language}:${s.headword.lowercase(Locale.ROOT)}")) {
                        suggestions.add(s)
                    }
                }
                phraseWords.addAll(words)
            }
        }
        return suggestions to phraseWords.toList()
    }

    private suspend fun openAndActivateBuiltInHandle(
        sqliteFile: File,
        provenanceOverride: DictionaryEditionProvenance?,
    ): SqliteDictionaryHandle = handleMutex.withLock {
        val existing = builtInHandle
        if (existing != null && existing.isOpen && existing.file.absolutePath == sqliteFile.absolutePath) {
            return@withLock existing
        }
        val opened = SqliteDictionaryStore.openHandle(sqliteFile, provenanceOverride, runQuickCheck = false)
        existing?.close()
        builtInHandle = opened
        opened
    }

    private fun closeBuiltInHandleSync() {
        builtInHandle?.close()
        builtInHandle = null
    }

    private fun matchesBuiltInFilter(targetLang: String?, targetEditionId: String?): Boolean {
        val snap = installer.inspectStatus()
        val lang = snap.activeReceipt?.language ?: snap.manifest?.language ?: "en"
        val ids = setOfNotNull(snap.activeReceipt?.editionId, snap.manifest?.editionId)
        return (targetLang == null || targetLang == lang) && (targetEditionId == null || targetEditionId in ids)
    }

    private fun matchesFilter(lang: String, editionId: String, targetLang: String?, targetEditionId: String?): Boolean =
        (targetLang == null || lang == targetLang) && (targetEditionId == null || editionId == targetEditionId)

    private fun builtInPackInfoSnapshot(): DictionaryPackInfo? {
        val snap = installer.inspectStatus()
        val manifest = snap.manifest
        val receipt = snap.activeReceipt
        return when {
            receipt != null && snap.activeSqliteFile != null && receipt.editionId == manifest?.editionId ->
                manifest.toPackInfo(snap.status)
            receipt != null && snap.activeSqliteFile != null -> receipt.toPackInfo(DictionaryEditionStatus.READY)
            manifest != null -> manifest.toPackInfo(snap.status)
            receipt != null -> receipt.toPackInfo(DictionaryEditionStatus.NEEDS_REPAIR)
            else -> null
        }
    }

    /** A copy, because [close] can empty the map while a caller walks through it. */
    private fun optionalHandles(): List<SqliteDictionaryHandle> =
        synchronized(optionalSqliteHandles) { optionalSqliteHandles.values.toList() }

    private fun currentActiveEditionIds(): List<String> = buildList {
        builtInPackInfoSnapshot()?.editionId?.takeIf { it.isNotEmpty() }?.let(::add)
        synchronized(optionalSqliteHandles) { addAll(optionalSqliteHandles.keys) }
        legacyStore.loadAll().forEach { add(it.editionId) }
    }

    private suspend fun ensureOptionalEditionsLoaded() {
        if (optionalLoaded) return
        handleMutex.withLock {
            if (optionalLoaded) return
            val builtInId = installer.readManifestOrNull()?.editionId ?: builtInHandle?.editionId
            for (record in optionalStore.recoverAndListPersisted()) {
                val loaded = synchronized(optionalSqliteHandles) { record.editionId in optionalSqliteHandles }
                if (record.editionId == builtInId || loaded) continue
                val file = optionalStore.sqliteFileFor(record) ?: continue
                if (!file.isFile) continue
                runCatching { SqliteDictionaryStore.openHandle(file, null, runQuickCheck = false) }
                    .getOrNull()
                    ?.let { handle -> synchronized(optionalSqliteHandles) { optionalSqliteHandles[handle.editionId] = handle } }
            }
            optionalLoaded = true
        }
    }

    private fun evictEditionCache(editionId: String, language: String) {
        resultCache.evictWhere { it.editionId == editionId || it.language == language }
    }

    companion object {
        private const val EDITIONS_SUBDIR = "editions"
        private const val OPTIONAL_SUBDIR = "optional"
        private const val BUILT_IN_FALLBACK_ID = "en-wiktionary-compact-2026-10-01"

        fun normalizeToken(input: String): String = normalizeLegacyToken(input)
        fun extractWords(passage: String): List<String> = extractPassageWords(passage)
        internal fun stemCandidates(word: String): List<String> = legacyStemCandidates(word)
        fun normalizeLookupKey(raw: String): String = dev.readonmob.reader.lookup.normalizeLookupKey(raw)
        fun foldLookupKey(normalizedKey: String): String = dev.readonmob.reader.lookup.foldLookupKey(normalizedKey)
    }
}
