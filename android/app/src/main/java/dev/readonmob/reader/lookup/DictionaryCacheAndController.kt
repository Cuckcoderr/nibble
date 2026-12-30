package dev.readonmob.reader.lookup

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class DictionaryCacheKey(
    val editionId: String,
    val language: String,
    val normalizedQuery: String,
    val limit: Int,
    val includeRelations: Boolean,
    /** Which open handle answered, so a replaced dictionary cannot serve its old answer. 0 for the old JSON packs. */
    val handleNumber: Long = 0L,
)

internal class BoundedDictionaryLruCache<K : Any, V : Any>(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    init {
        require(maxEntries > 0) { "Cache capacity must be positive." }
    }

    private val lock = Any()
    private var hitCount = 0L
    private var missCount = 0L
    private var evictionCount = 0L

    private val map = object : LinkedHashMap<K, V>(maxEntries + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean {
            val evict = size > maxEntries
            if (evict) evictionCount++
            return evict
        }
    }

    fun get(key: K): V? = synchronized(lock) {
        val value = map[key]
        if (value != null) {
            hitCount++
        } else {
            missCount++
        }
        value
    }

    fun put(key: K, value: V) = synchronized(lock) {
        map[key] = value
    }

    fun evictWhere(predicate: (K) -> Boolean) = synchronized(lock) {
        val iterator = map.entries.iterator()
        while (iterator.hasNext()) {
            if (predicate(iterator.next().key)) {
                iterator.remove()
            }
        }
    }

    fun clear() = synchronized(lock) {
        map.clear()
    }

    fun size(): Int = synchronized(lock) { map.size }

    fun stats(): DictionaryCacheStats = synchronized(lock) {
        DictionaryCacheStats(
            size = map.size,
            maxEntries = maxEntries,
            hits = hitCount,
            misses = missCount,
            evictions = evictionCount,
        )
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 128
    }
}

/**
 * Query owner for UI and Search callers.
 * Binds every Loading / Match / Miss / Error state to its queryId and edition set,
 * cancels superseded work immediately, and discards stale late responses.
 */
internal class DictionaryLookupController(
    private val scope: CoroutineScope,
    private val lookupDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val currentEditionIds: () -> List<String> = { emptyList() },
    private val isBuiltInInstallPending: () -> Boolean = { false },
    private val executeLookup: suspend (String, DictionaryQueryOptions) -> DictionaryLookupOutcome,
) {
    private val querySequence = AtomicLong(0L)
    private val mutableState = MutableStateFlow<DictionaryQueryState>(DictionaryQueryState.Idle)
    val state: StateFlow<DictionaryQueryState> = mutableState.asStateFlow()

    @Volatile
    private var activeQueryId: Long = 0L
    private var activeJob: Job? = null
    private var lastRawQuery: String = ""
    private var lastOptions: DictionaryQueryOptions = DictionaryQueryOptions()

    fun submitQuery(rawQuery: String, options: DictionaryQueryOptions = DictionaryQueryOptions()) {
        val normalized = normalizeLookupKey(rawQuery)
        lastRawQuery = rawQuery
        lastOptions = options
        if (normalized.isEmpty()) {
            clear()
            return
        }

        val queryId = querySequence.incrementAndGet()
        activeQueryId = queryId
        activeJob?.cancel()

        val initialEditions = currentEditionIds()
        mutableState.value = DictionaryQueryState.Loading(
            queryId = queryId,
            rawQuery = rawQuery,
            normalizedQuery = normalized,
            editionIds = initialEditions,
            installingBuiltIn = isBuiltInInstallPending(),
        )

        activeJob = scope.launch {
            try {
                val outcome = withContext(lookupDispatcher) {
                    executeLookup(rawQuery, options)
                }
                if (activeQueryId != queryId) return@launch
                mutableState.value = outcome.toQueryState(queryId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (activeQueryId != queryId) return@launch
                mutableState.value = DictionaryQueryState.Error(
                    queryId = queryId,
                    rawQuery = rawQuery,
                    normalizedQuery = normalized,
                    editionIds = currentEditionIds(),
                    error = DictionaryError.IoFailure(error.message ?: error::class.java.simpleName),
                )
            }
        }
    }

    fun retry() {
        if (lastRawQuery.isNotBlank()) {
            submitQuery(lastRawQuery, lastOptions)
        }
    }

    fun invalidateForEditionChange(reRunActiveQuery: Boolean = true) {
        if (reRunActiveQuery && lastRawQuery.isNotBlank()) {
            submitQuery(lastRawQuery, lastOptions)
        } else {
            cancel()
        }
    }

    fun cancel() {
        activeQueryId = querySequence.incrementAndGet()
        activeJob?.cancel()
        activeJob = null
    }

    fun clear() {
        cancel()
        lastRawQuery = ""
        mutableState.value = DictionaryQueryState.Idle
    }

    private fun DictionaryLookupOutcome.toQueryState(queryId: Long): DictionaryQueryState = when {
        isBlank -> DictionaryQueryState.Idle
        isMatch -> DictionaryQueryState.Match(
            queryId = queryId,
            rawQuery = rawQuery,
            normalizedQuery = normalizedQuery,
            editionIds = editionIds,
            results = results,
            partialErrors = errors,
        )
        isFatalError -> DictionaryQueryState.Error(
            queryId = queryId,
            rawQuery = rawQuery,
            normalizedQuery = normalizedQuery,
            editionIds = editionIds,
            error = errors.values.first(),
        )
        else -> DictionaryQueryState.Miss(
            queryId = queryId,
            rawQuery = rawQuery,
            normalizedQuery = normalizedQuery,
            editionIds = editionIds,
            suggestions = suggestions,
            phraseWordSuggestions = phraseWordSuggestions,
            partialErrors = errors,
        )
    }
}
