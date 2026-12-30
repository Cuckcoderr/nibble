package dev.readonmob.reader.lookup

import java.text.Normalizer
import java.util.Locale

internal data class FallbackStem(
    val stem: String,
    val label: String,
)

private val WHITESPACE_REGEX = Regex("\\s+")
private val LANGUAGE_CODE_REGEX = Regex("[a-z]{2,8}(-[a-z0-9]{2,8})?")
private val EDITION_ID_REGEX = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{0,95}")
private val SHA256_HEX_REGEX = Regex("[0-9a-f]{64}")

private const val OUTER_STRIP_CHARS = " \t\r\n\"“”„«»()[]{}<>,;:!?…•·—–/\\"
private const val FOLD_TRIM_CHARS = "'- "

/**
 * Exact Kotlin mirror of tools/dictionary/dictbuild/normalize.py#normalize_lookup_key.
 */
internal fun normalizeLookupKey(raw: String): String {
    if (raw.isEmpty()) return ""
    val nfc = Normalizer.normalize(raw, Normalizer.Form.NFC)
    val translated = buildString(nfc.length) {
        for (ch in nfc) {
            append(
                when (ch) {
                    '\u2018', '\u2019', '\u02bc', '\u2032', '`' -> '\''
                    '\u2010', '\u2011', '\u2012', '\u2013', '\u2014', '\u2212' -> '-'
                    '\u00a0' -> ' '
                    else -> ch
                },
            )
        }
    }
    val collapsed = WHITESPACE_REGEX.replace(translated, " ").trim()
    val stripped = collapsed.trim { it in OUTER_STRIP_CHARS }
    return stripped.lowercase(Locale.ROOT)
}

/**
 * Exact Kotlin mirror of tools/dictionary/dictbuild/normalize.py#fold_lookup_key.
 */
internal fun foldLookupKey(normalizedKey: String): String {
    if (normalizedKey.isEmpty()) return ""
    val decomposed = Normalizer.normalize(normalizedKey, Normalizer.Form.NFKD)
    val withoutMarks = buildString(decomposed.length) {
        for (ch in decomposed) {
            if (Character.getType(ch) != Character.NON_SPACING_MARK.toInt()) {
                append(ch)
            }
        }
    }
    val recomposed = Normalizer.normalize(withoutMarks, Normalizer.Form.NFC)
    val hyphenSpaced = recomposed.replace('-', ' ')
    val trimmed = hyphenSpaced.trim { it in FOLD_TRIM_CHARS }
    val collapsed = WHITESPACE_REGEX.replace(trimmed, " ").trim()
    return collapsed.lowercase(Locale.ROOT)
}

internal fun normalizeLegacyToken(input: String): String = input.trim()
    .trim { !it.isLetterOrDigit() }
    .lowercase(Locale.ROOT)

internal fun extractPassageWords(passage: String): List<String> = passage
    .split(WHITESPACE_REGEX)
    .map(::normalizeLegacyToken)
    .filter { it.length >= 2 }
    .distinct()
    .take(40)

internal fun legacyStemCandidates(word: String): List<String> = buildList {
    add(word)
    if (word.endsWith("ies") && word.length > 4) add(word.dropLast(3) + "y")
    if (word.endsWith("es") && word.length > 3) add(word.dropLast(2))
    if (word.endsWith("s") && word.length > 3) add(word.dropLast(1))
    if (word.endsWith("ied") && word.length > 4) add(word.dropLast(3) + "y")
    if (word.endsWith("ed") && word.length > 3) {
        add(word.dropLast(2))
        add(word.dropLast(1))
    }
    if (word.endsWith("ing") && word.length > 5) {
        add(word.dropLast(3))
        add(word.dropLast(3) + "e")
    }
    if (word.endsWith("ly") && word.length > 4) add(word.dropLast(2))
}.distinct()

/**
 * Conservative English orthographic fallback stems matching schema.py#_english_fallback_stems.
 * Must only be applied to English editions after direct, folded, and indexed form lookups miss.
 */
