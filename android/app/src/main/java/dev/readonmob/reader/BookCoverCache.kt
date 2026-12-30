package dev.readonmob.reader

import kotlin.math.roundToInt

internal data class CoverRevision(
    val lastModifiedMillis: Long,
    val byteLength: Long,
    val sourceTag: String = "",
)

internal data class BookCoverCacheKey(
    val editionId: String,
    val revision: CoverRevision,
    val targetWidthPx: Int,
    val targetHeightPx: Int,
    val look: CoverLook = CoverLook.Unknown,
    val dark: Boolean = false,
    /** The title and author, which appear on a book without a cover picture. */
    val words: String = "",
)

internal object BookCoverSizing {
    const val COVER_HEIGHT_RATIO: Float = 1.3f

    fun targetPixelSize(widthDp: Float, density: Float): Pair<Int, Int> {
        val safeWidth = widthDp.coerceAtLeast(1f)
        val safeDensity = density.coerceAtLeast(0.5f)
        val targetWidth = (safeWidth * safeDensity).roundToInt().coerceAtLeast(1)
        val targetHeight = (safeWidth * COVER_HEIGHT_RATIO * safeDensity).roundToInt().coerceAtLeast(1)
        return targetWidth to targetHeight
    }

    fun calculateFitDimensions(
        srcWidth: Int,
        srcHeight: Int,
        maxWidth: Int,
        maxHeight: Int,
    ): Pair<Int, Int> {
        if (srcWidth <= 0 || srcHeight <= 0 || maxWidth <= 0 || maxHeight <= 0) return 0 to 0
        if (srcWidth <= maxWidth && srcHeight <= maxHeight) return srcWidth to srcHeight
        val scale = minOf(maxWidth.toFloat() / srcWidth.toFloat(), maxHeight.toFloat() / srcHeight.toFloat())
        val fitWidth = (srcWidth * scale).roundToInt().coerceIn(1, maxWidth)
        val fitHeight = (srcHeight * scale).roundToInt().coerceIn(1, maxHeight)
        return fitWidth to fitHeight
    }

    fun calculateInSampleSize(
        srcWidth: Int,
        srcHeight: Int,
        reqWidth: Int,
        reqHeight: Int,
    ): Int {
        if (srcWidth <= 0 || srcHeight <= 0 || reqWidth <= 0 || reqHeight <= 0) return 1
        val (fitWidth, fitHeight) = calculateFitDimensions(srcWidth, srcHeight, reqWidth, reqHeight)
        if (fitWidth <= 0 || fitHeight <= 0) return 1
        if (srcWidth <= fitWidth && srcHeight <= fitHeight) return 1
        var sample = 1
        val halfWidth = srcWidth / 2
        val halfHeight = srcHeight / 2
        while (halfWidth / sample >= fitWidth && halfHeight / sample >= fitHeight) {
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }
}

internal class BoundedCoverCache<V : Any>(
    val maxBytes: Int,
) {
    init {
        require(maxBytes > 0) { "maxBytes must be positive" }
    }

    private data class SlotKey(
        val editionId: String,
        val targetWidthPx: Int,
        val targetHeightPx: Int,
        val dark: Boolean,
        val words: String,
    )

    private data class CacheEntry<V>(
        val value: V,
        val sizeBytes: Int,
    )

    private val lock = Any()
    private val entries = LinkedHashMap<BookCoverCacheKey, CacheEntry<V>>(16, 0.75f, true)
    private val latestBySlot = HashMap<SlotKey, BookCoverCacheKey>()
    private var bytesUsed = 0

    val currentBytes: Int
        get() = synchronized(lock) { bytesUsed }

    val entryCount: Int
        get() = synchronized(lock) { entries.size }

    fun get(key: BookCoverCacheKey): V? = synchronized(lock) {
        entries[key]?.value
    }

    fun peekLatestForSlot(
        editionId: String,
        targetWidthPx: Int,
        targetHeightPx: Int,
        dark: Boolean = false,
        words: String = "",
    ): Pair<BookCoverCacheKey, V>? = synchronized(lock) {
        val slot = SlotKey(editionId, targetWidthPx, targetHeightPx, dark, words)
        val key = latestBySlot[slot] ?: return null
        val entry = entries[key] ?: run {
            latestBySlot.remove(slot)
            return null
        }
        key to entry.value
    }

    fun put(key: BookCoverCacheKey, value: V, sizeBytes: Int) = synchronized(lock) {
        val safeBytes = sizeBytes.coerceAtLeast(1)
        val slot = key.toSlotKey()
        removeSlotLocked(slot)
        if (safeBytes > maxBytes) return@synchronized

        val replaced = entries.put(key, CacheEntry(value, safeBytes))
        if (replaced != null) {
            bytesUsed -= replaced.sizeBytes
        }
        latestBySlot[slot] = key
        bytesUsed += safeBytes
        trimLocked(maxBytes)
    }

    /** Lets the entries go that were not used for the longest time, until the rest fits in [bytes]. */
    fun trimTo(bytes: Int) = synchronized(lock) { trimLocked(bytes) }

    fun clear() = synchronized(lock) {
        entries.clear()
        latestBySlot.clear()
        bytesUsed = 0
    }

    private fun removeSlotLocked(slot: SlotKey) {
        val previousKey = latestBySlot.remove(slot) ?: return
        val removed = entries.remove(previousKey)
        if (removed != null) {
            bytesUsed -= removed.sizeBytes
        }
    }

    private fun trimLocked(bytes: Int) {
        val iterator = entries.entries.iterator()
        while (bytesUsed > bytes && iterator.hasNext()) {
            val (eldestKey, eldestEntry) = iterator.next()
            iterator.remove()
            bytesUsed -= eldestEntry.sizeBytes
            val slot = eldestKey.toSlotKey()
            if (latestBySlot[slot] == eldestKey) {
                latestBySlot.remove(slot)
            }
        }
    }

    private fun BookCoverCacheKey.toSlotKey(): SlotKey = SlotKey(
        editionId = editionId,
        targetWidthPx = targetWidthPx,
        targetHeightPx = targetHeightPx,
        dark = dark,
        words = words,
    )
}
