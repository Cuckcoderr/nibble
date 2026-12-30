package dev.readonmob.reader

/** Reads length-prefixed values encoded as `int;`, `len:text;`, and `-1;` for null. */
internal class SavedText(private val raw: String) {
    private var pos = 0

    fun readInt(): Int {
        val sep = raw.indexOf(';', pos)
        require(sep >= pos) { "Malformed int" }
        val value = raw.substring(pos, sep).toInt()
        pos = sep + 1
        return value
    }

    fun readString(): String {
        val colon = raw.indexOf(':', pos)
        require(colon >= pos) { "Malformed string" }
        val length = raw.substring(pos, colon).toInt()
        require(length >= 0) { "Negative string length" }
        val start = colon + 1
        val end = start + length
        require(end < raw.length && raw[end] == ';') { "Unterminated string" }
        pos = end + 1
        return raw.substring(start, end)
    }

    fun readNullableString(): String? {
        if (raw.startsWith("-1;", pos)) {
            pos += 3
            return null
        }
        return readString()
    }
}