internal fun englishFallbackStems(word: String): List<FallbackStem> = buildList {
    if (word.endsWith("'s") && word.length > 3) {
        add(FallbackStem(word.dropLast(2), "possessive form"))
    }
    if (word.endsWith("ies") && word.length > 4) {
        add(FallbackStem(word.dropLast(3) + "y", "inflected form"))
    }
    if (word.endsWith("ves") && word.length > 4) {
        add(FallbackStem(word.dropLast(3) + "f", "plural form"))
        add(FallbackStem(word.dropLast(3) + "fe", "plural form"))
    }
    if (word.endsWith("es") && word.length > 4) {
        add(FallbackStem(word.dropLast(2), "inflected form"))
    }
    if (word.endsWith("s") && !word.endsWith("ss") && word.length > 3) {
        add(FallbackStem(word.dropLast(1), "inflected form"))
    }
    if (word.endsWith("ied") && word.length > 4) {
        add(FallbackStem(word.dropLast(3) + "y", "past form"))
    }
    if (word.endsWith("ed") && word.length > 4) {
        val base = word.dropLast(2)
        add(FallbackStem(base, "past form"))
        add(FallbackStem(word.dropLast(1), "past form"))
        if (base.length >= 3 && base[base.length - 1] == base[base.length - 2]) {
            add(FallbackStem(base.dropLast(1), "past form"))
        }
    }
    if (word.endsWith("ing") && word.length > 5) {
        val base = word.dropLast(3)
        add(FallbackStem(base, "participle form"))
        add(FallbackStem(base + "e", "participle form"))
        if (base.length >= 3 && base[base.length - 1] == base[base.length - 2]) {
            add(FallbackStem(base.dropLast(1), "participle form"))
        }
    }
    if (word.endsWith("ier") && word.length > 4) {
        add(FallbackStem(word.dropLast(3) + "y", "comparative form"))
    }
    if (word.endsWith("iest") && word.length > 5) {
        add(FallbackStem(word.dropLast(4) + "y", "superlative form"))
    }
    if (word.endsWith("er") && word.length > 4) {
        add(FallbackStem(word.dropLast(2), "comparative form"))
        add(FallbackStem(word.dropLast(1), "comparative form"))
    }
    if (word.endsWith("est") && word.length > 5) {
        add(FallbackStem(word.dropLast(3), "superlative form"))
        add(FallbackStem(word.dropLast(2), "superlative form"))
    }
    if (word.endsWith("ly") && word.length > 4) {
        add(FallbackStem(word.dropLast(2), "adverbial form"))
    }
}.distinctBy { it.stem }

internal fun extractPhraseWordCandidates(normalizedQuery: String, maxWords: Int = 6): List<String> {
    if (normalizedQuery.isEmpty() || (' ' !in normalizedQuery && '-' !in normalizedQuery)) {
        return emptyList()
    }
    val seen = LinkedHashSet<String>()
    for (part in normalizedQuery.split(' ', '-')) {
        val token = normalizeLookupKey(part).trim('.')
        if (token.length >= 2 && token != normalizedQuery) {
            seen.add(token)
            if (seen.size >= maxWords) break
        }
    }
    return seen.toList()
}

internal fun prefixUpperBound(prefix: String): String? {
    if (prefix.isEmpty()) return null
    val last = prefix.last()
    if (last == Char.MAX_VALUE) return null
    return prefix.dropLast(1) + (last.code + 1).toChar()
}

internal fun damerauLevenshteinBounded(a: String, b: String, maxDistance: Int): Int {
    if (a == b) return 0
    val lenA = a.length
    val lenB = b.length
    if (kotlin.math.abs(lenA - lenB) > maxDistance) return maxDistance + 1
    if (lenA == 0) return lenB
    if (lenB == 0) return lenA

    val dp = Array(lenA + 1) { IntArray(lenB + 1) }
    for (i in 0..lenA) dp[i][0] = i
    for (j in 0..lenB) dp[0][j] = j

    for (i in 1..lenA) {
        var rowMin = Int.MAX_VALUE
        for (j in 1..lenB) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            var best = minOf(
                dp[i - 1][j] + 1,
                dp[i][j - 1] + 1,
                dp[i - 1][j - 1] + cost,
            )
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                best = minOf(best, dp[i - 2][j - 2] + 1)
            }
            dp[i][j] = best
            if (best < rowMin) rowMin = best
        }
        if (rowMin > maxDistance) return maxDistance + 1
    }
    return dp[lenA][lenB]
}

internal fun formatLegacyMeaning(partOfSpeech: String, gloss: String): String {
    val abbrev = when (partOfSpeech.lowercase(Locale.ROOT)) {
        "noun" -> "n."
        "verb" -> "v."
        "adjective" -> "adj."
        "adverb" -> "adv."
        "preposition" -> "prep."
        "conjunction" -> "conj."
        "pronoun" -> "pron."
        "interjection" -> "intj."
        "determiner" -> "det."
        "contraction" -> "contr."
        "proper noun" -> "prop. n."
        "" -> ""
        else -> "$partOfSpeech."
    }
    return if (abbrev.isEmpty()) gloss else "$abbrev $gloss"
}

internal fun isValidLanguageCode(code: String): Boolean = LANGUAGE_CODE_REGEX.matches(code)

internal fun isValidEditionId(editionId: String): Boolean = EDITION_ID_REGEX.matches(editionId)

internal fun isValidSha256Hex(hex: String): Boolean = SHA256_HEX_REGEX.matches(hex)
