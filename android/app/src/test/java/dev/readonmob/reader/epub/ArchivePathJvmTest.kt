package dev.readonmob.reader.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArchivePathJvmTest {
    @Test
    fun resolvesRelativeArchivePathsAndRejectsTraversalOrExternalUris() {
        assertEquals("OPS/text/ch1.xhtml", resolveArchivePath("OPS/package.opf", "text/ch1.xhtml"))
        assertEquals("OPS/cover.png", resolveArchivePath("OPS/text/ch1.xhtml", "../cover.png"))
        assertEquals("OPS/text/first chapter.xhtml", resolveArchivePath("OPS/nav.xhtml", "text/first chapter.xhtml#sec1"))
        assertEquals("OPS/nav.xhtml", resolveArchivePath("OPS/nav.xhtml", "#toc", allowFragmentOnly = true))

        assertNull(resolveArchivePath("OPS/nav.xhtml", "#toc", allowFragmentOnly = false))
        assertNull(resolveArchivePath("OPS/package.opf", "../../etc/passwd"))
        assertNull(resolveArchivePath("OPS/package.opf", "/absolute/path.xhtml"))
        assertNull(resolveArchivePath("OPS/package.opf", "https://example.com/book.xhtml"))
        assertNull(resolveArchivePath("OPS/package.opf", "text\\ch1.xhtml"))
    }

    @Test
    fun namesWithSpecialCharactersResolve() {
        fun resolve(reference: String) = resolveArchivePath("OPS/package.opf", reference)

        assertEquals("OPS/text/a[1].xhtml", resolve("text/a[1].xhtml"))
        assertEquals("OPS/{x}.xhtml", resolve("{x}.xhtml"))
        assertEquals("OPS/100%.xhtml", resolve("100%.xhtml"))
        assertEquals("OPS/100%.xhtml", resolve("100%25.xhtml"))
        assertEquals("OPS/a[1].xhtml", resolve("a%5B1%5D.xhtml#part"))
        assertEquals("OPS/caf\u00e9.xhtml", resolve("./text/../caf%C3%A9.xhtml?v=1"))

        listOf(
            "#toc", "../../etc/passwd", "%2E%2E/%2E%2E/passwd", "..%2F..%2Fpasswd",
            "/absolute.xhtml", "%2Fabsolute.xhtml", "//example.com/book.xhtml",
            "https://example.com/book.xhtml", "a:b.xhtml",
            "text\\ch1.xhtml", "text%5Cch1.xhtml", "a%00.xhtml", "a\nb.xhtml",
        ).forEach { assertNull(it, resolve(it)) }
    }
}
