package dev.readonmob.reader.epub

import android.util.Xml
import java.io.IOException
import java.util.zip.ZipFile
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

internal data class EpubPackage(
    val title: String?,
    val author: String?,
    val language: String?,
    val coverEntry: String?,
    val spine: List<EpubSpineItem>,
    /** For a file that the manifest names a fallback for, that other file. */
    val fallbacks: Map<String, String> = emptyMap(),
)

internal data class EpubSpineItem(
    val entry: String,
    val mediaType: String,
    val title: String?,
)

internal class UnsupportedEpubException(message: String, cause: Throwable? = null, val reason: EpubImportFailure = EpubImportFailure.UNSUPPORTED_EPUB) :
    IOException(message, cause)

internal object EpubPackageParser {
    fun readPackage(zip: ZipFile): EpubPackage {
        val mimetype = zip.getEntry("mimetype") ?: throw EpubFormatException("Missing EPUB file type.")
        zip.getInputStream(mimetype).use { source ->
            if ("application/epub+zip".any { source.read() != it.code } || source.read() != -1) {
                throw EpubFormatException("Invalid EPUB file type.")
            }
        }

        val packageEntry = zip.readXml("META-INF/container.xml", "container") {
            if (namespace != CONTAINER_NAMESPACE) throw EpubFormatException("Invalid EPUB container namespace.")
            var selected: String? = null
            var loose: String? = null // Its type has capitals or an addition, so an exact one goes first.
            children {
                if (name == "rootfiles") children {
                    val type = attribute("media-type")
                    if (name == "rootfile" && type != null && plainType(type) == PACKAGE_TYPE) {
                        // A plain name in the archive, so '#' and '%' belong to it. Some books write it as a web address.
                        val found = attribute("full-path")?.let { path ->
                            joinArchivePath(null, path)?.takeIf { zip.hasFile(it) }
                                ?: resolveArchivePath(null, path)?.takeIf { zip.hasFile(it) }
                        }
                        if (type == PACKAGE_TYPE) selected = selected ?: found else loose = loose ?: found
                    }
                }
            }
            selected ?: loose ?: throw EpubFormatException("Missing EPUB package document.")
        }
        val pkg = readPackageDocument(zip, packageEntry)
        rejectProtectedContent(zip, packageEntry, pkg.manifest.values)
        if (pkg.metadata.fixedLayout) throw UnsupportedEpubException("Fixed-layout EPUBs are not supported.", reason = EpubImportFailure.FIXED_PAGES)
        val titles = readChapterTitles(zip, packageEntry, pkg)
        val cover = pkg.manifest.values.firstOrNull { "cover-image" in it.properties }
            ?: pkg.metadata.coverId?.let(pkg.manifest::get)
        val coverEntry = cover?.takeIf { plainType(it.mediaType).startsWith("image/") }
            ?.let { resolveInArchive(zip, packageEntry, it.href) }
            ?.takeIf { zip.hasFile(it) }

        val spine = pkg.spine.map { id ->
            val item = findReadableItem(pkg.manifest, id)
            val entry = resolveInArchive(zip, packageEntry, item.href)
                ?: throw EpubFormatException("The EPUB reading order references an invalid path.")
            if (!zip.hasFile(entry)) throw EpubFormatException("A resource in the EPUB reading order is missing.")
            EpubSpineItem(entry, plainType(item.mediaType), titles[entry])
        }
        if (spine.isEmpty()) throw EpubFormatException("The EPUB has no primary reading order.")
        val fallbacks = pkg.manifest.values.mapNotNull { item ->
            val other = item.fallback?.let(pkg.manifest::get) ?: return@mapNotNull null
            val from = resolveInArchive(zip, packageEntry, item.href) ?: return@mapNotNull null
            resolveInArchive(zip, packageEntry, other.href)?.let { from to it }
        }.toMap()

        return EpubPackage(
            pkg.metadata.title,
            pkg.metadata.authors.distinct().joinToString(", ").ifBlank { null },
            pkg.metadata.language,
            coverEntry,
            spine,
            fallbacks,
        )
    }

