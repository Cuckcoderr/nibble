package dev.readonmob.reader

import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal fun writeEpub(
    directory: File,
    name: String,
    packageXml: String,
    entries: Map<String, ByteArray>,
): File {
    val destination = File(directory, name)
    ZipOutputStream(destination.outputStream()).use { zip ->
        val type = "application/epub+zip".toByteArray()
        zip.putNextEntry(
            ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = type.size.toLong()
                crc = CRC32().apply { update(type) }.value
            },
        )
        zip.write(type)
        zip.closeEntry()
        zip.writeEntry(
            "META-INF/container.xml",
            """
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                <rootfiles><rootfile full-path="OPS/package.opf" media-type="application/oebps-package+xml"/></rootfiles>
            </container>
            """.trimIndent().toByteArray(),
        )
        zip.writeEntry("OPS/package.opf", packageXml.toByteArray())
        entries.forEach { (path, bytes) -> zip.writeEntry(path, bytes) }
    }
    return destination
}

internal fun epubPackageXml(
    title: String,
    manifest: String,
    spine: String,
    metadata: String = "",
    creator: String = "Fixture Author",
    identifier: String = "urn:uuid:${UUID.randomUUID()}",
): String = """
    <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
        <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
            <dc:identifier id="id">$identifier</dc:identifier>
            <dc:title>$title</dc:title><dc:creator>$creator</dc:creator><dc:language>en</dc:language>
            $metadata
        </metadata>
        <manifest>$manifest</manifest>
        <spine>$spine</spine>
    </package>
""".trimIndent()

internal fun textEpub(
    directory: File,
    name: String,
    title: String,
    chapters: List<Pair<String, String>>,
): File {
    val manifest = chapters.indices.joinToString("\n") { i ->
        """<item id="c$i" href="text/ch$i.xhtml" media-type="application/xhtml+xml"/>"""
    } + """<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>"""
    val spine = chapters.indices.joinToString("") { i -> """<itemref idref="c$i"/>""" }
    val toc = chapters.mapIndexed { i, (label, _) ->
        """<li><a href="text/ch$i.xhtml">$label</a></li>"""
    }.joinToString("")
    val entries = linkedMapOf<String, ByteArray>(
        "OPS/nav.xhtml" to xhtmlDoc("""<nav epub:type="toc"><ol>$toc</ol></nav>"""),
    )
    chapters.forEachIndexed { i, (_, body) -> entries["OPS/text/ch$i.xhtml"] = xhtmlDoc(body) }
    return writeEpub(directory, name, epubPackageXml(title, manifest, spine), entries)
}

internal fun xhtmlDoc(body: String): ByteArray = """
    <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
        <head><title>Fixture</title></head><body>$body</body>
    </html>
""".trimIndent().toByteArray()

internal fun solidPng(width: Int = 2, height: Int = 2, color: Int = Color.RED): ByteArray {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(color)
    return try {
        ByteArrayOutputStream().use { out ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            out.toByteArray()
        }
    } finally {
        bitmap.recycle()
    }
}

internal fun numberedSentence(tag: String, words: Int): String {
    val lead = tag.replaceFirstChar { it.uppercaseChar() }
    if (words == 1) return "$lead."
    return "$lead ${(2..words).joinToString(" ") { "word$it" }}."
}

private fun ZipOutputStream.writeEntry(path: String, bytes: ByteArray) {
    putNextEntry(ZipEntry(path))
    write(bytes)
    closeEntry()
}
