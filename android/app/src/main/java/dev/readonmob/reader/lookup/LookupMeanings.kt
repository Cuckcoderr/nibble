package dev.readonmob.reader.lookup

import dev.readonmob.reader.profile.VocabularySaveKey
import dev.readonmob.reader.profile.formatSenseDefinitionForVocabulary

/** One meaning the reader can choose and save. [id] stays the same while the same answer is on the screen. */
internal class LookupMeaning(
    val id: String,
    val entry: DictionaryLookupResult,
    val text: String,
    val usage: String?,
    val synonyms: List<String>,
    val definition: String,
    val key: VocabularySaveKey,
)

/** The meanings of one entry, under its word and a line such as "verb, /kənˈveɪ/". */
internal class LookupGroup(val headword: String, val kind: String?, val sound: String?, val meanings: List<LookupMeaning>)

/** Everything the panel shows for one answer. Meanings that nobody uses today stand apart in [older]. */
internal class LookupAnswer(val groups: List<LookupGroup>, val older: List<LookupMeaning>, val origins: List<String>) {
    fun find(id: String?): LookupMeaning? = groups.firstNotNullOfOrNull { group -> group.meanings.find { it.id == id } } ?: older.find { it.id == id }
}

private val OLDER = setOf("archaic", "obsolete")

internal fun lookupAnswer(results: List<DictionaryLookupResult>, bookId: String?, startWord: Int?): LookupAnswer {
    val older = mutableListOf<LookupMeaning>()
    val groups = results.mapIndexedNotNull { index, entry ->
        val senses = entry.senses.ifEmpty { entry.meanings.mapIndexed { order, text -> DictionarySense(order + 1, text) } }
        val (old, current) = senses.partition { sense -> sense.usageTags.any { it.lowercase() in OLDER } }
        fun meaning(sense: DictionarySense): LookupMeaning {
            val definition = formatSenseDefinitionForVocabulary(entry.partOfSpeech, sense.gloss)
            return LookupMeaning(
                id = "$index:${sense.order}",
                entry = entry,
                text = sense.gloss,
                usage = sense.usageTags.joinToString(", ").replaceFirstChar(Char::uppercase).ifEmpty { null },
                synonyms = sense.synonyms.ifEmpty { if (senses.size == 1) entry.synonyms() else emptyList() },
                definition = definition,
                key = VocabularySaveKey.of(entry.headword, entry.language, definition, bookId, startWord),
            )
        }
        older += old.map(::meaning)
        LookupGroup(
            headword = entry.headword,
            kind = listOfNotNull(entry.partOfSpeech.ifBlank { null }, entry.languageName.takeIf { it.isNotBlank() && entry.language != "en" })
                .joinToString(", ").ifEmpty { null },
            sound = entry.sound(),
            meanings = current.map(::meaning),
        ).takeIf { current.isNotEmpty() }
    }
    val origins = results.flatMap { listOfNotNull(it.matchLabel?.ifBlank { null }, it.etymology?.ifBlank { null }) }.distinct()
    // A word with nothing but old meanings shows them at once.
    if (groups.isNotEmpty() || older.isEmpty()) return LookupAnswer(groups, older, origins)
    val first = older.first().entry
    return LookupAnswer(listOf(LookupGroup(first.headword, first.partOfSpeech.ifBlank { null }, first.sound(), older)), emptyList(), origins)
}

private fun DictionaryLookupResult.synonyms() = relations.filter { it.type == DictionaryRelationType.SYNONYM }.map { it.targetWord }

private fun DictionaryLookupResult.sound() = pronunciation?.ifBlank { null } ?: pronunciations.firstOrNull()?.ipa