    private fun readPackageDocument(zip: ZipFile, entry: String): PackageDocument =
        zip.readXml(entry, "package") {
            if (namespace != PACKAGE_NAMESPACE || requiredAttribute("version").substringBefore('.') !in setOf("2", "3")) {
                throw EpubFormatException("Invalid or unsupported EPUB package version.")
            }
            val metadata = Metadata()
            val manifest = linkedMapOf<String, ManifestItem>()
            val spine = mutableListOf<String>()
            var ncxId: String? = null
            children {
                when (name) {
                    "metadata" -> children {
                        when (name) {
                            "title" -> if (metadata.title == null) metadata.title = readText().ifBlank { null }
                            "creator" -> readText().takeIf { it.isNotBlank() }?.let(metadata.authors::add)
                            "language" -> if (metadata.language == null) metadata.language = readText().ifBlank { null }
                            "meta" -> when {
                                attribute("property") == "rendition:layout" ->
                                    metadata.layout = readText()
                                attribute("name") == "fixed-layout" ->
                                    metadata.legacyFixedLayout = attribute("content").equals("true", true)
                                attribute("name") == "cover" -> metadata.coverId = attribute("content")
                            }
                        }
                    }
                    "manifest" -> children {
                        if (name == "item") {
                            val id = requiredAttribute("id")
                            val item = ManifestItem(
                                requiredAttribute("href"),
                                requiredAttribute("media-type"),
                                attribute("fallback"),
                                propertyTokens(attribute("properties")),
                            )
                            if (manifest.put(id, item) != null) {
                                throw EpubFormatException("Duplicate manifest identifier in the EPUB.")
                            }
                        }
                    }
                    "spine" -> {
                        ncxId = attribute("toc")
                        children {
                            if (name == "itemref" && attribute("linear") != "no") {
                                if ("rendition:layout-pre-paginated" in propertyTokens(attribute("properties"))) {
                                    throw UnsupportedEpubException("Fixed-layout EPUBs are not supported.", reason = EpubImportFailure.FIXED_PAGES)
                                }
                                spine.add(requiredAttribute("idref"))
                                if (spine.size > MAX_SPINE_ITEMS) throw UnsupportedEpubException("The EPUB reading order is too long.")
                            }
                        }
                    }
                }
            }
            PackageDocument(metadata, manifest, spine, ncxId)
        }

    private fun readChapterTitles(zip: ZipFile, packageEntry: String, pkg: PackageDocument): Map<String, String> {
        val titles = mutableMapOf<String, String>()
        val navigation = pkg.manifest.values.firstOrNull { "nav" in it.properties }
        val navEntry = navigation?.let { resolveInArchive(zip, packageEntry, it.href) }
        if (navEntry != null) {
            titles.putAll(optionalNavigation {
                zip.readXml(navEntry, "html") {
                    val labels = mutableMapOf<String, String>()
                    descendants {
                        if (name == "nav" && "toc" in propertyTokens(getAttributeValue(EPUB_NAMESPACE, "type"))) {
                            descendants {
                                if (name == "a") {
                                    val target = attribute("href")?.let { resolveInArchive(zip, navEntry, it, allowFragmentOnly = true) }
                                    val label = readText()
                                    if (target != null && label.isNotBlank()) labels.putIfAbsent(target, label)
                                }
                            }
                        }
                    }
                    labels
                }
            })
        }
        val ncx = pkg.ncxId?.let(pkg.manifest::get)
        val ncxEntry = ncx?.let { resolveInArchive(zip, packageEntry, it.href) }
        if (ncxEntry != null) {
            optionalNavigation {
                zip.readXml(ncxEntry, "ncx") {
                    val labels = mutableMapOf<String, String>()
                    val points = ArrayDeque<NcxPoint>()
                    descendants {
                        while (points.isNotEmpty() && points.last().depth >= depth) points.removeLast()
                        when (name) {
                            "navPoint" -> points.addLast(NcxPoint(depth))
                            "navLabel" -> points.lastOrNull()?.let { point -> point.label = readText() }
                            "content" -> points.lastOrNull()?.let { point ->
                                val target = attribute("src")?.let { resolveInArchive(zip, ncxEntry, it) }
                                if (target != null && point.label.isNotBlank()) labels.putIfAbsent(target, point.label)
                            }
                        }
                    }
                    labels
                }
            }.forEach { (entry, label) -> titles.putIfAbsent(entry, label) }
        }
        return titles
    }

    private fun rejectProtectedContent(zip: ZipFile, packageEntry: String, manifest: Collection<ManifestItem>) {
        val encryptionEntry = "META-INF/encryption.xml"
        if (!zip.hasFile(encryptionEntry)) return
        val declaredFonts = manifest
            .filter { item -> plainType(item.mediaType).let { it.startsWith("font/") || it in legacyFontMediaTypes } }
            .mapNotNull { resolveArchivePath(packageEntry, it.href) }.toSet()
        zip.readXml(encryptionEntry, "encryption") {
            descendants {
                if (name == "EncryptedData") {
                    var algorithm: String? = null
                    val targets = mutableListOf<String?>()
                    children {
                        when (name) {
                            "EncryptionMethod" -> algorithm = attribute("Algorithm")
                            "CipherData" -> children {
                                if (name == "CipherReference") {
                                    targets.add(attribute("URI")?.let { resolveArchivePath(null, it) })
                                }
                            }
                        }
                    }
                    val method = algorithm
                    if (method == null || method !in fontObfuscationAlgorithms || targets.isEmpty() ||
                        targets.any { it == null || it !in declaredFonts }
                    ) {
                        throw UnsupportedEpubException("This EPUB contains protected content.", reason = EpubImportFailure.LOCKED_EPUB)
                    }
                }
            }
        }
    }

