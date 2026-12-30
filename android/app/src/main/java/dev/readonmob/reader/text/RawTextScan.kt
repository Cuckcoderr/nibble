package dev.readonmob.reader.text

import dev.readonmob.reader.SEARCH_LETTERS
import java.io.File
import java.text.Normalizer

/**
 * Looks for searched words in the bytes of a chapter file. Reading the file as JSON takes many times longer, so the search
 * does that only for chapters that may hold the words. The file keeps letters as UTF-8 and escapes only quotes, backslashes
 * and control characters. A match in the names of the JSON fields counts too, and then the slower reading decides.
 */
internal class RawTextScan private constructor(private val needle: ByteArray, private val lookalikes: List<ByteArray>) {
    private val buffer = ByteArray(BUFFER)
    private val overlap = maxOf(needle.size, lookalikes.maxOfOrNull { it.size } ?: 0) - 1

    /** How far the search can move on when the last byte under the needle is this one. */
    private val skip = IntArray(256) { needle.size }.also { skip ->
        for (i in 0 until needle.lastIndex) {
            skip[needle[i].toInt() and 0xFF] = needle.lastIndex - i
            skip[needle[i].upper().toInt() and 0xFF] = needle.lastIndex - i
        }
    }

    /** False means that the words are certainly not in [file]. */
    fun mayHold(file: File): Boolean = file.inputStream().use { input ->
        var kept = 0
        while (true) {
            val read = input.read(buffer, kept, buffer.size - kept)
            if (read < 0) return false
            val filled = kept + read
            if (holdsNeedle(filled) || lookalikes.any { holds(it, filled) }) return true
            kept = minOf(filled, overlap)
            buffer.copyInto(buffer, 0, filled - kept, filled)
        }
        @Suppress("UNREACHABLE_CODE")
        false
    }

    private fun holdsNeedle(filled: Int): Boolean {
        val last = needle.lastIndex
        var end = last
        while (end < filled) {
            var i = last
            while (i >= 0 && buffer[end - last + i].lower() == needle[i]) i--
            if (i < 0) return true
            end += skip[buffer[end].toInt() and 0xFF]
        }
        return false
    }

    private fun holds(bytes: ByteArray, filled: Int): Boolean =
        (0..filled - bytes.size).any { at -> bytes.indices.all { buffer[at + it] == bytes[it] } }

    companion object {
        private const val BUFFER = 64 * 1024
        private const val ENOUGH = 3

        /** Other letters that count as these in a search without letter case: ſ is an s, the Kelvin sign is a k, and ı and İ are an i. */
        private val alike = mapOf('s' to listOf("ſ"), 'k' to listOf("\u212A"), 'i' to listOf("ı", "İ"))

        /** Null when no part of [query] can be found in bytes, for example a word with only accented letters. */
        fun of(query: String): RawTextScan? {
            val plain = Normalizer.normalize(query.trim(), Normalizer.Form.NFC).map { if (it in 'A'..'Z') it.lowercaseChar() else it }.joinToString("")
            // Letters without lookalikes make the fastest search, and a few of them are enough.
            val safe = plain.longestRun { it.isPlain() && it !in alike }
            val whole = if (safe.length >= ENOUGH) safe else plain.longestRun { it.isPlain() }
            if (whole.isEmpty()) return null
            // A needle longer than the buffer would never end. A shorter piece is found wherever the whole run is.
            val run = whole.take(SEARCH_LETTERS)
            // A precomposed syllable can be stored as several different bytes in the chapter.
            if (!Normalizer.isNormalized(run, Normalizer.Form.NFD) ||
                run.any { it.code >= 0x590 && it.category == CharCategory.NON_SPACING_MARK }
            ) return null
            return RawTextScan(run.encodeToByteArray(), run.toSet().flatMap { alike[it].orEmpty() }.map { it.encodeToByteArray() })
        }

        /** Same bytes in the file for every letter case, apart from A to Z. */
        private fun Char.isPlain(): Boolean =
            (this in ' '..'~' && this != '"' && this != '\\') ||
                (this >= '\u0590' && category in setOf(CharCategory.OTHER_LETTER, CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK))

        private fun String.longestRun(wanted: (Char) -> Boolean): String {
            var best = ""
            var start = 0
            for (i in 0..length) {
                if (i < length && wanted(this[i])) continue
                if (i - start > best.length) best = substring(start, i)
                start = i + 1
            }
            return best
        }

        private fun Byte.lower(): Byte = if (this in 65..90) (this + 32).toByte() else this
        private fun Byte.upper(): Byte = if (this in 97..122) (this - 32).toByte() else this
    }
}
