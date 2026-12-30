package dev.readonmob.reader.profile

import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.lookup.normalizeLookupKey
import java.util.Locale

private val SPACE_COLLAPSE = Regex("\\s+")

internal data class VocabularySaveKey(
    val normalizedWord: String,
    val normalizedLanguage: String,
    val normalizedDefinition: String,
    val bookId: String?,
    val startWord: Int?,
) {
    companion object {
        fun of(
            word: String,
            language: String,
            definition: String,
            bookId: String?,
            startWord: Int?,
        ): VocabularySaveKey = VocabularySaveKey(
            normalizedWord = normalizeLookupKey(word).ifEmpty { word.trim().lowercase(Locale.ROOT) },
            normalizedLanguage = language.trim().lowercase(Locale.ROOT),
            normalizedDefinition = SPACE_COLLAPSE.replace(definition.trim(), " "),
            bookId = bookId?.takeIf { it.isNotBlank() },
            startWord = if (bookId.isNullOrBlank()) null else startWord,
        )

        fun fromEntity(entity: VocabularyEntity): VocabularySaveKey = of(
            word = entity.word,
            language = entity.language,
            definition = entity.definition,
            bookId = entity.bookId,
            startWord = entity.startWord,
        )
    }
}

internal sealed interface VocabularySaveResult {
    data class Saved(val key: VocabularySaveKey) : VocabularySaveResult
    data class AlreadySaved(val key: VocabularySaveKey) : VocabularySaveResult
    data class Failed(val key: VocabularySaveKey, val message: String) : VocabularySaveResult
}

internal fun hasDuplicateVocabulary(
    existing: List<VocabularyEntity>,
    candidate: VocabularySaveKey,
): Boolean = existing.any { VocabularySaveKey.fromEntity(it) == candidate }

internal fun formatSenseDefinitionForVocabulary(partOfSpeech: String, gloss: String): String {
    val cleanGloss = gloss.trim()
    val cleanPos = partOfSpeech.trim()
    return if (cleanPos.isEmpty()) cleanGloss else "$cleanPos · $cleanGloss"
}
