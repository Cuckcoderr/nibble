package dev.readonmob.reader.lookup


/**
 * Returns true when a global Search query is a word or short phrase suitable for the compact
 * manual "Define" action without cluttering long multi-clause text searches.
 */
internal fun isDefineEligibleQuery(query: String): Boolean {
    val trimmed = query.trim()
    if (trimmed.isEmpty() || trimmed.length > 48) return false
    val norm = normalizeLookupKey(trimmed)
    if (norm.isEmpty() || norm.none(Char::isLetter)) return false
    val tokenCount = norm.split(' ').count { it.isNotEmpty() }
    return tokenCount in 1..4
}
