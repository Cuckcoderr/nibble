package dev.readonmob.reader.notes

internal fun journalSelection(text: String, start: Int?, end: Int?): Pair<Int, Int> =
    (start ?: text.length).coerceIn(0, text.length) to (end ?: text.length).coerceIn(0, text.length)

internal fun needsJournalCopy(missingSection: Boolean, base: Long?, current: Long?) =
    missingSection || (base != null && base != current)
