package dev.readonmob.reader.lookup

import android.app.Activity
import android.content.Context
import android.content.res.Resources
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.readonmob.reader.R
import dev.readonmob.reader.profile.VocabularySaveKey
import dev.readonmob.reader.profile.VocabularySaveResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch

@Stable
internal class DictionarySettingsState internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val loadPacks: suspend () -> List<DictionaryPackInfo>,
    private val previewUri: suspend (Uri) -> DictionaryImportPreview,
    private val importUri: suspend (Uri) -> DictionaryPackInfo,
    private val removeEdition: suspend (String) -> Boolean,
    private val repairBuiltInEdition: suspend () -> DictionaryInstallResult,
) {
    constructor(
        context: Context,
        dictionary: OfflineDictionary,
        scope: CoroutineScope,
    ) : this(
        context = context,
        scope = scope,
        loadPacks = dictionary::installedPacks,
        previewUri = dictionary::previewEditionFile,
        importUri = dictionary::importEdition,
        removeEdition = dictionary::removeEdition,
        repairBuiltInEdition = dictionary::repairBuiltInEdition,
    )

    var packs by mutableStateOf<List<DictionaryPackInfo>>(emptyList())
        private set
    var importing by mutableStateOf(false)
        private set
    var statusMessage by mutableStateOf<String?>(null)
        private set
    var pendingImportPreview by mutableStateOf<DictionaryImportPreview?>(null)
        private set
    var pendingRemovePack by mutableStateOf<DictionaryPackInfo?>(null)
        private set

    private var activeOpToken = 0L
    private var activeJob: Job? = null

    fun refresh() {
        scope.launch { reloadPacks() }
    }

    fun prepareImport(uri: Uri) {
        val token = beginExclusiveOperation()
        pendingImportPreview = null
        activeJob = scope.launch {
            try {
                val preview = previewUri(uri)
                if (activeOpToken != token) return@launch
                pendingImportPreview = preview
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                if (activeOpToken == token) {
                    statusMessage = context.getString(R.string.settings_dict_error, err.message ?: "Invalid dictionary")
                }
            } finally {
                if (activeOpToken == token) {
                    importing = false
                    activeJob = null
                }
            }
        }
    }

    fun dismissImportPreview() {
        pendingImportPreview = null
    }

    fun confirmPendingImport() {
        val preview = pendingImportPreview ?: return
        pendingImportPreview = null
        confirmImportUri(preview.uri)
    }

    fun confirmImportUri(uri: Uri) {
        val token = beginExclusiveOperation()
        pendingImportPreview = null
        activeJob = scope.launch {
            try {
                val pack = importUri(uri)
                if (activeOpToken != token) return@launch
                reloadPacks()
                statusMessage = context.getString(R.string.settings_dict_imported, pack.displayName, entriesText(context.resources, pack.entryCount))
            } catch (cancelled: CancellationException) {
                // Only surface cancellation status if no newer operation superseded this job.
                if (activeOpToken == token) {
                    reloadPacks()
                    statusMessage = context.getString(R.string.settings_dict_import_cancelled)
                }
                throw cancelled
            } catch (err: Exception) {
                if (activeOpToken == token) {
                    reloadPacks()
                    statusMessage = context.getString(R.string.settings_dict_error, err.message ?: "Invalid dictionary")
                }
            } finally {
                if (activeOpToken == token) {
                    importing = false
                    activeJob = null
                }
            }
        }
    }

    fun cancelImport() {
        val job = activeJob
        activeOpToken++
        job?.cancel()
        activeJob = null
        pendingImportPreview = null
        importing = false
        statusMessage = context.getString(R.string.settings_dict_import_cancelled)
        // A cancel after the save is too late to undo it, so list what is installed once the work has ended.
        if (job != null) {
            scope.launch {
                job.join()
                reloadPacks()
            }
        }
    }

    /** The reader has closed the app: all work stops and nothing of it is said on the next start. */
    fun letGo() {
        cancelImport()
        scope.coroutineContext.cancelChildren()
        statusMessage = null
        pendingRemovePack = null
    }

    fun requestRemovePack(pack: DictionaryPackInfo) {
        if (pack.builtIn) return
        pendingRemovePack = pack
    }

    fun dismissRemoveConfirm() {
        pendingRemovePack = null
    }

    fun confirmPendingRemove() {
        val pack = pendingRemovePack ?: return
        pendingRemovePack = null
        scope.launch {
            val key = pack.editionId.ifBlank { pack.language }
            val removed = try {
                removeEdition(key)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                Log.e("ReadOnMob", "Could not remove a dictionary", err)
                false
            }
            reloadPacks()
            statusMessage = if (removed) {
                context.getString(R.string.settings_dict_removed, pack.displayName)
            } else {
                context.getString(R.string.settings_dict_remove_failed)
            }
        }
    }

    fun repairBuiltIn() {
        val token = beginExclusiveOperation()
        activeJob = scope.launch {
            try {
                val result = repairBuiltInEdition()
                if (activeOpToken != token) return@launch
                reloadPacks()
                statusMessage = when (result) {
                    is DictionaryInstallResult.Ready -> context.getString(
                        R.string.settings_dict_repaired,
                        result.edition.displayName,
                        entriesText(context.resources, result.edition.entryCount),
                    )
                    is DictionaryInstallResult.Failed ->
                        context.getString(R.string.settings_dict_error, result.error.message)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                if (activeOpToken == token) {
                    reloadPacks()
                    statusMessage = context.getString(R.string.settings_dict_error, err.message ?: "Invalid dictionary")
                }
            } finally {
                if (activeOpToken == token) {
                    importing = false
                    activeJob = null
                }
            }
        }
    }

    private suspend fun reloadPacks() {
        try {
            packs = loadPacks()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e("ReadOnMob", "Could not list the dictionaries", error)
        }
    }

    internal suspend fun awaitActiveJobForTest() {
        activeJob?.join()
    }

    private fun beginExclusiveOperation(): Long {
        val token = ++activeOpToken
        activeJob?.cancel()
        activeJob = null
        importing = true
        statusMessage = null
        return token
    }
}

/** The state of the app. Its work stops when the reader closes the app, but not when the phone turns. */
@Composable
internal fun rememberDictionarySettingsState(
    activity: Activity,
    state: DictionarySettingsState,
    visible: Boolean,
): DictionarySettingsState {
    DisposableEffect(state) { onDispose { if (activity.isFinishing) state.letGo() } }
    LaunchedEffect(visible) {
        if (visible) state.refresh()
    }
    return state
}

@Composable
internal fun SearchDictionaryLookupOverlay(
    query: String?,
    dictionary: OfflineDictionary,
    savedVocabularyKeys: Set<VocabularySaveKey>,
    onSaveVocabulary: (String, String, String?, String) -> Unit,
    onSaveVocabularyConfirmed: (suspend (String, String, String?, String) -> VocabularySaveResult)? = null,
    onOpenVocabulary: () -> Unit,
    onManageDictionaries: () -> Unit,
    onAskAi: (String) -> Unit,
    askAiApps: AskAiApps,
    leftHanded: Boolean,
    onDismiss: () -> Unit,
) {
    val active = query ?: return
    CompositionLocalProvider(LocalAskAi provides askAiApps) {
        LookupScreen(
            leftHanded = leftHanded,
            initialQuery = active,
            savedVocabularyKeys = savedVocabularyKeys,
            onLookupDetailed = dictionary::lookupDetailed,
            onReadCredits = dictionary::readEditionCredits,
            onRepairBuiltIn = dictionary::repairBuiltInEdition,
            onSaveVocabulary = onSaveVocabulary,
            onSaveVocabularyConfirmed = onSaveVocabularyConfirmed,
            onOpenVocabulary = { onDismiss(); onOpenVocabulary() },
            onManageDictionaries = { onDismiss(); onManageDictionaries() },
            onAskAi = { onDismiss(); onAskAi(it) },
            onDismiss = onDismiss,
        )
    }
}

/** "1 entry" or "172,049 entries". [written] is the number as the place that shows it writes it. */
internal fun entriesText(
    resources: Resources,
    count: Int,
    written: String = String.format(resources.configuration.locales[0], "%,d", count),
): String = if (count == 1) resources.getString(R.string.settings_dict_entry_one) else resources.getString(R.string.settings_dict_entry_other, written)
