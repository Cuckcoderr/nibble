package dev.readonmob.reader.epub

import android.icu.util.ULocale
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.jsoup.nodes.Element

/**
 * One picture of a chapter. It stands before block [block] of the chapter's section file, and after its last block when
 * [block] is [AT_END]. [width] and [height] are its own pixels, or 0 when this phone could not read its newer format.
 */
internal data class BookPicture(
    val entry: String,
    val block: Int,
    val width: Int,
    val height: Int,
    val description: String?,
) {
    companion object {
        const val AT_END = Int.MAX_VALUE
    }
}

/** A chapter of the text index, as much of it as finding its pictures needs. */
internal data class PictureChapter(
    /** Its place in the reading order. */
    val ordinal: Int,
    /** The place of the chapter with words before it, or -1. */
    val previousOrdinal: Int,
    val isLast: Boolean,
    val wordCount: Int,
)

/**
 * Where the pictures of a book stand. Each chapter's list is made from the stored `book.epub` the first time it is asked
 * for, and kept beside the text index, which never changes. Backups leave the lists out because they can be made again.
 * A section with no words gives its pictures to the start of the next chapter, and after the last chapter to its end.
 */
internal class BookPictures(private val indexDirectory: File) {
    val epub = File(indexDirectory.parentFile, "book.epub")

    @Volatile
    private var readPublication: EpubPackage? = null

    suspend fun of(chapter: PictureChapter): List<BookPicture> = withContext(Dispatchers.IO) {
        val file = File(indexDirectory, "pictures-v1-${chapter.ordinal}.json")
        read(file)?.let { return@withContext it }
        if (!epub.isFile) return@withContext emptyList()
        val found = try {
            find(chapter, currentCoroutineContext())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            // Nothing is kept, so the next visit tries again. The same holds below.
            return@withContext emptyList()
        } catch (_: RuntimeException) {
            return@withContext emptyList()
        } catch (_: OutOfMemoryError) {
            return@withContext emptyList()
        }
        write(file, found)
        found
    }

    private fun find(chapter: PictureChapter, context: CoroutineContext): List<BookPicture> = ZipFile(epub).use { zip ->
        val publication = readPublication ?: EpubPackageParser.readPackage(zip).also { readPublication = it }
        val locale = EpubIndexer.localeOf(publication)
        val pictures = mutableListOf<BookPicture>()

        fun add(ordinal: Int, block: (Int) -> Int, expectedWords: Int?) {
            context.ensureActive()
            val item = publication.spine.getOrNull(ordinal) ?: return
            val found = try {
                section(zip, publication, item, locale, context)
            } catch (_: EpubFormatException) {
                return
            } catch (_: UnsupportedEpubException) {
                return
            } ?: return
            // Other words than in the text index would mean other blocks, so no place could be trusted.
            if (expectedWords != null && found.words != expectedWords) return
            val isCoverPage = ordinal == 0 && found.words == 0 && found.pictures.size == 1
            if (isCoverPage) return
            pictures += found.pictures.map { it.copy(block = block(it.block)) }
        }

        for (ordinal in chapter.previousOrdinal + 1 until chapter.ordinal) add(ordinal, { 0 }, expectedWords = 0)
        add(chapter.ordinal, { it }, chapter.wordCount)
        if (chapter.isLast) {
            for (ordinal in chapter.ordinal + 1..publication.spine.lastIndex) add(ordinal, { BookPicture.AT_END }, expectedWords = 0)
        }
        pictures
    }

    private class Found(val words: Int, val pictures: List<BookPicture>)

    private fun section(
        zip: ZipFile,
        publication: EpubPackage,
        item: EpubSpineItem,
        locale: ULocale,
        context: CoroutineContext,
    ): Found? {
        if (item.mediaType.startsWith("image/")) {
            return Found(0, listOfNotNull(measured(zip, publication, item.entry, 0, null)))
        }
        val entry = zip.getEntry(item.entry) ?: return null
        val limit = EpubIndexer.markupBudget()
        // Most chapters have no picture. Their bytes say so without the cost of reading them as a page.
        if (entry.size in 0..limit && !mayHoldPicture(zip, item.entry, limit)) return null
        val (_, body) = EpubIndexer.parseSection(zip, entry, item.mediaType, limit, context)
        val named = mutableListOf<Named>()
        val words = EpubIndexer.walkPictures(body, locale, context) { element, block -> named += named(element, block) }
        return Found(
            words,
            named.mapNotNull { picture ->
                context.ensureActive()
                val drawn = picture.drawing
                if (drawn != null) {
                    drawnInText(InlineDrawing.at(item.entry, body, drawn, item.mediaType), drawn, picture)
                } else {
                    EpubPackageParser.resolveInArchive(zip, item.entry, picture.reference)
                        ?.let { measured(zip, publication, it, picture.block, picture.description) }
                }
            },
        )
    }

    /** A file that the chapter names, or a drawing that stands in its text. */
    private class Named(val reference: String, val block: Int, val description: String?, val drawing: Element? = null)

