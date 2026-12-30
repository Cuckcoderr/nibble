package dev.readonmob.reader.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class EpubManifestJvmTest {
    private fun item(type: String, fallback: String? = null) =
        ManifestItem("page.xhtml", type, fallback, emptyList())

    @Test
    fun exactFallbackKeepsTheOriginalReadingOrderAheadOfANormalizedType() {
        val loose = item("Text/HTML; charset=utf-8", "second")
        val exact = item("application/xhtml+xml")
        assertEquals(exact, findReadableItem(mapOf("first" to loose, "second" to exact), "first"))
        assertEquals(loose, findReadableItem(mapOf("first" to loose, "second" to item("text/plain")), "first"))
    }

    @Test
    fun missingAndCircularFallbacksRejectTheReadingOrder() {
        val first = item("text/plain", "second")
        assertThrows(EpubFormatException::class.java) { findReadableItem(mapOf("first" to first), "first") }
        val circular = mapOf("first" to first, "second" to item("text/plain", "first"))
        assertThrows(EpubFormatException::class.java) { findReadableItem(circular, "first") }
    }
}
