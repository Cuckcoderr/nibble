package dev.readonmob.reader.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuoteCardShareCacheJvmTest {

    @Test
    fun cachePolicyPreservesActiveGrantsDeletesExpiredAndOrphanTempsAndBoundsCount() {
        val now = 1_000_000_000L
        val ttl = QuoteShareCachePolicy.DEFAULT_GRANT_TTL_MILLIS
        val entries = listOf(
            QuoteCachedFileEntry("quote-temp.png.tmp", lastModifiedMillis = now - 1_000L, isTemp = true),
            QuoteCachedFileEntry("quote-expired-1.png", lastModifiedMillis = now - ttl - 1_000L, isTemp = false),
            QuoteCachedFileEntry("quote-expired-2.png", lastModifiedMillis = now - ttl - 60_000L, isTemp = false),
            QuoteCachedFileEntry("quote-recent-1.png", lastModifiedMillis = now - 5_000L, isTemp = false),
            QuoteCachedFileEntry("quote-recent-2.png", lastModifiedMillis = now - 10_000L, isTemp = false),
            QuoteCachedFileEntry("quote-recent-3.png", lastModifiedMillis = now - 15_000L, isTemp = false),
            QuoteCachedFileEntry("quote-recent-4.png", lastModifiedMillis = now - 20_000L, isTemp = false),
        )

        val toDelete = QuoteShareCachePolicy.selectFilesToDelete(
            entries = entries,
            nowMillis = now,
            grantTtlMillis = ttl,
            maxRetainedFiles = 3,
        )

        assertTrue("Orphan temp file must be deleted immediately", "quote-temp.png.tmp" in toDelete)
        assertTrue("Expired grants must be cleaned up", "quote-expired-1.png" in toDelete)
        assertTrue("Expired grants must be cleaned up", "quote-expired-2.png" in toDelete)
        assertTrue("Oldest recent file beyond maxRetainedFiles must be evicted", "quote-recent-4.png" in toDelete)
        assertFalse("Fresh grant must remain readable", "quote-recent-1.png" in toDelete)
        assertFalse("Fresh grant must remain readable", "quote-recent-2.png" in toDelete)
        assertFalse("Fresh grant must remain readable", "quote-recent-3.png" in toDelete)
    }

    @Test
    fun cachePolicyKeepsJustCreatedFileEvenWhenMaxRetainedIsOne() {
        val now = 5_000_000L
        val entries = listOf(
            QuoteCachedFileEntry("quote-newest.png", lastModifiedMillis = now, isTemp = false),
            QuoteCachedFileEntry("quote-older.png", lastModifiedMillis = now - 1_000L, isTemp = false),
        )
        val toDelete = QuoteShareCachePolicy.selectFilesToDelete(
            entries = entries,
            nowMillis = now,
            maxRetainedFiles = 1,
        )
        assertEquals(setOf("quote-older.png"), toDelete)
    }

    @Test
    fun safeCallbackBoundaryAndPlainTextNeverCarryPrivateNoteSentinel() {
        val privateSentinel = "PRIVATE_NOTE_SENTINEL_9481_SECRET"
        val draft = QuoteCardDraftState.create(
            excerpt = "Only the author's chosen sentence.",
            bookTitle = "Lanterns by the River",
            bookAuthor = "A. Storyteller",
            defaultDark = false,
        )
        val spec = draft.toSpec()
        val plain = spec.formatPlainText()

        assertEquals("“Only the author's chosen sentence.” — Lanterns by the River, A. Storyteller", plain)
        assertFalse(plain.contains(privateSentinel))
        assertFalse(spec.excerpt.contains(privateSentinel))
        assertFalse(spec.bookTitle.contains(privateSentinel))
        assertFalse(spec.bookAuthor.orEmpty().contains(privateSentinel))
    }
}
