package dev.readonmob.reader.lookup

internal enum class DictionaryEditionFormat {
    SQLITE_INDEX,
    LEGACY_JSON,
}

internal enum class DictionaryEditionStatus {
    READY,
    PENDING_INSTALL,
    INSTALLING,
    NEEDS_REPAIR,
    ERROR,
}

internal enum class DictionaryMatchKind {
    EXACT,
    FOLDED,
    FORM,
    REDIRECT,
    STEM_FALLBACK,
}

internal enum class DictionaryRelationType {
    SYNONYM,
    ANTONYM,
    SEE_ALSO,
}

internal enum class DictionarySuggestionKind {
    PREFIX,
    SPELLING,
    PHRASE_WORD,
}

internal data class DictionaryPronunciation(
    val ipa: String,
    val tags: List<String> = emptyList(),
)

internal data class DictionarySense(
    val order: Int,
    val gloss: String,
    val usageTags: List<String> = emptyList(),
    val synonyms: List<String> = emptyList(),
)

internal data class DictionaryRelation(
    val type: DictionaryRelationType,
    val targetWord: String,
)

internal data class DictionaryEditionProvenance(
    val editionId: String,
    val displayName: String,
    val language: String,
    val languageName: String,
    val sourceName: String,
    val sourceUrl: String,
    val dumpDate: String,
    val extractedDate: String,
    val extractor: String,
    val extractorVersion: String,
    val sourceSha256: String,
    val licenseSpdx: String,
    val licenseName: String,
    val licenseUrl: String,
    val shareAlike: Boolean,
    val requiredNotice: String,
    val contributors: String = "",
    val extractorCredit: String = "",
    val citation: String = "",
    val filteringRules: List<String> = emptyList(),
    val creditsAssetPath: String? = null,
    val licenseAssetPath: String? = null,
)

internal data class DictionaryCreditsText(
    val editionId: String,
    val creditsMarkdown: String,
    val licenseText: String,
)

internal data class DictionaryPackInfo(
    val language: String,
    val displayName: String,
    val entryCount: Int,
    val builtIn: Boolean,
    val editionId: String = "",
    val languageName: String = displayName,
    val senseCount: Int = entryCount,
    val lookupKeyCount: Int = entryCount,
    val installedSizeBytes: Long = 0L,
    val format: DictionaryEditionFormat =
        if (builtIn) DictionaryEditionFormat.SQLITE_INDEX else DictionaryEditionFormat.LEGACY_JSON,
    val status: DictionaryEditionStatus = DictionaryEditionStatus.READY,
    val provenance: DictionaryEditionProvenance? = null,
)

internal data class DictionaryLookupResult(
    val headword: String,
    val language: String,
    val languageName: String,
    val pronunciation: String?,
    val meanings: List<String>,
    val editionId: String = "",
    val editionName: String = languageName,
    val entryId: Long = 0L,
    val partOfSpeech: String = "",
    val etymologyNumber: Int = 1,
    val pronunciations: List<DictionaryPronunciation> = emptyList(),
    val etymology: String? = null,
    val matchKind: DictionaryMatchKind = DictionaryMatchKind.EXACT,
    val matchLabel: String? = null,
    val sourceRef: String = "",
    val senses: List<DictionarySense> = emptyList(),
    val relations: List<DictionaryRelation> = emptyList(),
    val provenance: DictionaryEditionProvenance? = null,
)

internal data class DictionarySuggestion(
    val headword: String,
    val language: String,
    val editionId: String,
    val kind: DictionarySuggestionKind,
)

internal sealed interface DictionaryError {
    val message: String

    data class InsufficientStorage(
        val requiredBytes: Long,
        val availableBytes: Long,
    ) : DictionaryError {
        override val message: String =
            "Not enough free storage for offline dictionary (need $requiredBytes bytes, $availableBytes available)."
    }

