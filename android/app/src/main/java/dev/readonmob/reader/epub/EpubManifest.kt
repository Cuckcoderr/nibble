package dev.readonmob.reader.epub

import java.io.IOException

internal class EpubFormatException(message: String, cause: Throwable? = null) : IOException(message, cause)

internal data class ManifestItem(
    val href: String,
    val mediaType: String,
    val fallback: String?,
    val properties: List<String>,
)

private val textMediaTypes = setOf("application/xhtml+xml", "text/html")
private val imageMediaTypes = setOf("image/svg+xml", "image/png", "image/jpeg", "image/gif", "image/webp")

// The exact types go first: a book that opened before keeps its reading order, and so its saved places.
internal fun findReadableItem(manifest: Map<String, ManifestItem>, id: String): ManifestItem =
    walkFallbacks(manifest, id) { it }
        ?: walkFallbacks(manifest, id, ::plainType)
        ?: throw EpubFormatException("An EPUB reading order item has no supported content format.")

private fun walkFallbacks(manifest: Map<String, ManifestItem>, id: String, type: (String) -> String): ManifestItem? {
    var nextId: String? = id
    val seen = mutableSetOf<String>()
    while (nextId != null && seen.add(nextId)) {
        val item = manifest[nextId] ?: throw EpubFormatException("An EPUB reading order reference is missing.")
        if (type(item.mediaType) in textMediaTypes || type(item.mediaType) in imageMediaTypes) return item
        nextId = item.fallback
    }
    return null
}

internal fun plainType(mediaType: String): String = mediaType.substringBefore(';').trim().lowercase()
