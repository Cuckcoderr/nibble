package dev.readonmob.reader.profile

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.readonmob.reader.ReaderApplication
import androidx.room.withTransaction
import dev.readonmob.reader.data.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import dev.readonmob.reader.launchSafe
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class SavedVocabularyItem(val entry: VocabularyEntity, val bookTitle: String?)

internal data class ProfileUiState(
    val progress: Progress? = null,
    val unfinished: List<BookTitleRow> = emptyList(),
    val error: Boolean = false,
    val streaks: StreakStats = StreakStats(0, 0),
    val vocabulary: List<SavedVocabularyItem> = emptyList(),
    val savedVocabularyKeys: Set<VocabularySaveKey> = emptySet(),
) {
    /** The same word saved from two books is one word on the page of words. */
    val savedWords: Int get() = savedVocabularyKeys.distinctBy { it.normalizedWord }.size
}

internal class ProfileViewModel private constructor(
    application: Application,
    private val database: ReaderDatabase,
    private val clock: () -> Long,
    private val zoneId: ZoneId?,
    private val persistVocabulary: suspend (VocabularyEntity) -> Unit = { database.readerDao().addVocabulary(it) },
) : AndroidViewModel(application) {
    private val dao = database.readerDao()
    private val vocabularySaveMutex = Mutex()

    constructor(application: Application) : this(
        application, (application as ReaderApplication).database, System::currentTimeMillis, null,
    )

    private val progress = MutableStateFlow<Progress?>(null)
    private val failed = MutableStateFlow(false)
    private val refresh = MutableStateFlow(0)
    fun retry() { refresh.value++ }

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val changes = database.invalidationTracker.createFlow(
                "reading_runs", "books", "notes", "highlights", "journal_entries", "vocabulary",
                "reading_activity_days", "goal_revisions", "goal_periods",
            )
            combine(changes, refresh) { _, _ -> Unit }.collect {
                try {
                    progress.value = database.refreshProgress(clock(), zoneId ?: ZoneId.systemDefault())
                    failed.value = false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed.value = true
                }
            }
        }
    }

    /**
     * Saves every goal changed on the page together, so a failure leaves all of them as they were.
     * The answer is true when they are saved. The save goes on when the reader leaves the page.
     */
    fun saveGoals(changes: List<GoalChange>): Deferred<Boolean> = viewModelScope.async {
        try {
            database.withTransaction {
                val current = database.refreshProgress(clock(), zoneId ?: ZoneId.systemDefault())
                changes.forEach {
                    database.progressDao().applyGoalSchedule(GoalRules.edit(current.goals, current.periods, current.totals,
                        it.type, it.target, later = false, it.rereads, current.now, current.zone))
                }
                database.refreshProgress(clock(), current.zone)
            }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.e("ReadOnMob", "Could not update goals", failure)
            false
        }
    }

    fun goalsSeen(data: Progress) = launchSafe("Could not save goal status") {
        val unseen = data.periods.filterNot { it.seen }
        // One transaction, so a long history does not refresh the page once for each goal.
        if (unseen.isNotEmpty()) database.withTransaction { unseen.forEach { database.progressDao().markPeriodSeen(it.familyId, it.periodKey) } }
    }

    val profileState: StateFlow<ProfileUiState> = combine(
        progress, failed, dao.observeVocabulary(), database.progressDao().bookTitles(),
    ) { data, error, vocab, books ->
        val titles = books.associate { it.id to it.title }
        ProfileUiState(
            progress = data,
            error = error,
            unfinished = books.filter { it.unfinished },
            streaks = data?.let { ReadingRecords.calculateStreaks(it.days, it.today) } ?: StreakStats(0, 0),
            vocabulary = vocab.map { SavedVocabularyItem(it, it.bookId?.let(titles::get)) },
            savedVocabularyKeys = vocab.mapTo(HashSet()) { VocabularySaveKey.fromEntity(it) },
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProfileUiState())

    suspend fun saveVocabularyConfirmed(
        word: String,
        language: String,
        pronunciation: String?,
        definition: String,
        bookId: String?,
        startWord: Int?,
    ): VocabularySaveResult {
        val cleanWord = word.trim()
        val cleanDef = definition.trim()
        val normalizedBookId = bookId?.takeIf { it.isNotBlank() }
        val normalizedStartWord = if (normalizedBookId == null) null else startWord
        val candidateKey = VocabularySaveKey.of(
            word = cleanWord,
            language = language,
            definition = cleanDef,
            bookId = normalizedBookId,
            startWord = normalizedStartWord,
        )
        if (cleanWord.isEmpty() || cleanDef.isEmpty()) {
            return VocabularySaveResult.Failed(candidateKey, "Word and definition cannot be empty.")
        }
        return vocabularySaveMutex.withLock {
            try {
                if (hasDuplicateVocabulary(dao.allVocabulary(), candidateKey)) {
                    return@withLock VocabularySaveResult.AlreadySaved(candidateKey)
                }
                persistVocabulary(
                    VocabularyEntity(
                        id = UUID.randomUUID().toString(),
                        word = cleanWord,
                        language = language,
                        pronunciation = pronunciation,
                        definition = cleanDef,
                        bookId = normalizedBookId,
                        startWord = normalizedStartWord,
                        createdAtMillis = clock(),
                    ),
                )
                VocabularySaveResult.Saved(candidateKey)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                VocabularySaveResult.Failed(candidateKey, err.message ?: "Could not save meaning")
            }
        }
    }

    fun saveVocabulary(
        word: String,
        language: String,
        pronunciation: String?,
        definition: String,
        bookId: String?,
        startWord: Int?,
    ) {
        launchSafe("Could not save vocabulary word") {
            saveVocabularyConfirmed(word, language, pronunciation, definition, bookId, startWord)
        }
    }

    fun deleteWord(word: SavedWord) = launchSafe("Could not delete the word") {
        database.withTransaction { word.records.forEach { dao.deleteVocabulary(it.id) } }
    }

    /** Puts back the same records, so their dates and places stay. */
    fun restoreWord(word: SavedWord) = launchSafe("Could not restore the word") {
        database.withTransaction { word.records.forEach { dao.addVocabulary(it) } }
    }

    internal companion object {
        fun createForTest(
            application: Application,
            database: ReaderDatabase,
            clock: () -> Long = System::currentTimeMillis,
            zoneId: ZoneId = ZoneId.of("UTC"),
            persistVocabulary: suspend (VocabularyEntity) -> Unit = { database.readerDao().addVocabulary(it) },
        ): ProfileViewModel = ProfileViewModel(application, database, clock, zoneId, persistVocabulary)
    }
}