    /** [resolveArchivePath], or the name as written when only that one is in the archive. */
    internal fun resolveInArchive(zip: ZipFile, baseEntry: String, reference: String, allowFragmentOnly: Boolean = false): String? {
        val decoded = resolveArchivePath(baseEntry, reference, allowFragmentOnly) ?: return null
        if (zip.hasFile(decoded)) return decoded
        val asWritten = resolveArchivePath(baseEntry, reference.replace("%", "%25"), allowFragmentOnly)
        return asWritten?.takeIf { zip.hasFile(it) } ?: decoded
    }

    private inline fun <T> ZipFile.readXml(entry: String, root: String, read: XmlPullParser.() -> T): T {
        val resource = getEntry(entry)?.takeUnless { it.isDirectory }
            ?: throw EpubFormatException("An EPUB metadata resource is missing.")
        return try {
            getInputStream(resource).use { stored ->
                val input = EpubIndexer.LimitedInputStream(stored, MAX_METADATA_BYTES)
                val parser = Xml.newPullParser().apply {
                    setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
                    if (getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL)) {
                        setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
                    }
                    setInput(input, null)
                    defineHtmlEntities()
                }
                if (parser.nextTag() != XmlPullParser.START_TAG || parser.name != root) {
                    throw EpubFormatException("Invalid EPUB metadata document.")
                }
                parser.read()
            }
        } catch (error: XmlPullParserException) {
            throw EpubFormatException("The EPUB has malformed metadata.", error)
        }
    }

    private inline fun XmlPullParser.children(visit: XmlPullParser.() -> Unit) {
        val childDepth = depth + 1
        descendants { if (depth == childDepth) visit() }
    }

    private inline fun XmlPullParser.descendants(visit: XmlPullParser.() -> Unit) {
        val startDepth = depth
        while (true) {
            when (next()) {
                XmlPullParser.START_TAG -> visit()
                XmlPullParser.END_TAG -> if (depth == startDepth) return
                XmlPullParser.END_DOCUMENT -> throw EpubFormatException("Incomplete EPUB metadata document.")
            }
        }
    }

    private fun XmlPullParser.readText(): String {
        val startDepth = depth
        val label = StringBuilder()
        while (true) {
            when (next()) {
                XmlPullParser.TEXT -> {
                    val remaining = MAX_LABEL_LENGTH - label.length
                    if (remaining > 0) label.append(text.take(remaining))
                }
                XmlPullParser.END_TAG -> if (depth == startDepth) return label.toString().replace(whitespace, " ").trim()
                XmlPullParser.END_DOCUMENT -> throw EpubFormatException("Incomplete EPUB metadata document.")
            }
        }
    }

    private inline fun optionalNavigation(read: () -> Map<String, String>): Map<String, String> =
        try {
            read()
        } catch (_: EpubFormatException) {
            emptyMap()
        } catch (_: UnsupportedEpubException) {
            emptyMap() // Over the size limit.
        }

    private fun ZipFile.hasFile(path: String): Boolean = getEntry(path)?.isDirectory == false

    private fun XmlPullParser.attribute(name: String): String? =
        getAttributeValue(null, name)?.takeIf { it.isNotBlank() }

    private fun XmlPullParser.requiredAttribute(name: String): String =
        attribute(name) ?: throw EpubFormatException("The EPUB package is missing a required $name attribute.")

    private fun propertyTokens(value: String?): List<String> = value?.trim()?.split(whitespace).orEmpty()

    private class Metadata {
        var title: String? = null
        val authors = mutableListOf<String>()
        var language: String? = null
        var coverId: String? = null
        var layout: String? = null
        var legacyFixedLayout = false

        val fixedLayout: Boolean get() = layout == "pre-paginated" || (layout == null && legacyFixedLayout)
    }

    private data class PackageDocument(
        val metadata: Metadata,
        val manifest: Map<String, ManifestItem>,
        val spine: List<String>,
        val ncxId: String?,
    )

    private data class NcxPoint(val depth: Int, var label: String = "")

    private const val CONTAINER_NAMESPACE = "urn:oasis:names:tc:opendocument:xmlns:container"
    private const val PACKAGE_TYPE = "application/oebps-package+xml"
    private const val PACKAGE_NAMESPACE = "http://www.idpf.org/2007/opf"
    private const val EPUB_NAMESPACE = "http://www.idpf.org/2007/ops"
    private const val MAX_LABEL_LENGTH = 4096

    // Unpacked. The package file or contents of a book with 30,000 entries is about 6 MB.
    private const val MAX_METADATA_BYTES = 16L * 1024 * 1024

    // Each item becomes a file, and a book can name the same chapter again and again.
    private const val MAX_SPINE_ITEMS = 50_000
    private val whitespace = Regex("[\\s\\p{Z}]+") // A non-breaking space too.
    private val legacyFontMediaTypes = setOf(
        "application/font-sfnt", "application/vnd.ms-opentype", "application/font-woff",
        "application/x-font-opentype", "application/x-font-truetype", "application/x-font-ttf", "application/x-font-otf",
    )
    private val fontObfuscationAlgorithms = setOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC")
}
