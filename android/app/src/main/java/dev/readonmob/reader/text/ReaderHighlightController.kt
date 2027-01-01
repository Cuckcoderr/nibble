package dev.readonmob.reader.text

import androidx.annotation.StringRes
import dev.readonmob.reader.R
import dev.readonmob.reader.data.AnnotationStore
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.BookCategoryStore
import dev.readonmob.reader.data.HighlightCommitResult
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMutationPlan
import dev.readonmob.reader.data.HighlightMutationStore
import dev.readonmob.reader.data.HighlightPlanResult
import dev.readonmob.reader.data.HighlightRejectionReason
import dev.readonmob.reader.data.HighlightUndoResult
import dev.readonmob.reader.data.ImmutableBookSource
import dev.readonmob.reader.data.endPosition
import dev.readonmob.reader.data.startPosition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The marks of one open book. It plans each change, asks before it touches another mark, and keeps what Undo needs. When a
 * save fails, the chosen words and the category stay, so the reader can try again.
 */
internal class ReaderHighlightController(
    val bookId: String,
    private val scope: CoroutineScope,
    private val annotationStore: AnnotationStore,
    private val mutationStore: HighlightMutationStore,
    private val categoryStore: BookCategoryStore,
    private val loadChapterSource: suspend (chapterIndex: Int) -> ImmutableBookSource?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutationLock = Mutex()
    private var cachedChapter: Pair<Int, ImmutableBookSource>? = null
    private var shownPassage: TextSlide? = null
    private val mutableState = MutableStateFlow(ReaderHighlightUiState())
    val state: StateFlow<ReaderHighlightUiState> = mutableState.asStateFlow()

    private val observeJobs: List<Job> = listOf(
        scope.launch {
            annotationStore.observeHighlightsForBook(bookId).collect { list ->
                mutableState.update { now -> now.copy(highlights = list, chosenMarkId = now.chosenMarkId?.takeIf { id -> list.any { it.id == id } }) }
            }
        },
        scope.launch { categoryStore.observe(bookId).collect { list -> mutableState.update { it.copy(categories = list) } } },
    )

    /** Marks the chosen words. When they are exactly one mark already, that mark moves with its note. */
    fun mark(category: BookCategory, selection: ExactTextSelection) = change({ failure(it, category, selection) }) {
        val same = mutableState.value.highlights.singleOrNull {
            it.startPosition() == selection.range.start && it.endPosition() == selection.range.endExclusive
        }
        if (same?.noteId != null) move(same, category) else apply(category, selection, confirmed = false)
    }

    /** Moves a stored mark to another category. Its note and the other parts of a split mark go with it. */
    fun moveMark(markId: String, category: BookCategory) = change({ it }) {
        mutableState.value.highlights.firstOrNull { it.id == markId }?.let { move(it, category) }
    }

    fun removeMark(markId: String) = change({ it }) {
        when (val result = withContext(ioDispatcher) { mutationStore.removeHighlight(markId) }) {
            is HighlightCommitResult.Applied -> mutableState.update {
                it.copy(chosenMarkId = null, undoBanner = HighlightUndoBanner(null, HighlightUndo.Mark(result.undoToken)))
            }
            else -> throw ChangeRefused(R.string.highlight_save_error)
        }
    }

    fun confirmOverlap() {
        val pending = mutableState.value.pendingOverlap ?: return
        change({ failure(it, pending.category, pending.selection) }) { commit(pending.plan, pending.category, pending.selection, confirmed = true) }
    }

    fun cancelOverlap() = mutableState.update { it.copy(pendingOverlap = null, saveFailure = null) }

    fun retry() {
        val failed = mutableState.value.saveFailure ?: return
        mark(failed.category, failed.selection)
    }

    fun dismissFailure() = mutableState.update { it.copy(saveFailure = null, markErrorRes = null) }

    fun chooseMark(markId: String) {
        if (mutableState.value.highlights.none { it.id == markId }) return
        mutableState.update { it.copy(chosenMarkId = markId, markErrorRes = null, undoBanner = null) }
    }

    /** The first tap on a mark opens it, and the second one takes it away. */
    fun tapMark(markId: String) = if (mutableState.value.chosenMarkId == markId) removeMark(markId) else chooseMark(markId)

    fun leaveMark() = mutableState.update { it.copy(chosenMarkId = null, markErrorRes = null) }

    fun undo() {
        val banner = mutableState.value.undoBanner ?: return
        if (banner.isUndoing) return
        mutableState.update { it.copy(undoBanner = banner.copy(isUndoing = true, errorMessageRes = null)) }
        scope.launch {
            mutationLock.withLock {
                // Started work finishes, also when the reader leaves now.
                withContext(NonCancellable) {
                    val problem = attempt {
                        val done = withContext(ioDispatcher) {
                            when (val undo = banner.undo) {
                                is HighlightUndo.Mark -> mutationStore.undoHighlightMutation(undo.token) == HighlightUndoResult.Restored
                                is HighlightUndo.Move -> categoryStore.undoMove(undo.moved)
                            }
                        }
                        if (!done) throw ChangeRefused(R.string.highlight_undo_stale)
                    }
                    mutableState.update { it.copy(undoBanner = if (problem == null) null else it.undoBanner?.copy(isUndoing = false, errorMessageRes = problem)) }
                }
            }
        }
    }

    fun dismissUndo() = mutableState.update { it.copy(undoBanner = null) }

    /** Another passage takes Undo and the open mark away. The same one, drawn again, keeps them. */
    fun showPassage(passage: TextSlide) {
        if (passage == shownPassage) return
        shownPassage = passage
        dismissUndo()
        leaveMark()
    }

    /** A turned phone starts its effects again, and they must not ink an old mark or clear the chosen words. */
    fun keepForTurn() = mutableState.update { it.copy(recentlyAppliedIds = emptySet(), inkAnimationToken = 0L, clearSelectionToken = 0L) }

    /** Shows the new mark of a note that was just saved. */
    fun showSaved(ids: Set<String>) = mutableState.update {
        it.copy(recentlyAppliedIds = ids, inkAnimationToken = it.inkAnimationToken + 1L, clearSelectionToken = it.clearSelectionToken + 1L)
    }

    /** The plan for a mark over whole words, for a note that is saved together with its mark. Null when the book text is gone. */
    suspend fun planWords(chapterIndex: Int, words: WordRange, category: BookCategory): HighlightPlanResult? = withContext(ioDispatcher) {
        val source = mutationLock.withLock { loadSource(chapterIndex) } ?: return@withContext null
        val selection = source.wholeWords(chapterIndex, words) ?: return@withContext null
        mutationStore.planHighlight(bookId, selection, category.color.id, source, clock(), category.id)
    }

    suspend fun resolveExcerpt(highlight: HighlightEntity): String? = withContext(ioDispatcher) {
        if (highlight.bookId != bookId) return@withContext null
        try {
            mutationLock.withLock { loadSource(highlight.startChapterIndex) }?.excerpt(highlight)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    fun dispose() = observeJobs.forEach { it.cancel() }

    private class ChangeRefused(@param:StringRes val messageRes: Int) : RuntimeException()

    /** Runs one change at a time. [failed] puts the message of a failure where the reader is looking. */
    private fun change(failed: (ReaderHighlightUiState) -> ReaderHighlightUiState, work: suspend () -> Unit) {
        scope.launch {
            mutationLock.withLock {
                // Started work finishes, also when the reader leaves now.
                withContext(NonCancellable) {
                    mutableState.update { it.copy(isSaving = true, saveFailure = null, markErrorRes = null) }
                    val problem = attempt(work)
                    mutableState.update { now ->
                        val calm = now.copy(isSaving = false)
                        if (problem == null) calm else failed(calm.copy(pendingOverlap = null, markErrorRes = problem))
                    }
                }
            }
        }
    }

    /** Does [work], or says why not with the words to show. */
    private suspend fun attempt(work: suspend () -> Unit): Int? = try {
        work()
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (refused: ChangeRefused) {
        refused.messageRes
    } catch (_: Exception) {
        R.string.highlight_save_error
    }

    private fun failure(state: ReaderHighlightUiState, category: BookCategory, selection: ExactTextSelection) =
        state.copy(markErrorRes = null, saveFailure = HighlightSaveFailure(state.markErrorRes ?: R.string.highlight_save_error, category, selection))

    private suspend fun apply(category: BookCategory, selection: ExactTextSelection, confirmed: Boolean) {
        val plan = withContext(ioDispatcher) {
            val source = loadSource(selection.range.start.chapterIndex) ?: throw ChangeRefused(R.string.highlight_source_unavailable)
            mutationStore.planHighlight(bookId, selection, category.color.id, source, clock(), category.id)
        }
        when (plan) {
            is HighlightPlanResult.NoChange -> mutableState.update { it.copy(pendingOverlap = null) }
            is HighlightPlanResult.Invalid -> throw ChangeRefused(messageFor(plan.reason))
            is HighlightPlanResult.Ready -> commit(plan.plan, category, selection, confirmed)
        }
    }

    private suspend fun commit(plan: HighlightMutationPlan, category: BookCategory, selection: ExactTextSelection, confirmed: Boolean) {
        when (val result = withContext(ioDispatcher) { mutationStore.commitHighlightPlan(plan, confirmedOverlapReplacement = confirmed) }) {
            is HighlightCommitResult.Applied -> marked(result.highlights.mapTo(LinkedHashSet()) { it.id }, category, HighlightUndo.Mark(result.undoToken))
            is HighlightCommitResult.ConfirmationRequired ->
                mutableState.update { it.copy(pendingOverlap = PendingOverlapConfirmation(result.plan, category, selection)) }
            // The marks changed while the question was open. The reader's yes was for the old ones, so this asks again only when
            // other marks are in the way now.
            HighlightCommitResult.StalePlan ->
                if (confirmed) apply(category, selection, confirmed = false) else throw ChangeRefused(R.string.highlight_save_error)
            is HighlightCommitResult.Invalid -> throw ChangeRefused(messageFor(result.reason))
        }
    }

    private suspend fun move(mark: HighlightEntity, category: BookCategory) {
        val note = mark.noteId
        if (note == null) {
            val result = withContext(ioDispatcher) { mutationStore.recolorHighlight(mark.id, category.color.id, clock(), category.id) }
            if (result !is HighlightCommitResult.Applied) throw ChangeRefused(R.string.highlight_save_error)
            marked(setOf(mark.id), category, HighlightUndo.Mark(result.undoToken))
            return
        }
        val parts = mutableState.value.highlights.filter { it.noteId == note }.map { it.id }
        val moved = withContext(ioDispatcher) { categoryStore.move(bookId, note, parts, category.id) } ?: throw ChangeRefused(R.string.highlight_save_error)
        marked(parts.toSet(), category, HighlightUndo.Move(moved))
    }

    /** The words stay chosen and an open mark stays open, so a note can follow with the same color. */
    private fun marked(ids: Set<String>, category: BookCategory, undo: HighlightUndo) = mutableState.update {
        it.copy(
            pendingOverlap = null,
            recentlyAppliedIds = ids,
            inkAnimationToken = it.inkAnimationToken + 1L,
            undoBanner = HighlightUndoBanner(category, undo),
        )
    }

    private suspend fun loadSource(chapterIndex: Int): ImmutableBookSource? {
        cachedChapter?.takeIf { it.first == chapterIndex }?.let { return it.second }
        return loadChapterSource(chapterIndex)?.also { cachedChapter = chapterIndex to it }
    }

    @StringRes
    private fun messageFor(reason: HighlightRejectionReason): Int = when (reason) {
        HighlightRejectionReason.UNKNOWN_BOOK, HighlightRejectionReason.OUT_OF_BOOK_BOUNDS -> R.string.highlight_source_unavailable
        HighlightRejectionReason.EMPTY_OR_UNMAPPABLE_SELECTION, HighlightRejectionReason.INVALID_UTF16_BOUNDARY -> R.string.highlight_unmappable
        HighlightRejectionReason.UNKNOWN_CATEGORY, HighlightRejectionReason.UNKNOWN_MARKER -> R.string.highlight_save_error
    }
}

/** The text and place of whole words in one chapter. Null when the book has no such words. */
internal fun ImmutableBookSource.wholeWords(chapterIndex: Int, words: WordRange): ExactTextSelection? {
    val blocks = orderedBlocks.filter { it.chapterIndex == chapterIndex }
    val first = blocks.firstNotNullOfOrNull { block -> block.words.firstOrNull { it.wordIndex >= words.startWord }?.let { block to it } } ?: return null
    val last = blocks.asReversed().firstNotNullOfOrNull { block -> block.words.lastOrNull { it.wordIndex < words.endWordExclusive }?.let { block to it } } ?: return null
    val start = TextSourcePosition(chapterIndex, first.first.blockIndex, first.second.charStart)
    val end = TextSourcePosition(chapterIndex, last.first.blockIndex, last.second.charEndExclusive)
    if (end <= start) return null
    val text = blocksBetween(start, end).joinToString("\n\n") { block ->
        block.text.substring(if (block === first.first) first.second.charStart else 0, if (block === last.first) last.second.charEndExclusive else block.text.length)
    }
    return ExactTextSelection(text, TextSourceRange(start, end, WordRange(first.second.wordIndex, last.second.wordIndex + 1)))
}
