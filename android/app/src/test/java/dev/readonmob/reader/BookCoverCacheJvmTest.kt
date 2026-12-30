package dev.readonmob.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookCoverCacheJvmTest {

    @Test
    fun calculatesBoundedInSampleSizeWithoutUpscalingAndPreservesAspectFit() {
        // Small source should not be downsampled or upscaled.
        assertEquals(1, BookCoverSizing.calculateInSampleSize(120, 168, 240, 336))
        assertEquals(120 to 168, BookCoverSizing.calculateFitDimensions(120, 168, 240, 336))

        // Large portrait jacket downsamples by power of two for slot.
        assertEquals(4, BookCoverSizing.calculateInSampleSize(1200, 1800, 240, 336))
        // Aspect-fit preserves 2:3 ratio inside 240x336 (height-limited: 224x336).
        assertEquals(224 to 336, BookCoverSizing.calculateFitDimensions(1200, 1800, 240, 336))

        // Wide landscape cover fits width-limited without cropping or stretching.
        assertEquals(240 to 120, BookCoverSizing.calculateFitDimensions(1600, 800, 240, 336))

        // Square cover fits width-limited (240x240) inside 240x336.
        assertEquals(240 to 240, BookCoverSizing.calculateFitDimensions(1000, 1000, 240, 336))

        // Degenerate dimensions fall back safely.
        assertEquals(1, BookCoverSizing.calculateInSampleSize(0, 100, 240, 336))
        assertEquals(1, BookCoverSizing.calculateInSampleSize(100, 100, 0, 336))
    }

    @Test
    fun keysCacheByEditionRevisionAndTargetSize() {
        val cache = BoundedCoverCache<String>(maxBytes = 10_000)
        val rev1 = CoverRevision(lastModifiedMillis = 1000L, byteLength = 512L)
        val rev2 = CoverRevision(lastModifiedMillis = 2000L, byteLength = 600L)

        val editionASmall = BookCoverCacheKey("edition-a", rev1, 100, 140)
        val editionALarge = BookCoverCacheKey("edition-a", rev1, 300, 420)
        val editionBSmall = BookCoverCacheKey("edition-b", rev1, 100, 140)
        val editionARevisedSmall = BookCoverCacheKey("edition-a", rev2, 100, 140)

        cache.put(editionASmall, "a-small-v1", sizeBytes = 1000)
        cache.put(editionALarge, "a-large-v1", sizeBytes = 2000)
        cache.put(editionBSmall, "b-small-v1", sizeBytes = 1000)

        assertEquals("a-small-v1", cache.get(editionASmall))
        assertEquals("a-large-v1", cache.get(editionALarge))
        assertEquals("b-small-v1", cache.get(editionBSmall))
        assertNull(cache.get(editionARevisedSmall))

        // Replacing revision for edition-a small slot supersedes v1 while preserving large slot and edition-b.
        cache.put(editionARevisedSmall, "a-small-v2", sizeBytes = 1200)
        assertNull(cache.get(editionASmall))
        assertEquals("a-small-v2", cache.get(editionARevisedSmall))
        assertEquals("a-large-v1", cache.get(editionALarge))
        assertEquals("b-small-v1", cache.get(editionBSmall))
        assertEquals(4200, cache.currentBytes)
        assertEquals(editionARevisedSmall to "a-small-v2", cache.peekLatestForSlot("edition-a", 100, 140))
        assertNull("Another book never borrows it", cache.peekLatestForSlot("edition-a", 100, 140, words = "Other"))
        assertNull("Dark never borrows the light drawing", cache.peekLatestForSlot("edition-a", 100, 140, dark = true))
    }

    @Test
    fun evictsLeastRecentlyUsedEntriesWithinByteBudget() {
        val cache = BoundedCoverCache<String>(maxBytes = 2500)
        val rev = CoverRevision(lastModifiedMillis = 100L, byteLength = 50L)
        val k1 = BookCoverCacheKey("e1", rev, 100, 140)
        val k2 = BookCoverCacheKey("e2", rev, 100, 140)
        val k3 = BookCoverCacheKey("e3", rev, 100, 140)

        cache.put(k1, "one", sizeBytes = 1000)
        cache.put(k2, "two", sizeBytes = 1000)
        // Touch k1 so k2 becomes least recently used.
        assertEquals("one", cache.get(k1))

        cache.put(k3, "three", sizeBytes = 1000)
        assertEquals("one", cache.get(k1))
        assertNull(cache.get(k2))
        assertEquals("three", cache.get(k3))
        assertTrue(cache.currentBytes <= cache.maxBytes)

        // Entries larger than maxBytes are not cached and never corrupt accounting.
        val huge = BookCoverCacheKey("huge", rev, 800, 1120)
        cache.put(huge, "too-big", sizeBytes = 5000)
        assertNull(cache.get(huge))
        assertEquals(2000, cache.currentBytes)
    }

    @Test
    fun givesBackTheCoversThatWereNotSeenForTheLongestTime() {
        val cache = BoundedCoverCache<String>(maxBytes = 4000)
        val rev = CoverRevision(lastModifiedMillis = 100L, byteLength = 50L)
        val keys = (1..4).map { BookCoverCacheKey("e$it", rev, 100, 140) }
        keys.forEach { cache.put(it, it.editionId, sizeBytes = 1000) }
        cache.peekLatestForSlot("e1", 100, 140)

        cache.trimTo(2000)

        assertEquals(listOf("e1", null, null, "e4"), keys.map { cache.get(it) })
        assertEquals(2000, cache.currentBytes)
        assertNull(cache.peekLatestForSlot("e2", 100, 140))
        cache.put(keys[1], "again", sizeBytes = 1000)
        assertEquals("Its room is the same as before", 3, cache.entryCount)
    }

    @Test
    fun targetPixelSizeReservesStandardAspectRatio() {
        val (w, h) = BookCoverSizing.targetPixelSize(widthDp = 120f, density = 2f)
        assertEquals(240, w)
        assertEquals(312, h)
    }
}