    data class ChecksumMismatch(
        val stage: String,
        val expectedSha256: String,
        val actualSha256: String,
    ) : DictionaryError {
        override val message: String =
            "Offline dictionary checksum mismatch during $stage."
    }

    data class CorruptedEdition(
        val detail: String,
    ) : DictionaryError {
        override val message: String = "Offline dictionary data is damaged: $detail"
    }

    data class UnsupportedSchema(
        val foundVersion: Int,
        val expectedVersion: Int,
    ) : DictionaryError {
        override val message: String =
            "Unsupported offline dictionary schema version $foundVersion (expected $expectedVersion)."
    }

    data class MissingPackageAsset(
        val assetPath: String,
    ) : DictionaryError {
        override val message: String = "Missing offline dictionary asset: $assetPath"
    }

    data class IoFailure(
        val detail: String,
    ) : DictionaryError {
        override val message: String = "Offline dictionary I/O error: $detail"
    }
}

internal sealed interface DictionaryInstallResult {
    data class Ready(
        val edition: DictionaryPackInfo,
        val unpackedNow: Boolean,
        val durationMs: Long,
    ) : DictionaryInstallResult

    data class Failed(
        val error: DictionaryError,
        val preservedPriorEdition: DictionaryPackInfo?,
    ) : DictionaryInstallResult
}

internal data class DictionaryQueryOptions(
    val language: String? = null,
    val editionId: String? = null,
    val limit: Int = DEFAULT_LOOKUP_LIMIT,
    val includeRelations: Boolean = true,
    val includeSuggestionsOnMiss: Boolean = true,
    val maxSuggestions: Int = DEFAULT_SUGGESTION_LIMIT,
) {
    companion object {
        const val DEFAULT_LOOKUP_LIMIT = 12
        const val DEFAULT_SUGGESTION_LIMIT = 8
    }
}

internal data class DictionaryLookupOutcome(
    val rawQuery: String,
    val normalizedQuery: String,
    val editionIds: List<String>,
    val results: List<DictionaryLookupResult> = emptyList(),
    val suggestions: List<DictionarySuggestion> = emptyList(),
    val phraseWordSuggestions: List<String> = emptyList(),
    val errors: Map<String, DictionaryError> = emptyMap(),
) {
    val isBlank: Boolean get() = normalizedQuery.isEmpty()
    val isMatch: Boolean get() = results.isNotEmpty()
    val isFatalError: Boolean
        get() = results.isEmpty() && errors.isNotEmpty() && (editionIds.isEmpty() || errors.size >= editionIds.size)
    val isMiss: Boolean get() = !isBlank && !isMatch && !isFatalError
}

internal sealed interface DictionaryQueryState {
    data object Idle : DictionaryQueryState

    data class Loading(
        val queryId: Long,
        val rawQuery: String,
        val normalizedQuery: String,
        val editionIds: List<String>,
        val installingBuiltIn: Boolean = false,
    ) : DictionaryQueryState

    data class Match(
        val queryId: Long,
        val rawQuery: String,
        val normalizedQuery: String,
        val editionIds: List<String>,
        val results: List<DictionaryLookupResult>,
        val partialErrors: Map<String, DictionaryError> = emptyMap(),
    ) : DictionaryQueryState

    data class Miss(
        val queryId: Long,
        val rawQuery: String,
        val normalizedQuery: String,
        val editionIds: List<String>,
        val suggestions: List<DictionarySuggestion> = emptyList(),
        val phraseWordSuggestions: List<String> = emptyList(),
        val partialErrors: Map<String, DictionaryError> = emptyMap(),
    ) : DictionaryQueryState

    data class Error(
        val queryId: Long,
        val rawQuery: String,
        val normalizedQuery: String,
        val editionIds: List<String>,
        val error: DictionaryError,
    ) : DictionaryQueryState
}

internal data class DictionaryCacheStats(
    val size: Int,
    val maxEntries: Int,
    val hits: Long,
    val misses: Long,
    val evictions: Long,
)
