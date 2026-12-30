package dev.readonmob.reader.text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.readonmob.reader.lookup.DictionaryCreditsText
import dev.readonmob.reader.lookup.DictionaryInstallResult
import dev.readonmob.reader.lookup.DictionaryLookupOutcome
import dev.readonmob.reader.lookup.DictionaryQueryOptions
import dev.readonmob.reader.lookup.LookupScreen
import dev.readonmob.reader.lookup.normalizeLookupKey
import dev.readonmob.reader.profile.SavedWord
import dev.readonmob.reader.profile.VocabularySaveKey
import dev.readonmob.reader.profile.VocabularySaveResult
import dev.readonmob.reader.profile.WordFinder
import dev.readonmob.reader.searchedPart
import dev.readonmob.reader.tokens

/** The number in the book of the first place where [words] stand in [slide], in any of their forms, or null. */
internal fun placeInPassage(slide: TextSlide, words: String): Int? {
    val key = normalizeLookupKey(words)
    if (key.isEmpty()) return null
    val finder = WordFinder(listOf(SavedWord(key, words, english = true, records = emptyList())))
    return slide.paragraphs.firstNotNullOfOrNull { paragraph ->
        val source = paragraph.source ?: return@firstNotNullOfOrNull null
        val found = finder.find(paragraph.text).minByOrNull { it.start } ?: return@firstNotNullOfOrNull null
        source.words.firstOrNull { it.charEndExclusive > source.charStart + found.start }?.wordIndex
    }
}

/** Shows the meaning of the words in [request] under the passage they stand in. A tap on another word looks that up. */
@Composable
internal fun ReaderLookupHost(
    request: ReaderLookup,
    state: TextReaderState.Ready,
    title: String,
    savedVocabularyKeys: Set<VocabularySaveKey>,
    onLookupDetailed: suspend (String, DictionaryQueryOptions) -> DictionaryLookupOutcome,
    onReadDictionaryCredits: (suspend (String) -> DictionaryCreditsText?)?,
    onRepairDictionary: (suspend () -> DictionaryInstallResult)?,
    onSaveVocabulary: (String, String, String?, String) -> Unit,
    onSaveVocabularyConfirmed: (suspend (String, String, String?, String) -> VocabularySaveResult)?,
    onSaveVocabularyAtWord: ((word: String, language: String, pronunciation: String?, definition: String, startWord: Int?) -> Unit)?,
    onSaveVocabularyConfirmedAtWord: (suspend (String, String, String?, String, Int?) -> VocabularySaveResult)?,
    onOpenVocabulary: (() -> Unit)?,
    onOpenDictionarySettings: (() -> Unit)?,
    onAskAi: (String) -> Unit,
    onDismiss: () -> Unit,
    rises: Boolean = true,
) {
    var start by rememberSaveable { mutableStateOf(request.startWord) }
    var end by rememberSaveable { mutableStateOf(request.endWord) }
    val marked = start?.let { first -> end?.let { WordRange(first, it) } }
    // The words that [start] belongs to. Any other words in the field have their own place, or none.
    var picked by rememberSaveable { mutableStateOf(request.query.orEmpty().trim()) }
    // Set when Save is tapped and read only by the saving code.
    var savedWord by remember { mutableStateOf<Int?>(null) }
    val confirmedAtWord = onSaveVocabularyConfirmedAtWord
    LookupScreen(
        initialQuery = request.query,
        onLookupDetailed = onLookupDetailed,
        onSaveVocabulary = { word, language, sound, definition ->
            if (onSaveVocabularyAtWord != null) onSaveVocabularyAtWord(word, language, sound, definition, savedWord)
            else onSaveVocabulary(word, language, sound, definition)
        },
        onSaveVocabularyConfirmed = if (confirmedAtWord != null) {
            { word, language, sound, definition -> confirmedAtWord(word, language, sound, definition, savedWord) }
        } else {
            onSaveVocabularyConfirmed
        },
        onAskAi = { onDismiss(); onAskAi(it) },
        onDismiss = onDismiss,
        title = title,
        passage = { onWord, modifier ->
            LookupPassage(
                slide = state.current,
                look = pageLook(state.settings),
                marked = marked,
                mark = state.settings.theme.tokens().lookedUp,
                onWord = { word, range ->
                    start = range.startWord
                    end = range.endWordExclusive
                    picked = word.trim()
                    onWord(word)
                },
                modifier = modifier,
            )
        },
        passageText = state.current.plainText(),
        leftHanded = state.settings.leftHanded,
        sourceBookId = state.bookId,
        // Words saved earlier hold this place, also when they were typed.
        sourceStartWord = start ?: state.current.startWord,
        placeOf = { words -> start?.takeIf { words == searchedPart(picked).trim() } ?: placeInPassage(state.current, words) },
        onSavePlace = { savedWord = it },
        rises = rises,
        savedVocabularyKeys = savedVocabularyKeys,
        onReadCredits = onReadDictionaryCredits,
        onRepairBuiltIn = onRepairDictionary,
        onOpenVocabulary = onOpenVocabulary?.let { open -> { onDismiss(); open() } },
        onManageDictionaries = onOpenDictionarySettings?.let { open -> { onDismiss(); open() } },
    )
}
