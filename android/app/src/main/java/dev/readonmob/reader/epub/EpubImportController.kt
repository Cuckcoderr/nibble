package dev.readonmob.reader.epub

import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class EpubImportController<T>(
    private val scope: CoroutineScope,
    private val runImport: suspend (T, (EpubImportState) -> Unit) -> EpubImportState.Imported,
    private val dispatcher: CoroutineContext = EmptyCoroutineContext,
) {
    private val mutableState = MutableStateFlow<EpubImportState>(EpubImportState.Idle)
    val state: StateFlow<EpubImportState> = mutableState.asStateFlow()
    private var importJob: Job? = null
    private var activeAttemptId: Long = 0L

    fun importBook(source: T) {
        if (importJob?.isActive == true) return
        val attemptId = ++activeAttemptId
        var lastFileName: String? = null
        mutableState.value = EpubImportState.Copying(bytesCopied = 0, totalBytes = null)
        fun show(state: EpubImportState) {
            if (attemptId == activeAttemptId) mutableState.value = state
        }
        importJob = scope.launch(dispatcher) {
            try {
                show(
                    runImport(source) { progress ->
                        progress.fileName?.let { lastFileName = it }
                        show(progress)
                    },
                )
            } catch (cancelled: CancellationException) {
                show(EpubImportState.Cancelled(fileName = lastFileName))
                throw cancelled
            } catch (error: EpubImportException) {
                show(EpubImportState.Failed(reason = error.reason, fileName = error.fileName ?: lastFileName))
            } catch (_: Exception) {
                show(EpubImportState.Failed(reason = EpubImportFailure.STORAGE_ERROR, fileName = lastFileName))
            }
        }
    }

    fun cancel() {
        when (mutableState.value) {
            is EpubImportState.Copying, is EpubImportState.Indexing -> importJob?.cancel()
            else -> Unit
        }
    }

    fun dismiss() {
        if (importJob?.isActive != true && !mutableState.value.isInProgress) {
            mutableState.value = EpubImportState.Idle
        }
    }
}

internal sealed interface EpubImportState {
    val fileName: String? get() = null

    /** The title inside the EPUB, once it has been read. */
    val bookTitle: String? get() = null
    val isInProgress: Boolean get() = this is Copying || this is Indexing || this is Saving

    data object Idle : EpubImportState

    data class Copying(
        val bytesCopied: Long,
        val totalBytes: Long?,
        override val fileName: String? = null,
    ) : EpubImportState

    data class Indexing(
        val completed: Int,
        val total: Int,
        override val fileName: String? = null,
        override val bookTitle: String? = null,
    ) : EpubImportState

    data class Saving(
        override val fileName: String? = null,
        override val bookTitle: String? = null,
    ) : EpubImportState

    data class Imported(
        val bookId: String,
        val title: String,
        val alreadyInLibrary: Boolean,
        override val fileName: String? = null,
    ) : EpubImportState

    data class Cancelled(
        override val fileName: String? = null,
    ) : EpubImportState

    data class Failed(
        val reason: EpubImportFailure,
        override val fileName: String? = null,
    ) : EpubImportState
}

internal enum class EpubImportFailure {
    INVALID_EPUB,
    UNSUPPORTED_EPUB,
    LOCKED_EPUB,
    PICTURES_ONLY,
    FIXED_PAGES,
    NO_SPACE,
    SOURCE_UNAVAILABLE,
    STORAGE_ERROR,
}

private val whitespaceRuns = Regex("\\s+")

internal fun sanitizeImportFileName(rawName: String?): String? {
    if (rawName.isNullOrBlank()) return null
    val leaf = rawName.substringAfterLast('/').substringAfterLast('\\')
    val cleaned = buildString(leaf.length) {
        for (ch in leaf) {
            append(if (ch.isISOControl()) ' ' else ch)
        }
    }.replace(whitespaceRuns, " ").trim()
    return cleaned.takeIf { it.isNotEmpty() }
}

internal fun fallbackImportFileNameFromPathSegment(lastPathSegment: String?): String? {
    val segment = lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')
    val sanitized = sanitizeImportFileName(segment) ?: return null
    return sanitized.takeIf { it.endsWith(".epub", ignoreCase = true) && it.length > 5 }
}

internal fun fallbackBookTitle(fileName: String?): String? = sanitizeImportFileName(fileName)?.let { name ->
    val withoutExtension = if (name.endsWith(".epub", ignoreCase = true)) name.dropLast(5) else name
    withoutExtension.trim().takeIf { it.isNotEmpty() }
}

internal fun importProgressFraction(completed: Long, total: Long): Float? =
    if (total <= 0L) null else (completed.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)

internal fun isOutOfSpaceMessage(message: String?): Boolean =
    message != null && (
        message.contains("no space left", ignoreCase = true) ||
            message.contains("enospc", ignoreCase = true)
        )

internal class EpubImportException(
    val reason: EpubImportFailure,
    cause: Throwable? = null,
    val fileName: String? = null,
) : IOException(reason.name, cause)