    /** The files that an `img`, or each `image` of an `svg`, names. An `svg` without one is a drawing of its own. */
    private fun named(element: Element, block: Int): List<Named> {
        if (element.normalName() != "svg") {
            val reference = element.attr("src").ifBlank { element.linkedFile() }
            return listOfNotNull(
                reference.takeIf { it.isNotBlank() }?.let {
                    Named(it.trim(), block, described(element.attr("alt"), element.attr("aria-label")))
                },
            )
        }
        val title = element.children().firstOrNull { it.normalName().substringAfter(':') == "title" }?.text().orEmpty()
        val description = described(element.attr("aria-label"), title)
        val images = element.getAllElements().filter { it.normalName().substringAfter(':') == "image" }
        if (images.isEmpty()) return listOf(Named("", block, description, element))
        return images.mapNotNull { image -> image.linkedFile().takeIf { it.isNotBlank() }?.let { Named(it.trim(), block, description) } }
    }

    private fun drawnInText(inline: InlineDrawing, element: Element, named: Named): BookPicture? {
        if (isLetter(named.description)) return null
        val drawing = cleanDrawing(element) ?: return null
        // A refused drawing has no size. It stays a step, which says that it cannot be shown.
        if (drawing.markup != null && isOrnament(drawing.width, drawing.height)) return null
        return BookPicture(inline.name, named.block, drawing.width, drawing.height, named.description)
    }

    /** A picture letter says which letter it is. */
    private fun isLetter(description: String?) = description != null && description.length == 1 && description[0].isLetter()

    private fun isOrnament(width: Int, height: Int) = minOf(width, height) < MIN_SHORT_SIDE || maxOf(width, height) < MIN_LONG_SIDE

    private fun Element.linkedFile(): String = attr("xlink:href").ifBlank { attr("href") }

    /** The book's words for a picture. A file name says nothing to a listener. */
    private fun described(vararg candidates: String): String? = candidates
        .map { it.trim().take(MAX_DESCRIPTION) }
        .firstOrNull { it.isNotEmpty() && !fileName.matches(it) }

    /**
     * The step for the picture [first], or null when it adds none: the cover, a small ornament, or a file that is missing,
     * huge or unreadable. When it cannot be shown here, the manifest's fallback takes its place. A newer format without
     * one stays a step, so the reader knows that something is there.
     */
    private fun measured(
        zip: ZipFile,
        publication: EpubPackage,
        first: String,
        block: Int,
        description: String?,
    ): BookPicture? {
        if (isLetter(description)) return null
        var name: String? = first
        var unread: String? = null
        val seen = mutableSetOf<String>()
        while (name != null && name != publication.coverEntry && seen.add(name)) {
            val file = measurePicture(zip, name)
            if (file != null && file.width > 0) {
                if (isOrnament(file.width, file.height)) return null
                return BookPicture(name, block, file.width, file.height, description)
            }
            if (file != null && unread == null) unread = name
            name = publication.fallbacks[name]
        }
        return unread?.let { BookPicture(it, block, 0, 0, description) }
    }

    private fun mayHoldPicture(zip: ZipFile, name: String, limit: Long): Boolean {
        val entry = zip.getEntry(name) ?: return false
        val bytes = zip.getInputStream(entry).use { EpubIndexer.LimitedInputStream(it, limit).readBytes() }
        // Text of two bytes a letter has a zero or a mark at its start, and is read as a page.
        val wide = bytes.take(4).any { it == 0.toByte() || it == 0xFE.toByte() || it == 0xFF.toByte() }
        return wide || pictureTag.containsMatchIn(String(bytes, Charsets.ISO_8859_1))
    }

    /** Null when there is no list yet, or one that cannot be read. */
    private fun read(file: File): List<BookPicture>? {
        if (!file.isFile) return null
        return try {
            val saved = JSONArray(file.readText())
            List(saved.length()) { at ->
                val one = saved.getJSONObject(at)
                BookPicture(
                    entry = one.getString("entry"),
                    block = one.getInt("block"),
                    width = one.getInt("width"),
                    height = one.getInt("height"),
                    description = if (one.has("description")) one.getString("description") else null,
                )
            }
        } catch (_: IOException) {
            null
        } catch (_: JSONException) {
            null
        }
    }

    private fun write(file: File, pictures: List<BookPicture>) {
        val saved = JSONArray()
        pictures.forEach {
            saved.put(
                JSONObject().put("entry", it.entry).put("block", it.block).put("width", it.width)
                    .put("height", it.height).put("description", it.description),
            )
        }
        var unfinished: File? = null
        try {
            unfinished = File.createTempFile("pictures", ".part", indexDirectory)
            unfinished.writeText(saved.toString())
            unfinished.renameTo(file)
        } catch (_: IOException) {
            // Without room the list is made again next time.
        } finally {
            unfinished?.delete()
        }
    }

    private companion object {
        const val MIN_SHORT_SIDE = 100
        const val MIN_LONG_SIDE = 200
        const val MAX_DESCRIPTION = 500
        val pictureTag = Regex("<(?:[A-Za-z0-9_.-]+:)?(?:img|image|svg)[\\s/>]", RegexOption.IGNORE_CASE)
        val fileName = Regex("\\S+\\.(?:jpe?g|png|gif|webp|svg|bmp|tiff?)", RegexOption.IGNORE_CASE)
    }
}
