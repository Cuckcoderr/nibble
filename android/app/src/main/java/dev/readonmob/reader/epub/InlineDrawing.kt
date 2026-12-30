package dev.readonmob.reader.epub

import java.util.zip.ZipFile
import kotlin.coroutines.EmptyCoroutineContext
import org.jsoup.nodes.Element

/** A drawing that stands in a chapter's own text, kept in a picture's place of name. No file of a zip has a zero in its name. */
internal class InlineDrawing(private val section: String, private val ordinal: Int, private val mediaType: String) {
    val name: String get() = listOf(section, ordinal, mediaType).joinToString(SEPARATOR)

    /** Null when the chapter or the drawing in it cannot be read. */
    fun read(zip: ZipFile): Drawing? {
        val entry = zip.getEntry(section) ?: return null
        return try {
            val (_, body) = EpubIndexer.parseSection(zip, entry, mediaType, EpubIndexer.markupBudget(), EmptyCoroutineContext)
            body.getElementsByTag(TAG).getOrNull(ordinal)?.let(::cleanDrawing)
        } catch (_: EpubFormatException) {
            null
        } catch (_: UnsupportedEpubException) {
            null
        }
    }

    companion object {
        private const val SEPARATOR = "\u0000"
        private const val TAG = "svg"

        fun at(section: String, body: Element, drawing: Element, mediaType: String) =
            InlineDrawing(section, body.getElementsByTag(TAG).indexOfFirst { it === drawing }, mediaType)

        /** Null for the name of a file. */
        fun of(name: String): InlineDrawing? {
            val parts = name.split(SEPARATOR)
            if (parts.size != 3) return null
            return InlineDrawing(parts[0], parts[1].toIntOrNull() ?: return null, parts[2])
        }
    }
}
