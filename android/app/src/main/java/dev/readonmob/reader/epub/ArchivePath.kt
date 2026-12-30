package dev.readonmob.reader.epub

private val uriScheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")
private val percentEscapes = Regex("(?:%[0-9A-Fa-f]{2})+")

// Read by hand: java.net.URI refuses '[', '{' and a lone '%', which file names in real books have.
internal fun resolveArchivePath(baseEntry: String?, reference: String, allowFragmentOnly: Boolean = false): String? {
    if (uriScheme.containsMatchIn(reference)) return null
    val path = percentEscapes.replace(reference.substringBefore('#').substringBefore('?')) { run ->
        ByteArray(run.value.length / 3) { run.value.substring(it * 3 + 1, it * 3 + 3).toInt(16).toByte() }
            .toString(Charsets.UTF_8)
    }
    if (path.isEmpty()) return baseEntry?.takeIf { allowFragmentOnly && '#' in reference }
    return joinArchivePath(baseEntry, path)
}

internal fun joinArchivePath(baseEntry: String?, path: String): String? {
    if (path.startsWith('/') || path.contains('\\') || path.any { it.isISOControl() }) return null
    val parts = ArrayDeque<String>()
    baseEntry?.substringBeforeLast('/', "")?.split('/')?.filter { it.isNotEmpty() }?.forEach(parts::addLast)
    for (part in path.split('/')) {
        when (part) {
            "", "." -> Unit
            ".." -> if (parts.isEmpty()) return null else parts.removeLast()
            else -> parts.addLast(part)
        }
    }
    return parts.joinToString("/").ifEmpty { null }
}
