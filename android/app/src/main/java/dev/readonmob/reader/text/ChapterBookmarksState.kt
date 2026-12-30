package dev.readonmob.reader.text

import dev.readonmob.reader.data.BookmarkEntity

internal const val MAX_BOOKMARK_SNIPPET_CHARS: Int = 96

internal data class BookmarkDisplayItem(
    val bookmark: BookmarkEntity,
    val chapterNumber: Int?,
    val chapterTitle: String?,
    val snippet: String?,
)

internal fun buildBookmarkDisplayItems(
    bookmarks: List<BookmarkEntity>,
    chapters: List<TextChapter>,
): List<BookmarkDisplayItem> = bookmarks.map { bookmark ->
    val chapter = SavedPlaceResolver.chapterForWord(chapters, bookmark.wordOffset)
    val chapterNumber = chapter?.let { it.index + 1 }
    val rawTitle = normalizeBookmarkText(chapter?.title)
    val chapterTitle = if (chapterNumber != null) {
        stripRedundantChapterPrefix(chapterNumber, rawTitle)
    } else {
        rawTitle
    }
    val snippet = formatBookmarkSnippet(
        label = bookmark.label,
        chapterNumber = chapterNumber,
        rawChapterTitle = rawTitle,
        strippedChapterTitle = chapterTitle,
    )
    BookmarkDisplayItem(
        bookmark = bookmark,
        chapterNumber = chapterNumber,
        chapterTitle = chapterTitle,
        snippet = snippet,
    )
}

internal fun normalizeBookmarkText(raw: String?): String? {
    val collapsed = raw?.replace(whitespaceRegex, " ")?.trim()
    return collapsed?.takeIf { it.isNotEmpty() }
}

internal fun stripRedundantChapterPrefix(chapterNumber: Int, chapterTitle: String?): String? {
    val clean = normalizeBookmarkText(chapterTitle) ?: return null
    if (clean == chapterNumber.toString() || clean.equals("Chapter $chapterNumber", ignoreCase = true)) return null
    val prefixRegex = Regex("^(?:chapter\\s+)?$chapterNumber\\s*[:\\-–—.·]\\s*(.+)$", RegexOption.IGNORE_CASE)
    val match = prefixRegex.matchEntire(clean) ?: return clean
    return match.groupValues[1].trim().takeIf { it.isNotEmpty() }
}

internal fun formatBookmarkSnippet(
    label: String?,
    chapterNumber: Int?,
    rawChapterTitle: String?,
    strippedChapterTitle: String? = chapterNumber?.let { stripRedundantChapterPrefix(it, rawChapterTitle) } ?: rawChapterTitle,
    maxChars: Int = MAX_BOOKMARK_SNIPPET_CHARS,
): String? {
    val clean = normalizeBookmarkText(label) ?: return null
    if (isDuplicateChapterLabel(clean, chapterNumber, rawChapterTitle, strippedChapterTitle)) return null
    if (clean.length <= maxChars) return clean
    val clipped = clean.take(maxChars)
    val breakAt = clipped.lastIndexOf(' ').takeIf { it > maxChars / 2 } ?: clipped.length
    return clipped.take(breakAt).trimEnd(',', ';', ':', '-', '–', '—') + "…"
}

private fun isDuplicateChapterLabel(
    candidate: String,
    chapterNumber: Int?,
    rawChapterTitle: String?,
    strippedChapterTitle: String?,
): Boolean {
    if (rawChapterTitle != null && candidate.equals(rawChapterTitle, ignoreCase = true)) return true
    if (strippedChapterTitle != null && candidate.equals(strippedChapterTitle, ignoreCase = true)) return true
    if (chapterNumber != null) {
        if (candidate.equals("Chapter $chapterNumber", ignoreCase = true)) return true
        if (rawChapterTitle != null && (
                candidate.equals("$chapterNumber · $rawChapterTitle", ignoreCase = true) ||
                    candidate.equals("Chapter $chapterNumber · $rawChapterTitle", ignoreCase = true)
                )
        ) {
            return true
        }
        if (strippedChapterTitle != null && (
                candidate.equals("$chapterNumber · $strippedChapterTitle", ignoreCase = true) ||
                    candidate.equals("Chapter $chapterNumber · $strippedChapterTitle", ignoreCase = true)
                )
        ) {
            return true
        }
    }
    return false
}

private val whitespaceRegex = Regex("\\s+")
