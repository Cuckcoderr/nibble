package dev.readonmob.reader

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import dev.readonmob.reader.appearance.AppearanceStore
import dev.readonmob.reader.appearance.AppearanceStyle
import dev.readonmob.reader.appearance.ReadingStyleUpdate
import dev.readonmob.reader.backup.BackupSession
import dev.readonmob.reader.backup.LocalBackupManager
import dev.readonmob.reader.data.AnnotationStore
import dev.readonmob.reader.data.BookCategoryStore
import dev.readonmob.reader.data.HighlightMutationStore
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.lookup.AskAiHandoff
import dev.readonmob.reader.lookup.DictionarySettingsState
import dev.readonmob.reader.lookup.OfflineDictionary
import dev.readonmob.reader.text.OpenVisitStore
import dev.readonmob.reader.text.flushLostVisit
import dev.readonmob.reader.text.lostVisitLock
import dev.readonmob.reader.text.noteReadInThisProcess
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ReaderApplication : Application() {
    val database: ReaderDatabase by lazy { ReaderDatabase.open(this) }
    internal val annotationStore by lazy { AnnotationStore(database) }
    internal val highlightMutationStore by lazy { HighlightMutationStore(database) }
    internal val bookCategoryStore: BookCategoryStore by lazy { BookCategoryStore(database) }
    /** An import and a restore both publish books, so they share one lock for that moment. */
    private val publishLock = Mutex()
    internal val epubImporter: EpubImporter by lazy { EpubImporter(this, database.readerDao(), publishLock = publishLock) }
    internal val readerPreferences: SharedPreferences by lazy {
        getSharedPreferences(READER_PREFERENCES_NAME, Context.MODE_PRIVATE)
    }
    private val appearanceSyncLock = Any()
    private val userEditedAppearance = AtomicBoolean(false)
    internal val appearanceStore: AppearanceStore by lazy { AppearanceStore(readerPreferences) }
    internal val appearance: StateFlow<AppearanceStyle> by lazy { appearanceStore.state }
    private val mutableLibraryGrid by lazy { MutableStateFlow(LibraryViewPreference.isGridView(readerPreferences)) }
    internal val libraryGridView by lazy { mutableLibraryGrid.asStateFlow() }
    internal val offlineDictionary: OfflineDictionary by lazy { OfflineDictionary(this) }
    internal val askAiHandoff: AskAiHandoff by lazy { AskAiHandoff(this, readerPreferences) }
    internal val backupManager: LocalBackupManager by lazy {
        LocalBackupManager(
            context = this,
            database = database,
            preferences = readerPreferences,
            onThemeChanged = { dark -> mutableDarkTheme.value = dark },
            onAppearanceChanged = ::syncRestoredAppearance,
            onLibraryGridViewChanged = { mutableLibraryGrid.value = it },
            shouldApplyRecoveredAppearance = { !userEditedAppearance.get() },
            appearanceApplyLock = appearanceSyncLock,
            publishLock = publishLock,
        )
    }

    /** Outlives the screens, so a save or a restore goes on when the phone turns or the reader leaves. */
    internal val backupSession by lazy {
        BackupSession(this, database, backupManager, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))
    }

    /** Outlives the screens, so an import goes on when the phone turns. */
    internal val dictionarySettings by lazy {
        DictionarySettingsState(this, offlineDictionary, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))
    }

    private val mutableDarkTheme by lazy {
        MutableStateFlow(appearanceStore.state.value.dark)
    }
    internal val darkTheme: StateFlow<Boolean> by lazy { mutableDarkTheme.asStateFlow() }
    private val applicationIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        ReadingStyleUpdate.applyOnce(readerPreferences) {
            getDatabasePath(ReaderDatabase.DEFAULT_DATABASE_NAME).exists()
        }
        val libraryDirectory = File(filesDir, "library")
        applicationIoScope.launch {
            if (LocalBackupManager.hasPendingRestoreWork(libraryDirectory)) {
                runCatching { backupManager.recoverInterruptedRestores() }
            }
            if (readerPreferences.contains(OpenVisitStore.KEY)) {
                runCatching { flushLostVisit(database.readerDao(), readerPreferences) }
            } else {
                lostVisitLock.withLock { noteReadInThisProcess.compareAndSet(false, true) }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Android closes a large app in the background sooner.
        if (level >= TRIM_MEMORY_UI_HIDDEN) BookCoverCache.giveBackHalf()
    }

    internal fun setLibraryGridView(grid: Boolean) {
        LibraryViewPreference.setGridView(readerPreferences, grid)
        mutableLibraryGrid.value = grid
    }

    internal fun applyAppearance(style: AppearanceStyle) {
        synchronized(appearanceSyncLock) {
            userEditedAppearance.set(true)
            val updated = appearanceStore.update(style)
            mutableDarkTheme.value = updated.dark
        }
    }

    internal fun onAppearanceCommitted(style: AppearanceStyle) {
        synchronized(appearanceSyncLock) {
            userEditedAppearance.set(true)
            val updated = appearanceStore.syncCommitted(style)
            mutableDarkTheme.value = updated.dark
        }
    }

    internal fun syncRestoredAppearance(style: AppearanceStyle) {
        synchronized(appearanceSyncLock) {
            val updated = appearanceStore.syncCommitted(style)
            mutableDarkTheme.value = updated.dark
        }
    }

    internal companion object {
        const val READER_PREFERENCES_NAME = "reader_settings"
        const val KEY_DARK_THEME = "dark"
    }
}
